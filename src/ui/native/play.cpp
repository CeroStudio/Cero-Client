#include "app.hpp"
#include "net.hpp"
#include "text.hpp"

#include <algorithm>
#include <chrono>
#include <filesystem>
#include <thread>

extern "C" {
#include "../../../include/launch/game_registry.h"
#include "../../../include/launch/launch_minecraft.h"
#include "../../../include/utils/process.h"
}

namespace {

// Versions of the in-house loader, the newest first. Instances are not limited.
// Keep in sync with testVersions in agent/build.gradle.kts.
const char* const kVersions[] = {
    "26.4.1", "26.4", "26.3", "26.2", "26.1", "1.21.11", "1.21.4", "1.21.1", "1.20.4", "1.20.1",
    "1.19.4", "1.18.2", "1.17.1", "1.16.5", "1.15.2", "1.14.4", "1.12.2", "1.8.9", "1.7.10",
};

// Big versions, with the official art of their update. It is not ours: it is not in the launcher, which asks the wiki
// of Minecraft for it once. The older versions are for the instances.
struct Family {
    const char *name, *art;
    const char* crop; // see "crop" in Husk: the title of the poster stays outside
};
const Family kFamilies[] = {
    {"26", "Deep_Freeze_Key_Art.png", "0.47 0.52 1.3"},
    {"1.21", "Tricky_Trials_Key_Art.png", "0.53 0.7 1.7"},
    {"1.20", "Trails_%26_Tales_key_art.png", "0.5 0.68 1.7"},
    {"1.19", "Wild_key_art.png", "0.495 0.5 1.05"},
    {"1.18", "Caves_%26_Cliffs_Part_II.png", "0.54 0.58 1.2"},
    {"1.17", "Caves_%26_Cliffs_cover_art.png", "0.52 0.6 1.3"},
    {"1.16", "NetherUpdateArtwork.png", "0.51 0.63 1.35"},
    {"1.15", "Buzzy_Bees.png", "0.54 0.5 1.25"},
    {"1.14", "Village_%26_Pillage_banner.png", "0.4 0.64 1.4"},
    {"1.13", "Update_Aquatic.jpg", "0.49 0.45 1.15"},
    {"1.12", "World_of_Color_Update.png", "0.69 0.52 1.4"},
    {"1.11", "ExplorationUpdateFull.jpg", "0.42 0.52 1.15"},
    // No poster for 1.10, 1.8 and 1.7: what they added, then the one of the game.
    {"1.10", "Mm-polar-bear-header.png", "0.495 0.56 1.15"},
    {"1.9", "Combat_Update.png", "0.39 0.24 2.1"},
    {"1.8", "Boss_Update_artwork.png", "0.715 0.65 1.7"},
    {"1.7", "MC_key_art.png", "0.56 0.52 1.5"},
};
constexpr unsigned kArtSide = 800;
constexpr size_t kArtLimit = 8 * 1024 * 1024;

bool is_family(const std::string& name) {
    return std::any_of(std::begin(kFamilies), std::end(kFamilies), [&](const Family& one) { return name == one.name; });
}

// "1.21.4" is in 1.21, and "26.4.1" in 26.
std::string family_of(const std::string& version) {
    const size_t first = version.find('.');
    return version.substr(0, version.rfind("1.", 0) == 0 ? version.find('.', first + 1) : first);
}

bool has(const std::vector<std::string>& list, const std::string& one) {
    return std::find(list.begin(), list.end(), one) != list.end();
}

bool installed(const std::string& version) {
    std::error_code error;
    const std::string file = "versions/" + version + "/" + version + ".jar";
    return std::filesystem::exists(storage::path(file.c_str()), error);
}

// Parts shown during a launch, with the steps of the C code that belong to them.
struct Phase {
    const char* name;
    std::vector<std::string> steps;
};
const std::vector<Phase> kPhases = {
    {"account", {"account", "token"}}, {"manifest", {"manifest", "metadata"}},
    {"client", {"client", "remap"}},   {"libraries", {"libraries"}},
    {"natives", {"natives"}},          {"assets", {"assets"}},
    {"java", {"java", "prepare"}},     {"start", {"start"}},
};

void after(std::chrono::milliseconds delay, std::function<void()> then) {
    std::thread([delay, then = std::move(then)] {
        std::this_thread::sleep_for(delay);
        then();
    }).detach();
}

} // namespace

void Play::start() {
    husk::Window& ui = app_.ui;
    for (const Phase& phase : kPhases) {
        const std::string key = std::string("phase:") + phase.name;
        ui.add("launch-phases", "phase", key);
        ui.set_tr(key + "/name", std::string("launch.phase.") + phase.name);
    }
    ui.on_click("play", [this] { launch(); });
    ui.on_click("choose-version", [this] { show_versions(!choosing_); });
    ui.on_click("versions-close", [this] { show_versions(false); });
    ui.on_row("click", "play-loader", [this](const std::string& loader, const std::string&) {
        choose_loader(loader == "vanilla");
        save();
        list_versions();
    });
    ui.on_row("click", "family", [this](const std::string& family, const std::string&) {
        if (family == family_of(version_)) return;
        for (const std::string& version : versions()) {
            if (family_of(version) != family) continue;
            app_.ui.set_active("family:" + family_of(version_), false);
            app_.ui.set_active("family:" + family, true);
            choose(version);
            save();
            return list_releases();
        }
    });
    ui.on_row("click", "release", [this](const std::string& version, const std::string&) {
        app_.ui.set_active("release:" + version_, false);
        app_.ui.set_active("release:" + version, true);
        choose(version);
        save();
    });
    ui.on_click("stop", [this] { stop(); });

    // The list of Mojang is only asked when the player looks at it.
    version_ = storage::last_version();
    vanilla_ = storage::last_vanilla() && !version_.empty();
    if (vanilla_) choose(version_);
    else choose_loader(false);
}

void Play::choose(const std::string& version) {
    version_ = version;
    app_.ui.set_text("version", version);
    app_.ui.set_text("version-loader", vanilla_ ? "Vanilla" : "CeroClient");
    refresh_text();
}

// Keeps the version, or the closest one that exists with this loader.
void Play::choose_loader(bool vanilla) {
    vanilla_ = vanilla;
    const std::vector<std::string> all = versions();
    if (has(all, version_)) return choose(version_);
    const auto close = std::find_if(all.begin(), all.end(), [&](const std::string& one) { return family_of(one) == family_of(version_); });
    choose(close == all.end() ? all.front() : *close);
}

void Play::save() const { storage::set_last_played(version_, vanilla_); }

std::vector<std::string> Play::versions() const {
    if (vanilla_ && !released_.empty()) return released_;
    return {std::begin(kVersions), std::end(kVersions)};
}

void Play::refresh_text() {
    app_.ui.set_text("play-text", label());
    show_time();
    app_.refresh_tray();
}

// In this version, then in all of them if there are others.
void Play::show_time() {
    husk::Window& ui = app_.ui;
    const storage::PlayTime time = storage::play_time(version_);
    std::string text = filled(ui.tr("time.played"), "{time}", written_duration(ui, time.version));
    if (time.total > time.version) text += " · " + filled(ui.tr("time.total"), "{time}", written_duration(ui, time.total));
    ui.set_text("version-time", text);
}

std::string Play::label() const { return app_.ui.tr("play.launch") + " " + version_; }

void Play::stop() {
    if (!game_registry_kill("play")) process_kill();
}

void Play::show_versions(bool shown) {
    choosing_ = shown;
    app_.ui.set_hidden("versions-panel", !shown);
    app_.ui.set_hidden("player-skin", shown); // not drawn for nothing
    if (!shown) return;
    find_pictures();
    list_versions();
}

// Those that miss are asked again the next time.
void Play::find_pictures() {
    if (pictures_) return;
    pictures_ = true;
    app_.work([this] {
        std::error_code ignored;
        std::filesystem::create_directories(storage::path("versions-art"), ignored);
        bool complete = true;
        for (const Family& family : kFamilies) {
            const std::string picture = std::string("version-") + family.name;
            const std::string file = storage::path((std::string("versions-art/") + family.name).c_str());
            std::string data;
            if (storage::read(file, data, kArtLimit) && app_.ui.set_picture(picture, data, kArtSide)) continue;
            const std::string name = family.art;
            const net::Reply reply = net::download("https://minecraft.wiki/images/thumb/" + name + "/960px-" + name, "", kArtLimit);
            if (reply.ok() && app_.ui.set_picture(picture, reply.body, kArtSide)) storage::write(file, reply.body);
            else complete = false;
        }
        if (!complete) app_.ui.post([this] { pictures_ = false; });
    });
}

void Play::find_versions() {
    app_.work([this] {
        std::vector<std::string> found;
        for (const Game& game : find_all_games().all)
            if (game.release && is_family(family_of(game.id))) found.push_back(game.id);
        if (found.empty()) return;
        app_.ui.post([this, found] {
            released_ = found;
            if (choosing_ && vanilla_) list_versions();
        });
    });
}

void Play::list_versions() {
    husk::Window& ui = app_.ui;
    if (vanilla_ && released_.empty()) find_versions();
    ui.set_active("play-loader:cero", !vanilla_);
    ui.set_active("play-loader:vanilla", vanilla_);
    ui.set("families", "margin", vanilla_ ? "0 14 0 0" : "0"); // more cards than the window shows: room for the bar
    ui.clear("families");
    const std::vector<std::string> all = versions();
    for (const Family& big : kFamilies) {
        const std::string family = big.name;
        bool any = false, ready = false;
        for (const std::string& version : all) {
            if (family_of(version) != family) continue;
            any = true;
            ready = ready || installed(version);
        }
        if (!any) continue;
        const std::string key = "family:" + family;
        ui.add("families", "family", key);
        ui.set(key + "/picture", "crop", big.crop);
        ui.set(key + "/picture", "src", "version-" + family);
        ui.set_text(key + "/name", family);
        ui.set_hidden(key + "/ready", !ready);
        ui.set_active(key, family == family_of(version_));
    }
    ui.set("families-scroll", "scroll", "family:" + family_of(version_));
    list_releases();
}

// The versions of the chosen card.
void Play::list_releases() {
    husk::Window& ui = app_.ui;
    ui.clear("releases");
    for (const std::string& version : versions()) {
        if (family_of(version) != family_of(version_)) continue;
        const std::string key = "release:" + version;
        ui.add("releases", "release", key);
        ui.set_text(key + "/name", version);
        ui.set_hidden(key + "/ready", !installed(version));
        ui.set_active(key, version == version_);
    }
}

bool Play::launch(const std::string& version) {
    if (std::find(std::begin(kVersions), std::end(kVersions), version) == std::end(kVersions)) return false;
    if (game_registry_running_count() > 0) return false;
    vanilla_ = false; // the world of a friend is joined with CeroClient
    choose(version);
    launch();
    return true;
}

void Play::launch() {
    const unsigned game = game_registry_begin("play");
    if (!game) return;
    ++launch_;
    started_ = version_;
    show_versions(false);
    husk::Window& ui = app_.ui;
    ui.set_disabled("play-group", true);
    ui.set_text("launch-version", "Minecraft " + version_);
    ui.set("launch-step", "color", "muted");
    ui.set("launch-bar", "color", "bright");
    ui.set_tr("launch-step", "launch.init");
    ui.set_progress("launch-bar", 0);
    ui.set_text("launch-percent", "0 %");
    for (const Phase& phase : kPhases) ui.set(std::string("phase:") + phase.name, "opacity", "0.25");
    ui.set_hidden("launch", false);

    app_.work([this, version = version_, vanilla = vanilla_, game] {
        LaunchUserdata data = {};
        data.ui = this;
        data.key = "play";
        data.gen = game;
        data.on_game = [](void* play, const char*, int running) { static_cast<Play*>(play)->game(running); };
        launch_minecraft(version.c_str(), !vanilla, [](const char* step, int percent, void* data) {
            static_cast<Play*>(static_cast<LaunchUserdata*>(data)->ui)->progress(step, percent);
        }, &data);
        game_registry_finish("play", game);
        app_.ui.post([this] { app_.worlds().game_ended(); });
    });
}

// The step is the key of its text. A negative percentage is an error.
void Play::progress(const std::string& step, int percent) {
    app_.ui.post([this, step, percent] {
        husk::Window& ui = app_.ui;
        ui.set_tr("launch-step", step);
        const bool failed = percent < 0;
        if (failed) {
            ui.set("launch-step", "color", "danger");
            ui.set("launch-bar", "color", "danger");
        } else {
            ui.set_progress("launch-bar", percent / 100.0);
            ui.set_text("launch-percent", std::to_string(percent) + " %");
            const std::string name = step.substr(step.rfind('.') + 1);
            auto current = std::find_if(kPhases.begin(), kPhases.end(), [&](const Phase& phase) {
                return std::find(phase.steps.begin(), phase.steps.end(), name) != phase.steps.end();
            });
            if (current != kPhases.end()) {
                for (auto phase = kPhases.begin(); phase <= current; ++phase) {
                    const std::string key = std::string("phase:") + phase->name;
                    ui.set(key, "opacity", phase == current ? "1" : "0.5");
                    ui.set(key + "/dot", "background", phase == current ? "bright" : "online");
                }
            }
        }
        if (failed || percent >= 100) {
            const auto delay = std::chrono::milliseconds(failed ? 4000 : 800);
            after(delay, [this, launch = launch_] {
                app_.ui.post([this, launch] {
                    if (launch == launch_) close_progress();
                });
            });
        }
    });
}

void Play::close_progress() {
    app_.ui.set_hidden("launch", true);
    app_.ui.set_disabled("play-group", false);
}

void Play::game(bool running) {
    if (!running) app_.playtime().end("play");
    else app_.playtime().begin("play", [this, version = started_](long seconds) {
        storage::add_play_time(version, seconds);
        app_.ui.post([this] { show_time(); });
    });
    app_.ui.post([this, running] {
        running_ = running;
        app_.refresh_tray();
        app_.ui.set_hidden("play-group", running);
        app_.ui.set_hidden("stop", !running);
    });
    app_.game_changed(running);
}
