#include "app.hpp"
#include "desktop.hpp"
#include "net.hpp"

#include <thread>

extern "C" {
#include "../../../include/app/app.h"
#include "../../../include/app/assets_loader.h"
#include "../../../include/core/logger.h"
#include "../../../include/discord/rpc_helpers.h"
#include "../../../include/ipc/window_handlers.h"
#include "../../../include/launch/game_registry.h"
#include "../../../include/net/ms_auth.h"
#include "../../../include/platform/paths.h"
#include "../../../include/platform/platform_defines.h"
#include "../../../include/ui/native.h"
}

namespace {

constexpr int kWidth = 1100, kHeight = 600;

#if defined(_WIN32)
const char kLibrary[] = "husk.dll";
#elif defined(__APPLE__)
const char kLibrary[] = "libhusk.dylib";
#else
const char kLibrary[] = "libhusk.so";
#endif

// For the functions of the C code that have no argument. Never deleted: its threads can still work when
// the application stops.
App* g_app = nullptr;

bool read_asset(const char* path, std::string& content) {
    const uint8_t* data = nullptr;
    size_t size = 0;
    if (!assets_get_file(path, &data, &size)) return false;
    content.assign(reinterpret_cast<const char*>(data), size);
    assets_free_buffer(data);
    return true;
}

std::string library_path() {
    char exe[4096];
    get_exe_path(exe, sizeof(exe));
    const std::string path = exe;
    const size_t cut = path.find_last_of("/\\");
    return (cut == std::string::npos ? std::string("./") : path.substr(0, cut + 1)) + kLibrary;
}

} // namespace

bool App::open(std::string& error) {
    ui.read = read_asset;
    ui.log = [](const char* message) { log_msg("error", "[husk] %s\n", message); };
    if (!ui.open(library_path(), "CeroClient", kWidth, kHeight, error)) return false;

    // Adding a language only takes a new file.
    assets_list("lang/", [](const char* name, void* user) {
        const std::string path = name, file = path.substr(5);
        const size_t end = file.rfind(".json");
        if (end != std::string::npos) static_cast<App*>(user)->ui.add_language(file.substr(0, end), path);
    }, this);
    Json settings = storage::settings();
    ui.set_language(text_of(settings.get(), "lang"));

    if (!ui.load_theme("ui/theme.xml") || !ui.load("ui/app.xml")) {
        error = "ui/app.xml";
        return false;
    }
    const std::string accent = text_of(settings.get(), "accentColor");
    if (!accent.empty()) ui.set_color("accent", accent);
    for (const char* name : {"logo-tint", "logo-shade", "logo-highlight"}) {
        std::string png;
        const std::string file = std::string(name) == "logo-tint" ? "logo-tint-mask" : name;
        if (read_asset(("style/img/" + file + ".png").c_str(), png)) ui.set_picture(name, png);
    }
    bind();
    return true;
}

void App::bind() {
    ui.on_row("click", "tab", [this](const std::string& page, const std::string&) { show_page(page); });
    ui.on_click("minimize", [this] { ui.minimize(); });
    ui.on_click("close", [this] { hide_window(); });
    ui.on("close", "", [this](const std::string&) { hide_window(); });
    ui.on("menu", "close", [this](const std::string&) { ui.set_hidden("close-veil", false); });
    ui.on_click("close-veil", [this] { ui.set_hidden("close-veil", true); });
    ui.on_click("menu-hide", [this] {
        ui.set_hidden("close-veil", true);
        hide_window();
    });
    ui.on_click("menu-quit", [this] { ui.quit(); });
    ui.on("escape", "", [this](const std::string&) {
        for (const char* id : {"version-veil", "close-veil", "dialog", "friend-add", "requests-dialog", "instance-new", "instance-edit"}) ui.set_hidden(id, true);
        chat_.cancel();
    });
    ui.on_click("dialog-cancel", [this] { ui.set_hidden("dialog", true); });
    ui.on_click("dialog-confirm", [this] {
        ui.set_hidden("dialog", true);
        if (confirmed_) confirmed_();
    });
    ui.on_click("login", [this] { sign_in(); });
    ui.on_click("logout", [this] {
        confirm("settings.logoutModal.confirm", "settings.logoutModal.warning", "settings.account.logout.button", [this] { sign_out(); });
    });
    ui.on_row("click", "language", [this](const std::string& code, const std::string&) {
        ui.set_language(code);
        storage::set_setting("lang", cJSON_CreateString(code.c_str()));
        refresh_text();
        show_settings();
    });
    ui.on_row("click", "switch", [this](const std::string& name, const std::string&) {
        const bool on = is_true(storage::settings().get(), name.c_str());
        storage::set_setting(name.c_str(), cJSON_CreateBool(!on));
        show_settings();
    });
    for (const auto& [code, name] : ui.languages()) {
        ui.add("languages", "language", "language:" + code);
        ui.set_text("language:" + code + "/name", name);
    }
}

void App::run() {
    window_set_native_show([] { g_app->show_window(); });
    tray_ = desktop::start_tray(ui.tr("tray.show"), ui.tr("closeMenu.quit"),
                                [] { g_app->show_window(); }, [] { g_app->ui.quit(); });
    play_.start();
    instances_.start();
    skins_.start();
    chat_.bind();
    friends_.bind();
    account_ = storage::account();
    if (account_.name.empty()) {
        show_page("login");
    } else {
        // Shows the last known state at once, then checks the account.
        enter();
        work([this] {
            if (!storage::token().empty()) return rpc_set_idle();
            rpc_set_login();
            ui.post([this] { show_page("login"); });
        });
    }
    ui.run();
    if (tray_) desktop::stop_tray();
}

void App::enter() {
    ui.set_text("player", account_.name);
    show_page("play");
    std::string saved;
    if (storage::read(storage::path("skin.png"), saved)) ui.set_picture("player", saved);
    work([this, uuid = account_.uuid] {
        const net::Reply skin = net::request("GET", "https://mc-heads.net/skin/" + uuid);
        if (skin.ok()) ui.post([this, png = skin.body] { set_player_skin(png); });
        const net::Reply head = net::request("GET", "https://mc-heads.net/avatar/" + uuid + "/64");
        if (head.ok()) ui.set_picture("player-head", head.body);
    });
    friends_.sign_in();
}

void App::set_player_skin(const std::string& png) {
    // Kept for the next start.
    if (ui.set_picture("player", png)) storage::write(storage::path("skin.png"), png);
}

void App::show_page(const std::string& page) {
    const bool login = page == "login";

    page_ = page;
    ui.set_hidden("tabs", login);
    if (login) ui.set_text("player", "");
    for (const char* name : {"play", "instances", "skins", "message", "settings", "login"}) ui.set_hidden(std::string("page:") + name, page != name);
    for (const char* name : {"play", "instances", "skins", "message", "settings"})
        ui.set_active(std::string("tab:") + name, page == name);
    if (page == "instances") instances_.open();
    if (page == "skins") skins_.open();
    if (page == "message") chat_.look();
    if (page == "settings") show_settings();
}

void App::show_settings() {
    Json settings = storage::settings();
    for (const auto& [code, name] : ui.languages()) ui.set_active("language:" + code, code == ui.language());
    for (const char* name : {"hideOnLaunch", "reopenOnStop"}) {
        const bool on = is_true(settings.get(), name);
        ui.set_active(std::string("switch:") + name, on);
        ui.set(std::string("switch:") + name, "justify", on ? "end" : "start");
    }
}

// The texts made of several parts. The others follow the language alone.
void App::refresh_text() {
    play_.refresh_text();
    instances_.refresh_text();
    friends_.refresh_text();
    chat_.refresh_text();
    skins_.refresh_text();
}

void App::work(std::function<void()> job) {
    std::thread(std::move(job)).detach();
}

void App::confirm(const std::string& title, const std::string& text, const std::string& action, std::function<void()> then) {
    confirmed_ = std::move(then);
    ui.set_tr("dialog-title", title);
    ui.set_tr("dialog-text", text);
    ui.set_tr("dialog-action", action);
    ui.set_hidden("dialog", false);
}

void App::game_changed(bool running) {
    // Several can run at the same time.
    const bool playing = game_registry_running_count() > 0;
    set_playing(playing);
    ui.post([this, running, playing] {
        const Json settings = storage::settings();
        if (running && is_true(settings.get(), "hideOnLaunch")) hide_window();
        if (!playing && is_true(settings.get(), "reopenOnStop")) show_window();
    });
}

void App::show_window() {
    ui.show();
    ui.post([this] {
        hidden_ = false;
        if (sees("message")) chat_.look();
    });
}

// Without an icon near the clock, a hidden window could not come back.
void App::hide_window() {
    hidden_ = tray_;
    if (tray_) ui.hide();
    else ui.minimize();
}

void App::sign_in() {
    ui.set_disabled("login", true);
    ui.set_tr("login-text", "login.progress");
    work([this] {
        const bool ok = ms_auth_login(storage::account_path().c_str()) == 0;
        if (ok) rpc_set_idle();
        ui.post([this, ok] {
            ui.set_disabled("login", false);
            ui.set_tr("login-text", ok ? "login.button" : "login.failed");
            if (!ok) return;
            account_ = storage::account();
            enter();
        });
    });
}

void App::sign_out() {
    remove(storage::account_path().c_str());
    remove(storage::path("skin.png").c_str());
    ui.set_picture("player", "");
    chat_.sign_out();
    friends_.sign_out();
    rpc_set_login();
    show_page("login");
}

int native_ui_run(void) {
    auto* app = new App();
    std::string error;
    if (!app->open(error)) {
        log_msg("warn", "Native interface not available: %s\n", error.c_str());
        return 0;
    }
    g_app = app;
    app->run();
    return 1;
}
