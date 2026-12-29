#include "app.hpp"
#include "desktop.hpp"
#include "net.hpp"
#include "socket.hpp"
#include "text.hpp"

#include <algorithm>
#include <atomic>
#include <filesystem>
#include <thread>

extern "C" {
#include "../../../include/app/app.h"
#include "../../../include/app/assets_loader.h"
#include "../../../include/config/config.h"
#include "../../../include/core/logger.h"
#include "../../../include/discord/rpc_helpers.h"
#include "../../../include/ipc/bridge.h"
#include "../../../include/launch/account_store.h"
#include "../../../include/launch/game_registry.h"
#include "../../../include/net/ms_auth.h"
#include "../../../include/platform/paths.h"
#include "../../../include/platform/platform_defines.h"
#include "../../../include/ui/native.h"
}

bool read_asset(const char* path, std::string& content) {
    const uint8_t* data = nullptr;
    size_t size = 0;
    if (!assets_get_file(path, &data, &size)) return false;
    content.assign(reinterpret_cast<const char*>(data), size);
    assets_free_buffer(data);
    return true;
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

// The look of someone without account.
const char kSteve[] = "8667ba71b85a4004af54457a9734eed7";

// For the functions of the C code that have no argument. Never deleted: its threads can still work when
// the application stops.
std::atomic<App*> g_app{nullptr};

// When Husk cannot be loaded, its translations cannot either.
std::string startup_text(const std::string& key) {
    std::string content, language = text_of(storage::settings().get(), "lang");
    if (language.empty() || !read_asset(("lang/" + language + ".json").c_str(), content)) read_asset("lang/en-us.json", content);
    const Json json = parse_json(content);
    const cJSON* value = json.get();
    for (size_t begin = 0; begin != std::string::npos;) {
        const size_t end = key.find('.', begin);
        value = cJSON_GetObjectItemCaseSensitive(value, key.substr(begin, end - begin).c_str());
        begin = end == std::string::npos ? end : end + 1;
    }
    return cJSON_IsString(value) ? value->valuestring : "{error}";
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
    for (const char* name : {"logo-tint", "logo-shade", "logo-highlight", "cape-ceroclient"}) {
        std::string png;
        const std::string file = std::string(name) == "logo-tint" ? "logo-tint-mask" : name;
        if (read_asset(("ui/img/" + file + ".png").c_str(), png)) ui.set_picture(name, png);
    }
    bind();
    return true;
}

void App::bind() {
    ui.on_row("click", "tab", [this](const std::string& page, const std::string&) { show_page(page); });
    ui.on_click("minimize", [this] { ui.minimize(); });
    ui.on_click("close", [this] { close_window(); });
    ui.on("close", "", [this](const std::string&) { close_window(); });
    ui.on("focus", "", [this](const std::string& focused) { focused_ = focused == "true"; });
    ui.on("menu", "close", [this](const std::string&) { ui.set_hidden("close-veil", false); });
    ui.on_click("close-veil", [this] { ui.set_hidden("close-veil", true); });
    ui.on_click("menu-hide", [this] {
        ui.set_hidden("close-veil", true);
        hide_window();
    });
    ui.on_click("menu-quit", [this] { ui.quit(); });
    ui.on("escape", "", [this](const std::string&) {
        for (const char* id : {"close-veil", "dialog", "friend-add", "requests-dialog", "instance-new", "instance-edit", "world-invite", "account-offline"}) ui.set_hidden(id, true);
        play_.show_versions(false);
        catalog_.close_pack();
        catalog_.close_details();
        chat_.cancel();
    });
    ui.on_click("dialog-cancel", [this] { ui.set_hidden("dialog", true); });
    ui.on_click("dialog-confirm", [this] {
        ui.set_hidden("dialog", true);
        if (confirmed_) confirmed_();
    });
    for (const char* id : {"login", "account-add"}) ui.on_click(id, [this] { sign_in(); });
    for (const char* id : {"login-offline", "account-add-offline"}) ui.on_click(id, [this] { open_offline(); });
    ui.on_click("offline-cancel", [this] { ui.set_hidden("account-offline", true); });
    ui.on_click("offline-add", [this] { add_offline(); });
    ui.on("submit", "offline-name", [this](const std::string&) { add_offline(); });
    ui.on_row("click", "login-account", [this](const std::string& uuid, const std::string&) { use_account(uuid); });
    ui.on_click("player-button", [this] {
        show_page("settings");
        settings_.open("account");
    });
}

void App::run() {
    g_app = this;
    tray_ = desktop::start_tray([] { native_ui_show(); }, [](const char* id) {
        App* app = g_app;
        app->ui.post([app, action = std::string(id)] { app->tray_action(action); });
    });
    settings_.start();
    play_.start();
    instances_.start();
    catalog_.start();
    skins_.start();
    chat_.bind();
    friends_.bind();
    worlds_.bind();
    account_ = storage::account();
    if (account_.name.empty()) {
        show_page("login");
    } else {
        // Shows the last known state at once, then checks the account.
        enter("play");
        work([this, offline = account_.offline] {
            if (offline || !storage::token().empty()) return rpc_set_idle();
            rpc_set_login();
            ui.post([this] { show_page("login"); });
        });
    }
    ui.run();
    playtime_.end_all(); // a game can stay open after the launcher
}

void App::enter(const std::string& page) {
    const bool offline = account_.offline;
    ui.set_text("player", account_.name);
    // They come from the servers, which want a Microsoft account.
    for (const char* tab : {"tab:skins", "tab:message"}) ui.set_hidden(tab, offline);
    show_page(page);
    std::string saved;
    if (!offline && storage::read(storage::path("skin.png"), saved)) ui.set_picture("player", saved);
    player_skin_ = saved;
    saved.clear();
    if (!offline) storage::read(storage::path("cape.png"), saved);
    draw_cape(saved);
    tell_game_player();
    skins_.follow_account();
    work([this, uuid = account_.uuid, offline] {
        const std::string shown = offline ? kSteve : uuid;
        const auto receive = [&](const std::string& address, std::function<void(const std::string&)> then) {
            const net::Reply reply = net::request("GET", "https://mc-heads.net/" + address);
            if (reply.ok()) ui.post([this, uuid, body = reply.body, then] {
                if (uuid == account_.uuid) then(body);
            });
        };
        receive("skin/" + shown, [this, offline](const std::string& png) {
            if (!offline) return set_player_skin(png);
            if (!ui.set_picture("player", png)) return;
            player_skin_ = png;
            tell_game_player();
        });
        receive("avatar/" + shown + "/64", [this](const std::string& png) { ui.set_picture("player-head", png); });
    });
    if (offline) friends_.refresh();
    else friends_.sign_in();
}

void App::set_player_skin(const std::string& png) {
    if (!ui.set_picture("player", png)) return;
    // Kept for the next start.
    storage::write(storage::path("skin.png"), png);
    player_skin_ = png;
    tell_game_player();
}

void App::set_player_cape(const std::string& png) {
    const std::string file = storage::path("cape.png");
    if (draw_cape(png)) storage::write(file, png);
    else remove(file.c_str());
    tell_game_player();
}

void App::from_game(const std::string& request) {
    if (request.empty()) {
        game_player_.clear();
    } else if (text_of(parse_json(request).get(), "type") == "hello") {
        game_player_ = account_.uuid;
        tell_game_player();
    }
}

void App::tell_game_player() {
    if (game_player_.empty() || game_player_ != account_.uuid || player_skin_.empty()) return;
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), "type", "player");
    cJSON_AddStringToObject(json.get(), "name", account_.name.c_str());
    cJSON_AddStringToObject(json.get(), "skin", net::base64(player_skin_).c_str());
    if (!player_cape_.empty()) cJSON_AddStringToObject(json.get(), "cape", net::base64(player_cape_).c_str());
    bridge_send_to_game(print_json(json).c_str());
}

// From the front, a cape is hidden by the player. Only turns when it appears or goes: the mouse can turn it too.
bool App::draw_cape(const std::string& png) {
    const bool drawn = ui.set_picture("player-cape", png) && !png.empty();
    if (drawn != caped_) ui.set("player-skin", "yaw", drawn ? "115" : "26");
    caped_ = drawn;
    player_cape_ = drawn ? png : "";
    return drawn;
}

void App::show_page(const std::string& page) {
    const bool login = page == "login";

    page_ = page;
    ui.set_hidden("tabs", login);
    refresh_tray();
    if (login) show_login();
    for (const char* name : {"play", "instances", "content", "skins", "message", "settings", "login"}) ui.set_hidden(std::string("page:") + name, page != name);
    for (const char* name : {"play", "instances", "skins", "message", "settings"})
        ui.set_active(std::string("tab:") + name, page == name || (page == "content" && std::string(name) == "instances"));
    if (page == "instances") instances_.open();
    if (page == "skins") skins_.open();
    if (page == "message") chat_.look();
    if (page == "settings") settings_.show();
}

// The texts made of several parts. The others follow the language alone.
void App::refresh_text() {
    play_.refresh_text();
    instances_.refresh_text();
    catalog_.refresh_text();
    friends_.refresh_text();
    chat_.refresh_text();
    skins_.refresh_text();
}

void App::refresh_tray() {
    using Lines = std::vector<desktop::Line>;
    constexpr size_t kInstances = 8, kFriends = 12;
    Lines lines;
    const auto add = [&](const std::string& id, const std::string& label, int depth = 0) { lines.push_back({id, label, depth}); };
    const auto counted = [](const std::string& text, size_t count) { return count ? text + " (" + std::to_string(count) + ")" : text; };

    if (page_ != "login" && !account_.name.empty()) {
        add("", account_.name);
        if (!account_.offline) add("page:skins", ui.tr("nav.skins"), 1);
        add("logout", ui.tr("settings.account.logout.button"), 1);
        add("", "");
        if (play_.running()) add("stop", ui.tr("play.close") + " Minecraft");
        else add("play", play_.label());
        add("versions", ui.tr("tray.versions"));
        add("page:instances", ui.tr("nav.instances"));
        const auto& instances = instances_.list();
        for (size_t i = 0; i < instances.size() && i < kInstances; ++i) add("instance:" + instances[i].id, instances[i].name, 1);
        if (!instances.empty()) {
            add("", "", 1);
            add("page:instances", ui.tr("instances.title"), 1);
        }
        add("", "");
    }
    if (page_ != "login" && !account_.name.empty() && !account_.offline) {
        Lines online;
        for (const Friends::Friend& one : friends_.list())
            if (one.status != "offline") online.push_back({"chat:" + one.uuid, one.name + " · " + ui.tr("friends." + one.status), 1});
        add("", counted(ui.tr("play.friends"), online.size()));
        if (online.size() > kFriends) online.resize(kFriends);
        lines.insert(lines.end(), online.begin(), online.end());
        if (!online.empty()) add("", "", 1);
        add("requests", counted(ui.tr("play.requests"), friends_.requests()), 1);
        add("add-friend", ui.tr("play.addFriend"), 1);
        add("page:message", counted(ui.tr("chat.title"), static_cast<size_t>(chat_.unread())));
        add("", "");
    }
    add("", ui.tr("tray.folders"));
    add("folder:", ui.tr("tray.game"), 1);
    add("folder:screenshots", ui.tr("tray.screenshots"), 1);
    add("folder:resourcepacks", ui.tr("tray.packs"), 1);
    if (page_ != "login") add("page:settings", ui.tr("settings.title"));
    add("report", ui.tr("tray.report"));
    add("", "");
    add("show", ui.tr("tray.show"));
    add("quit", ui.tr("closeMenu.quit"));

    // A menu that is replaced closes: only when it is different.
    if (lines == tray_lines_) return;
    tray_lines_ = std::move(lines);
    if (tray_) desktop::set_tray(tray_lines_);
}

// The menu can be older than the state of the launcher.
void App::tray_action(const std::string& id) {
    const size_t cut = id.find(':');
    const std::string kind = id.substr(0, cut), value = cut == std::string::npos ? "" : id.substr(cut + 1);
    if (kind == "quit") return ui.quit();
    if (kind == "report") return desktop::open_file("https://github.com/CeroStudio/Cero-Client/issues");
    if (kind == "folder") {
        std::error_code ignored;
        const std::string folder = value.empty() ? client_path : storage::path(value.c_str());
        std::filesystem::create_directories(folder, ignored);
        return desktop::open_file(folder);
    }
    if (kind == "stop") return play_.stop();
    show_window();
    if (page_ == "login" || kind == "show") return;
    if (account_.offline && (kind == "chat" || kind == "requests" || kind == "add-friend" || kind == "world" || value == "skins" || value == "message")) return;
    if (kind == "page") show_page(value);
    if (kind == "logout") ask_sign_out();
    if (kind == "play" || kind == "versions") show_page("play");
    if (kind == "play") play_.launch();
    if (kind == "versions") play_.show_versions(true);
    if (kind == "instance") {
        show_page("instances");
        instances_.launch(value);
    }
    if (kind == "chat") {
        show_page("message");
        chat_.open(value);
    }
    if (kind == "world") worlds_.accept(value);
    if (kind == "requests" || kind == "add-friend") {
        show_page("play");
        if (kind == "requests") friends_.open_requests();
        else if (friends_.reachable()) friends_.open_add();
    }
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
        if (running && storage::enabled("hideOnLaunch")) hide_window();
        if (!playing && storage::enabled("reopenOnStop")) show_window();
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
    hidden_ = tray_ && desktop::tray_shown();
    if (hidden_) ui.hide();
    else ui.minimize();
}

void App::close_window() {
    if (storage::enabled("quitOnClose")) ui.quit();
    else hide_window();
}

void App::sign_in() {
    if (signing_in_ || changing_account_) return;
    signing_in_ = true;
    const auto show = [this](const char* text) {
        for (const char* id : {"login", "account-add"}) ui.set_disabled(id, signing_in_);
        ui.set_tr("login-text", text);
        ui.set_tr("account-add-text", std::string(text) == "login.button" ? "settings.accounts.addMicrosoft" : text);
    };
    show("login.progress");
    work([this, show] {
        const bool ok = ms_auth_login(storage::account_path().c_str()) == 0;
        ui.post([this, show, ok] {
            signing_in_ = false;
            show(ok ? "login.button" : "login.failed");
            if (ok) change_account([] { return true; });
        });
    });
}

void App::change_account(std::function<bool()> job, std::function<void()> failed) {
    if (changing_account_) return;
    changing_account_ = true;
    settings_.show_accounts();
    work([this, job = std::move(job), failed = std::move(failed)] {
        const bool ok = job();
        ui.post([this, ok, failed] {
            changing_account_ = false;
            if (!ok) {
                if (failed) failed();
                return settings_.show_accounts();
            }
            const bool login = page_ == "login";
            leave();
            account_ = storage::account();
            const bool signed_in = !account_.name.empty();
            work([signed_in] { signed_in ? rpc_set_idle() : rpc_set_login(); });
            if (!signed_in) return show_page("login");
            enter(login ? "play" : "settings");
            // Too old, or removed by Microsoft.
            work([this, uuid = account_.uuid, offline = account_.offline] {
                if (offline || !storage::token().empty()) return;
                ui.post([this, uuid] { if (uuid == account_.uuid) show_page("login"); });
            });
        });
    });
}

void App::use_account(const std::string& uuid) {
    change_account([uuid] { return account_use(storage::account_path().c_str(), uuid.c_str()) == 0; });
}

void App::open_offline() {
    ui.set("offline-name", "value", "");
    ui.set_text("offline-message", "");
    ui.set_hidden("account-offline", false);
    ui.focus("offline-name");
}

void App::add_offline() {
    const std::string name = trimmed(ui.value("offline-name"));
    if (!account_valid_name(name.c_str())) return ui.set_tr("offline-message", "friends.error.name");
    change_account([this, name] {
        const bool ok = account_add_offline(storage::account_path().c_str(), name.c_str()) == 0;
        if (ok) ui.set_hidden("account-offline", true);
        return ok;
    }, [this] { ui.set_tr("offline-message", "content.error.write"); });
}

// The other accounts still work when the one in use does not.
void App::show_login() {
    ui.set_text("player", "");
    std::vector<storage::Account> accounts = storage::other_accounts();
    const storage::Account current = storage::account();
    bool microsoft = !current.name.empty() && !current.offline;
    for (const storage::Account& one : accounts) microsoft |= !one.offline;
    ui.set_hidden("login-offline", !microsoft);
    ui.clear("login-accounts");
    ui.set_hidden("login-accounts", !microsoft || accounts.empty());
    if (!microsoft) return;
    for (const storage::Account& one : accounts) {
        const std::string key = "login-account:" + one.uuid;
        if (!ui.add("login-accounts", "login-account", key)) continue;
        ui.set_text(key + "/name", one.name);
        ui.set_tr(key + "/kind", one.offline ? "settings.accounts.offline" : "settings.accounts.microsoft");
        if (!one.offline) friends_.show_head(key, one.uuid);
    }
}

void App::ask_remove_account(const storage::Account& account) {
    const std::vector<storage::Account> others = storage::other_accounts();
    const bool last = account.uuid == account_.uuid && !account.offline
        && std::none_of(others.begin(), others.end(), [](const storage::Account& one) { return !one.offline; });
    const auto remove = [this, uuid = account.uuid] {
        change_account([uuid] {
            account_remove(storage::account_path().c_str(), uuid.c_str());
            return true;
        });
    };
    if (last) return confirm("settings.logoutModal.confirm", "settings.logoutModal.warning", "settings.account.logout.button", remove);
    confirm("settings.accounts.removeTitle", "settings.accounts.removeText", "friends.remove", remove);
    ui.set_text("dialog-text", filled(ui.tr("settings.accounts.removeText"), "{name}", account.name));
}

// Nothing of the account must stay on the screen.
void App::leave() {
    if (account_.uuid != storage::account().uuid) {
        for (const char* file : {"skin.png", "cape.png"}) remove(storage::path(file).c_str());
        for (const char* picture : {"player", "player-head"}) ui.set_picture(picture, "");
        draw_cape("");
    }
    chat_.sign_out();
    worlds_.sign_out();
    notifications_.clear();
    friends_.sign_out();
}

int native_ui_run(void) {
    auto* app = new App();
    std::string error;
    if (!app->open(error)) {
        log_msg("error", "The interface cannot start: %s\n", error.c_str());
        desktop::show_error(filled(startup_text("startup.failed"), "{error}", error));
        return 0;
    }
    app->run();
    return 1;
}

void native_ui_game(const char* request) {
    App* app = g_app;
    if (!app) return;
    app->ui.post([app, text = std::string(request ? request : "")] {
        app->from_game(text);
        app->chat().from_game(text);
        app->skins().from_game(text);
        app->worlds().from_game(text);
    });
}

void native_ui_show(void) {
    if (App* app = g_app) app->show_window();
}
