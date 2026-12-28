#ifdef _WIN32
#include <winsock2.h>
#include <windows.h>
#include <commdlg.h>
#include <shellapi.h>
#endif

#include "desktop.hpp"
#include "storage.hpp"

#include <clocale>
#include <cstdio>
#include <future>
#include <memory>
#include <thread>

#ifndef _WIN32
#include <spawn.h>
#include <sys/wait.h>
extern char** environ;
#endif

extern "C" {
#include "../../../include/platform/platform_defines.h"
#include "../../../include/platform/single_instance.h"
#include "../../../include/ui/tray.h"
}

#if defined(__linux__) || defined(__BSD__)
#include <gtk/gtk.h>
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

std::thread g_gtk;

struct Pick {
    std::string title;
    std::vector<std::string> extensions;
    size_t limit;
    std::function<void(PickedFile)> done;
};

void picked(GtkNativeDialog* dialog, gint answer, gpointer data) {
    std::unique_ptr<Pick> pick(static_cast<Pick*>(data));
    if (answer == GTK_RESPONSE_ACCEPT) {
        if (gchar* path = gtk_file_chooser_get_filename(GTK_FILE_CHOOSER(dialog))) {
            finish(path, pick->limit, pick->done);
            g_free(path);
        }
    }
    g_object_unref(dialog);
}

gboolean open_picker(gpointer data) {
    auto* pick = static_cast<Pick*>(data);
    GtkFileChooserNative* dialog =
        gtk_file_chooser_native_new(pick->title.c_str(), nullptr, GTK_FILE_CHOOSER_ACTION_OPEN, nullptr, nullptr);
    GtkFileFilter* filter = gtk_file_filter_new();
    std::string name;
    for (const std::string& extension : pick->extensions) {
        name += (name.empty() ? "*." : ", *.") + extension;
        // In capitals or not.
        std::string pattern = "*.";
        for (const char c : extension) pattern += {'[', c, static_cast<char>(g_ascii_toupper(c)), ']'};
        gtk_file_filter_add_pattern(filter, pattern.c_str());
    }
    gtk_file_filter_set_name(filter, name.c_str());
    gtk_file_chooser_add_filter(GTK_FILE_CHOOSER(dialog), filter);
    g_signal_connect(dialog, "response", G_CALLBACK(picked), pick);
    gtk_native_dialog_show(GTK_NATIVE_DIALOG(dialog));
    return G_SOURCE_REMOVE;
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
    const bool ready = gtk_init_check(nullptr, nullptr);
    // GTK follows the language of the system, which can write 0,5 instead of 0.5 in the JSON files.
    setlocale(LC_NUMERIC, "C");
    if (!ready) return false;
    // GTK only lives on this thread.
    std::promise<bool> shown;
    std::future<bool> icon = shown.get_future();
    g_gtk = std::thread([on_show, on_action, &shown] {
        shown.set_value(tray_init(nullptr, nullptr, on_show, on_action) == 0);
        gtk_main();
    });
    return icon.get();
#endif
    return true;
#endif
}

void stop_tray() {
#if defined(__linux__) || defined(__BSD__)
    if (!g_gtk.joinable()) return;
    g_idle_add([](gpointer) -> gboolean {
        gtk_main_quit();
        return G_SOURCE_REMOVE;
    }, nullptr);
    g_gtk.join();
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
    if (!gtk_init_check(nullptr, nullptr)) return;
    GtkWidget* dialog = gtk_message_dialog_new(nullptr, GTK_DIALOG_MODAL, GTK_MESSAGE_ERROR, GTK_BUTTONS_CLOSE, "%s", text.c_str());
    gtk_window_set_title(GTK_WINDOW(dialog), "CeroClient");
    gtk_dialog_run(GTK_DIALOG(dialog));
    gtk_widget_destroy(dialog);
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
    g_idle_add(open_picker, new Pick{title, kinds.extensions, limit, std::move(done)});
#endif
}

} // namespace desktop
