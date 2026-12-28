#ifdef _WIN32
#include <winsock2.h>
#include <windows.h>
#include <commdlg.h>
#include <shellapi.h>
#endif

#include "desktop.hpp"
#include "storage.hpp"

#include <algorithm>
#include <atomic>
#include <cstdio>
#include <memory>
#include <thread>

#ifndef _WIN32
#include <spawn.h>
#include <sys/wait.h>
extern char** environ;
#endif

extern "C" {
#include "../../../include/core/logger.h"
#include "../../../include/platform/platform_defines.h"
#include "../../../include/platform/single_instance.h"
#include "../../../include/ui/tray.h"
}

#if defined(__linux__) || defined(__BSD__)
#include <gio/gio.h>
#endif

namespace desktop {
namespace {

std::string file_name(const std::string& path) {
    return path.substr(path.find_last_of("/\\") + 1);
}

#ifdef _WIN32

void (*g_show)() = nullptr;

// This window is never shown: it only receives the messages of the icon.
LRESULT CALLBACK tray_window(HWND window, UINT message, WPARAM wp, LPARAM lp) {
    LRESULT result;
    if (tray_handle_message(window, message, wp, lp, &result)) return result;
    if (message == CERO_MSG_SHOW) {
        g_show();
        return 0;
    }
    return DefWindowProcA(window, message, wp, lp);
}

std::wstring wide(const std::string& text) {
    std::wstring out(MultiByteToWideChar(CP_UTF8, 0, text.c_str(), -1, nullptr, 0), L'\0');
    MultiByteToWideChar(CP_UTF8, 0, text.c_str(), -1, &out[0], (int)out.size());
    return out;
}

std::string narrow(const wchar_t* text) {
    std::string out(WideCharToMultiByte(CP_UTF8, 0, text, -1, nullptr, 0, nullptr, nullptr), '\0');
    WideCharToMultiByte(CP_UTF8, 0, text, -1, &out[0], (int)out.size(), nullptr, nullptr);
    out.pop_back();
    return out;
}

#else

void finish(const std::string& path, size_t limit, const std::function<void(PickedFile)>& done) {
    PickedFile file;
    file.name = file_name(path);
    file.too_big = !storage::read(path, file.content, limit);
    done(std::move(file));
}

#endif

#if defined(__linux__) || defined(__BSD__)

struct Free {
    void operator()(char* text) const { g_free(text); }
    void operator()(GError* error) const { g_error_free(error); }
    void operator()(GVariant* value) const { g_variant_unref(value); }
};
template <typename T>
using Held = std::unique_ptr<T, Free>;

enum class Answer { chosen, cancelled, unavailable };

struct Request {
    GMainLoop* loop;
    std::string path;
};

void responded(GDBusConnection*, const char*, const char*, const char*, const char*, GVariant* answer, gpointer data) {
    auto* request = static_cast<Request*>(data);
    guint32 code = 0;
    GVariant* details = nullptr;
    g_variant_get(answer, "(u@a{sv})", &code, &details);
    const Held<GVariant> kept(details);
    const char** uris = nullptr;
    if (code == 0 && g_variant_lookup(details, "uris", "^a&s", &uris)) {
        if (uris[0]) {
            const Held<char> path(g_filename_from_uri(uris[0], nullptr, nullptr));
            if (path) request->path = path.get();
        }
        g_free(uris);
    }
    g_main_loop_quit(request->loop);
}

// The file picker of the desktop. On a thread of its own.
Answer ask_portal(const std::string& title, const std::vector<std::string>& extensions, std::string& path) {
    constexpr const char* kPortal = "org.freedesktop.portal.Desktop";
    constexpr const char* kObject = "/org/freedesktop/portal/desktop";
    GDBusConnection* bus = g_bus_get_sync(G_BUS_TYPE_SESSION, nullptr, nullptr);
    if (!bus) return Answer::unavailable;
    g_dbus_connection_set_exit_on_close(bus, FALSE);
    GMainContext* context = g_main_context_new();
    g_main_context_push_thread_default(context);
    Request request{g_main_loop_new(context, FALSE), ""};

    // The address of the answer is known before the question, in order not to miss it.
    static std::atomic<int> count{0};
    const std::string token = "ceroclient" + std::to_string(++count);
    std::string sender = g_dbus_connection_get_unique_name(bus) + 1;
    std::replace(sender.begin(), sender.end(), '.', '_');
    const std::string object = std::string(kObject) + "/request/" + sender + "/" + token;
    const guint signal = g_dbus_connection_signal_subscribe(bus, kPortal, "org.freedesktop.portal.Request", "Response", object.c_str(), nullptr,
                                                            G_DBUS_SIGNAL_FLAGS_NONE, responded, &request, nullptr);
    GVariantBuilder patterns, options;
    g_variant_builder_init(&patterns, G_VARIANT_TYPE("a(us)"));
    std::string name;
    for (const std::string& extension : extensions) {
        name += (name.empty() ? "*." : ", *.") + extension;
        // In capitals or not.
        std::string pattern = "*.";
        for (const char c : extension) {
            if (g_ascii_isalpha(c)) pattern += {'[', c, g_ascii_toupper(c), ']'};
            else pattern += c;
        }
        g_variant_builder_add(&patterns, "(us)", 0u, pattern.c_str());
    }
    GVariant* filter = g_variant_new("(sa(us))", name.c_str(), &patterns);
    g_variant_builder_init(&options, G_VARIANT_TYPE("a{sv}"));
    g_variant_builder_add(&options, "{sv}", "handle_token", g_variant_new_string(token.c_str()));
    g_variant_builder_add(&options, "{sv}", "filters", g_variant_new_array(G_VARIANT_TYPE("(sa(us))"), &filter, 1));
    // Some portals only return from the call when the player has chosen: no time limit.
    GError* refused = nullptr;
    const Held<GVariant> opened(g_dbus_connection_call_sync(bus, kPortal, kObject, "org.freedesktop.portal.FileChooser", "OpenFile",
                                                            g_variant_new("(ssa{sv})", "", title.c_str(), &options), nullptr,
                                                            G_DBUS_CALL_FLAGS_NONE, G_MAXINT, nullptr, &refused));
    const Held<GError> error(refused);
    if (opened) {
        // If the portal stops, no answer comes.
        const guint watch = g_bus_watch_name_on_connection(bus, kPortal, G_BUS_NAME_WATCHER_FLAGS_NONE, nullptr,
                                                           [](GDBusConnection*, const char*, gpointer loop) { g_main_loop_quit(static_cast<GMainLoop*>(loop)); },
                                                           request.loop, nullptr);
        g_main_loop_run(request.loop);
        g_bus_unwatch_name(watch);
    } else {
        log_msg("warn", "[FILES] No portal: %s\n", error->message);
    }
    g_dbus_connection_signal_unsubscribe(bus, signal);
    while (g_main_context_iteration(context, FALSE)) {}
    g_main_loop_unref(request.loop);
    g_main_context_pop_thread_default(context);
    g_main_context_unref(context);
    g_object_unref(bus);
    path = request.path;
    return !opened ? Answer::unavailable : path.empty() ? Answer::cancelled : Answer::chosen;
}

// Waits for the end of the program. False if it does not exist.
bool run_program(std::vector<std::string> command, std::string& output) {
    std::vector<char*> arguments;
    for (std::string& argument : command) arguments.push_back(&argument[0]);
    arguments.push_back(nullptr);
    char* text = nullptr;
    const auto flags = static_cast<GSpawnFlags>(G_SPAWN_SEARCH_PATH | G_SPAWN_STDERR_TO_DEV_NULL);
    if (!g_spawn_sync(nullptr, arguments.data(), nullptr, flags, nullptr, nullptr, &text, nullptr, nullptr, nullptr)) return false;
    const Held<char> kept(text);
    output = text;
    while (!output.empty() && output.back() == '\n') output.pop_back();
    return true;
}

// Without portal: the small programs of KDE and GNOME.
Answer ask_program(const std::string& title, const std::vector<std::string>& extensions, std::string& path) {
    std::string patterns;
    for (const std::string& extension : extensions) patterns += (patterns.empty() ? "*." : " *.") + extension;
    if (!run_program({"kdialog", "--title", title, "--getopenfilename", g_get_home_dir(), patterns}, path)
        && !run_program({"zenity", "--file-selection", "--title=" + title, "--file-filter=" + patterns}, path)) return Answer::unavailable;
    return path.empty() ? Answer::cancelled : Answer::chosen;
}

#endif

} // namespace

void set_tray(const std::vector<Line>& lines) {
    std::vector<TrayItem> items;
    for (const Line& line : lines) items.push_back({line.id.c_str(), line.label.empty() ? nullptr : line.label.c_str(), line.depth});
    tray_set_menu(items.data(), items.size());
}

bool start_tray(void (*on_show)(), void (*on_action)(const char* id)) {
#ifdef __APPLE__
    (void)on_show, (void)on_action;
    return false;
#else
#ifdef _WIN32
    g_show = on_show;
    std::thread([on_show, on_action] {
        WNDCLASSA type = {};
        type.lpfnWndProc = tray_window;
        type.hInstance = GetModuleHandleA(nullptr);
        type.lpszClassName = CERO_TRAY_CLASS;
        RegisterClassA(&type);
        HWND window = CreateWindowA(CERO_TRAY_CLASS, "", 0, 0, 0, 0, 0, nullptr, nullptr, type.hInstance, nullptr);
        if (!window || tray_init(window, nullptr, on_show, on_action) != 0) return;
        MSG message;
        while (GetMessageA(&message, nullptr, 0, 0) > 0) {
            TranslateMessage(&message);
            DispatchMessageA(&message);
        }
    }).detach();
#else
    tray_start(on_show, on_action);
#endif
    return true;
#endif
}

bool tray_shown() {
#ifdef __APPLE__
    return false;
#elif defined(_WIN32)
    return true;
#else
    return tray_is_shown() != 0;
#endif
}

void show_error(const std::string& text) {
#ifdef _WIN32
    MessageBoxW(nullptr, wide(text).c_str(), L"CeroClient", MB_OK | MB_ICONERROR);
#elif defined(__APPLE__)
    // The text is an argument of the script, not a part of it.
    std::string program = "/usr/bin/osascript", option = "-e", content = text;
    std::string lines[] = {"on run argv", "display alert \"CeroClient\" message (item 1 of argv) as critical", "end run"};
    char* const command[] = {&program[0], &option[0], &lines[0][0], &option[0], &lines[1][0], &option[0], &lines[2][0], &content[0], nullptr};
    pid_t child;
    if (posix_spawn(&child, command[0], nullptr, nullptr, command, environ) == 0) waitpid(child, nullptr, 0);
#else
    fprintf(stderr, "%s\n", text.c_str());
    std::string nothing;
    if (run_program({"kdialog", "--title", "CeroClient", "--error", text}, nothing)
        || run_program({"zenity", "--error", "--no-markup", "--title=CeroClient", "--text=" + text}, nothing)) return;
    // Otherwise a notification, which stays until it is closed.
    GDBusConnection* bus = g_bus_get_sync(G_BUS_TYPE_SESSION, nullptr, nullptr);
    if (!bus) return;
    GVariantBuilder hints;
    g_variant_builder_init(&hints, G_VARIANT_TYPE("a{sv}"));
    g_variant_builder_add(&hints, "{sv}", "urgency", g_variant_new_byte(2));
    const Held<char> plain(g_markup_escape_text(text.c_str(), -1));
    const Held<GVariant> sent(g_dbus_connection_call_sync(bus, "org.freedesktop.Notifications", "/org/freedesktop/Notifications",
                                                          "org.freedesktop.Notifications", "Notify",
                                                          g_variant_new("(susssasa{sv}i)", "CeroClient", 0u, "dialog-error", "CeroClient", plain.get(), nullptr, &hints, 0),
                                                          nullptr, G_DBUS_CALL_FLAGS_NONE, 5000, nullptr, nullptr));
    g_object_unref(bus);
#endif
}

void open_file(const std::string& path) {
#ifdef _WIN32
    ShellExecuteA(nullptr, "open", path.c_str(), nullptr, nullptr, SW_SHOWNORMAL);
#else
#ifdef __APPLE__
    std::string program = "/usr/bin/open";
#else
    std::string program = "xdg-open";
#endif
    std::string file = path;
    char* const command[] = {&program[0], &file[0], nullptr};
    pid_t child;
    if (posix_spawnp(&child, command[0], nullptr, nullptr, command, environ) != 0) return;
    std::thread([child] { waitpid(child, nullptr, 0); }).detach();
#endif
}

void pick_file(const std::string& title, const Kinds& kinds, size_t limit, std::function<void(PickedFile)> done) {
#ifdef _WIN32
    std::string patterns;
    for (const std::string& extension : kinds.extensions) patterns += (patterns.empty() ? "*." : ";*.") + extension;
    // Name, then patterns. Each one ends with a zero, and the list with another one.
    const std::wstring filter = wide(patterns) + wide(patterns);
    std::thread([title = wide(title), filter, limit, done = std::move(done)] {
        wchar_t path[4096] = L"";
        OPENFILENAMEW options = {};
        options.lStructSize = sizeof(options);
        options.lpstrFilter = filter.c_str();
        options.lpstrFile = path;
        options.nMaxFile = 4096;
        options.lpstrTitle = title.c_str();
        options.Flags = OFN_FILEMUSTEXIST | OFN_NOCHANGEDIR;
        if (!GetOpenFileNameW(&options)) return;
        PickedFile file;
        file.name = file_name(narrow(path));
        if (FILE* source = _wfopen(path, L"rb")) {
            file.content.resize(limit + 1);
            file.content.resize(fread(&file.content[0], 1, limit + 1, source));
            fclose(source);
        }
        file.too_big = file.content.size() > limit;
        done(std::move(file));
    }).detach();
#elif defined(__APPLE__)
    (void)title;
    std::thread([kinds, limit, done = std::move(done)] {
        FILE* answer = popen(("osascript -e 'POSIX path of (choose file of type {" + kinds.mac + "})' 2>/dev/null").c_str(), "r");
        if (!answer) return;
        char path[4096] = "";
        const bool chosen = fgets(path, sizeof(path), answer) != nullptr;
        pclose(answer);
        std::string file = path;
        while (!file.empty() && file.back() == '\n') file.pop_back();
        if (chosen && !file.empty()) finish(file, limit, done);
    }).detach();
#else
    std::thread([title, extensions = kinds.extensions, limit, done = std::move(done)] {
        std::string path;
        Answer answer = ask_portal(title, extensions, path);
        if (answer == Answer::unavailable) answer = ask_program(title, extensions, path);
        if (answer == Answer::chosen) return finish(path, limit, done);
        if (answer == Answer::cancelled) return;
        PickedFile none;
        none.no_picker = true;
        done(std::move(none));
    }).detach();
#endif
}

} // namespace desktop
