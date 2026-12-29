// Goes through the screens of the native interface like a player, with a picture of each of them.
// Started by run.py, with a fake account and a fake server.
#include "../../src/ui/native/app.hpp"
#include "../../src/ui/native/net.hpp"

#include <curl/curl.h>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <thread>

extern "C" {
#include "../../include/app/assets_loader.h"
#include "../../include/config/config.h"
}

// What the launcher tells the game.
std::vector<std::string> told;
std::mutex told_mutex;
extern "C" void __wrap_bridge_send_to_game(const char* message) {
    const std::lock_guard<std::mutex> lock(told_mutex);
    told.push_back(message);
}

namespace {

// The last message of this type with this text in it.
std::string last(const std::string& type, const std::string& part = "") {
    const std::lock_guard<std::mutex> lock(told_mutex);
    for (auto line = told.rbegin(); line != told.rend(); ++line)
        if (line->find("\"type\":\"" + type + "\"") != std::string::npos && line->find(part) != std::string::npos) return *line;
    return "";
}

int failures = 0;

void check(bool ok, const char* what) {
    printf("%s %s\n", ok ? "ok    " : "FAILED", what);
    fflush(stdout);
    if (!ok) ++failures;
}

bool wait(const std::function<bool()>& ready) {
    for (int i = 0; i < 40; ++i) {
        if (ready()) return true;
        std::this_thread::sleep_for(std::chrono::milliseconds(50));
    }
    return false;
}

void pause(int ms) { std::this_thread::sleep_for(std::chrono::milliseconds(ms)); }

} // namespace

int main(int, char** argv) {
    const std::string out = argv[2];
    curl_global_init(CURL_GLOBAL_DEFAULT);
    init_config();
    if (!assets_load(argv[1], argv[0])) return 2;

    const auto begin = std::chrono::steady_clock::now();
    auto* app = new App();
    std::string error;
    if (!app->open(error)) {
        printf("%s\n", error.c_str());
        return 2;
    }
    const auto end = std::chrono::steady_clock::now();
    printf("window, languages, theme and XML: %.1f ms\n", std::chrono::duration<double, std::milli>(end - begin).count());

    std::thread([app, out] {
        husk::Window& ui = app->ui;
        auto shot = [&](const char* name, int width = 1100, int height = 600, float scale = 1) {
            check(ui.snapshot((out + "/" + name + ".png").c_str(), width, height, scale), name);
        };
        auto text = [&](const std::string& id, const std::string& wanted) {
            return wait([&] { return ui.value(id) == wanted; });
        };
        auto click = [&](const std::string& id) {
            const bool ok = ui.click(id);
            pause(60); // the main thread answers
            return ok;
        };
        pause(800);
        check(text("friend:a2/name", "Malo_with_a_very_long_name_here"), "friends of the server");
        shot("play");
        shot("play-2x", 2200, 1200, 2);
        ui.set("friend:a2/state", "hover", "true");
        pause(700);
        shot("friend-state");
        ui.set("friend:a2/state", "hover", "false");

        check(click("choose-version"), "opens the versions");
        shot("versions");
        check(!click("family:1.13"), "CeroClient only has its versions");
        check(click("family:1.16") && text("version", "1.16.5"), "a card takes its newest version");
        check(click("family:1.21") && text("version", "1.21.11"), "chooses another card");
        check(click("release:1.21.4"), "chooses a version of the card");
        check(text("version", "1.21.4") && text("play-text", "Jouer 1.21.4"), "version chosen");
        check(storage::last_version() == "1.21.4" && !storage::last_vanilla(), "version saved");
        shot("versions-chosen");
        check(click("play-loader:vanilla") && text("version-loader", "Vanilla"), "without CeroClient");
        check(wait([&] { return ui.value("family:1.7/name") == "1.7"; }) && !click("family:1.7"), "the oldest ones are further down");
        ui.set("families-scroll", "scroll", "end");
        shot("versions-down");
        check(click("family:1.7") && text("version", "1.7.10"), "after scrolling");
        ui.set("families-scroll", "scroll", "start");
        check(wait([&] { return click("family:1.13"); }) && text("version", "1.13.2"), "every version of Mojang");
        check(storage::last_version() == "1.13.2" && storage::last_vanilla(), "loader saved");
        click("family:1.21");
        shot("versions-vanilla");
        shot("versions-large", 1700, 950);
        click("family:1.13");
        check(click("play-loader:cero") && text("version", "26.4.1"), "back to a version that CeroClient has");
        check(click("versions-close") && !click("family:1.16"), "closes the versions");

        // The menu of the icon near the clock.
        auto line = [&](const std::string& id, const std::string& label) {
            return wait([&] {
                for (const desktop::Line& one : app->tray()) if (one.id == id && one.label == label) return true;
                return false;
            });
        };
        auto choose = [&](const std::string& id) {
            ui.post([app, id] { app->tray_action(id); });
            pause(150);
        };
        for (const desktop::Line& one : app->tray()) printf("       %*s%s\n", one.depth * 4, "", one.label.empty() ? "--------" : one.label.c_str());
        check(line("play", "Jouer 26.4.1") && line("", "Testeur") && line("", "Amis (2)") && line("chat:a3", "Léa · En ligne"), "menu of the icon");
        choose("versions");
        check(click("family:1.16") && line("play", "Jouer 1.16.5"), "it opens the versions, and follows the choice");
        choose("chat:a3");
        check(text("chat-name", "Léa") && app->sees("message"), "it opens a conversation");
        choose("logout");
        check(!click("tab:play") && click("dialog-cancel"), "it asks before logging out");
        choose("page:settings");
        check(app->sees("settings"), "it opens a page");
        choose("versions");
        check(click("family:26") && click("versions-close"), "back");

        check(click("tab:skins"), "opens the skins");
        check(text("skin:5/name", "kai"), "skins of the server");
        pause(700);
        shot("skins");
        shot("skins-large", 1600, 900);
        check(!click("wear"), "the worn skin cannot be worn again");
        check(click("skin:3") && text("preview-name", "ari"), "looks at a skin");
        check(click("wear"), "wears it");
        pause(400);
        check(click("preview-star"), "adds a favorite");
        check(click("filter:favorites") && text("count-favorites", "2"), "favorites");
        pause(300);
        shot("skins-favorites");
        check(click("delete"), "asks before deleting");
        shot("skins-delete");
        check(!click("tab:play"), "the question is in front");
        check(click("dialog-confirm") && text("count-all", "7"), "deletes");

        check(click("filter:capes"), "opens the capes");
        pause(400);
        check(click("cape:ceroclient") && !click("cape:from-a-newer-server"), "wears one, without those it does not know");
        pause(300);
        shot("capes");
        check(text("cape:1a-1/name", "Migrator"), "the capes of Mojang too");
        check(click("cape:1a-2"), "wears one of Mojang");
        pause(400);
        shot("capes-mojang");
        click("tab:play");
        std::string kept, other;
        check(storage::read(storage::path("cape.png"), kept) && !kept.empty(), "the cape is on the first page, and kept for the next start");
        shot("play-cape");
        click("tab:skins");
        check(ui.value("skins-message").empty(), "without an error");
        net::request("GET", net::kApi + "/down/mojang");
        check(click("cape:1a-1") && text("skins-message", ui.tr("skins.error.mojang")), "Mojang does not answer");
        check(ui.value("skins-message").size() > 10, "it is said");
        net::request("GET", net::kApi + "/down/laby");
        check(click("filter:history") && text("skins-message", ui.tr("skins.error.history")), "laby.net does not answer");
        net::request("GET", net::kApi + "/down/");
        click("filter:all");
        check(click("filter:history") && text("old:0a2/name", "30/11/2024"), "the old skins");
        pause(500);
        check(!click("wear"), "none is chosen");
        check(click("old:0a1") && text("preview-name", "09/03/2021"), "chooses one that is in the library");
        shot("skins-old");
        check(click("wear"), "wears it");
        pause(400);
        check(text("count-all", "7"), "it is not added again");
        check(click("old:0a3") && click("wear"), "wears one that is not there");
        check(text("count-all", "8") && ui.value("skins-message").empty(), "it goes in the library");
        shot("skins-old-worn");
        check(click("filter:capes"), "back to the capes");
        pause(300);
        // The same page in the game.
        auto ask = [&](const std::string& type, const std::string& id = "") {
            ui.post([app, type, id] { app->skins().from_game("{\"type\":\"" + type + "\"" + (id.empty() ? "" : ",\"id\":\"" + id + "\"") + "}"); });
            pause(400);
        };
        const auto idle = [](const std::string& text) { return text.find("\"busy\":false") != std::string::npos; };
        check(last("wardrobe").empty() && last("worn_skin").empty(), "nothing is told without a game");
        ask("hello");
        ask("wardrobe");
        check(idle(last("wardrobe")) && !last("wardrobe", "\"Migrator\"").empty() && last("wardrobe", "\"0a2\"").empty(), "the game receives the skins and the capes");
        check(!last("picture", "\"player\"").empty() && !last("picture", "\"skin-5\"").empty() && !last("picture", "\"cape-1a-2\"").empty(), "with the pictures");
        ask("wardrobe_previous");
        check(!last("wardrobe", "\"30/11/2024\"").empty() && !last("picture", "\"old-0a2\"").empty(), "then the old skins");
        ask("wear_skin", "5");
        check(last("worn_skin").find("\"slim\":false,\"data\":\"iVBOR") != std::string::npos && idle(last("wardrobe")), "it wears a skin");
        ask("wear_old", "0a1");
        check(!last("worn_skin", "\"slim\":").empty() && last("worn_skin").find("\"slim\":true") != std::string::npos, "then an old one, with slim arms");
        ask("wear_cape", "ceroclient");
        check(last("worn_cape").find("\"id\":\"ceroclient\"") != std::string::npos && last("worn_cape").find("data") == std::string::npos, "it wears our cape");
        ask("wear_cape", "1a-1");
        check(!last("worn_cape", "\"id\":\"1a-1\",\"data\"").empty(), "then one of Mojang, with its picture");
        check(storage::read(storage::path("cape.png"), other) && !other.empty() && other != kept, "the first page follows");
        const size_t before = told.size();
        ask("wear_skin", "999");
        ask("wear_cape", "../x");
        check(told.size() == before + 2 && idle(last("wardrobe")), "what the player does not have changes nothing");
        ask("wear_skin", "4");
        check(click("cape:none") && click("filter:all") && click("skin:5"), "takes it off");
        check(wait([] { std::string none; return !storage::read(storage::path("cape.png"), none); }), "also on the first page");

        check(click("tab:settings"), "opens the settings");
        ui.set("settings-scroll", "scroll", "end");
        check(click("switch:hideOnLaunch"), "changes a setting");
        check(click("section:interface"), "opens a section");
        for (const auto& [code, name] : ui.languages()) {
            click("tab:settings");
            click("choose-language");
            if (code == "vi-vn") shot("languages");
            ui.set("languages", "scroll", "language:" + code);
            check(click("language:" + code), name.c_str());
            pause(150);
            shot(("settings-" + code).c_str());
            click("tab:skins");
            pause(400);
            shot(("skins-" + code).c_str());
        }
        click("tab:play");
        ui.set_language("fr-fr");
        ui.set_hidden("launch", false);
        app->show_page("play");
        pause(100);
        shot("launch");
        ui.set_hidden("launch", true);
        app->ui.post([app] { app->show_page("login"); });
        pause(200);
        shot("login");
        Json settings = storage::settings();
        check(is_true(settings.get(), "hideOnLaunch") && !text_of(settings.get(), "lang").empty(), "settings saved");
        ui.hide();
        pause(500);
        ui.show();
        pause(500);
        printf("window hidden, then shown again\n");
        printf("%d failure(s)\n", failures);
        ui.quit();
    }).detach();
    app->run();
    fflush(stdout);
    _Exit(failures ? 1 : 0);
}
