#include "app.hpp"

#include <algorithm>
#include <chrono>
#include <thread>

extern "C" {
#include "../../../include/app/app_state.h"
#include "../../../include/launch/game_registry.h"
#include "../../../include/launch/launch_minecraft.h"
#include "../../../include/utils/process.h"
}

namespace {

// Versions of the in-house loader, the newest first. Instances are not limited.
// Keep in sync with testVersions in agent/build.gradle.kts and with assets/js/core/config.js.
const char* const kVersions[] = {
    "26.4.1", "26.4", "26.3", "26.2", "26.1", "1.21.11", "1.21.4", "1.21.1", "1.20.4", "1.20.1",
    "1.19.4", "1.18.2", "1.17.1", "1.16.5", "1.15.2", "1.14.4", "1.12.2", "1.8.9", "1.7.10",
};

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
    ui.on_click("choose-version", [this] { show_versions(true); });
    ui.on_click("version-veil", [this] { show_versions(false); });
    ui.on("change", "version-search", [this](const std::string& text) { list_versions(text); });
    ui.on_row("click", "version", [this](const std::string& version, const std::string&) {
        choose(version);
        storage::set_last_version(version);
        show_versions(false);
    });
    ui.on_click("stop", [] {
        if (!game_registry_kill("play")) process_kill();
    });

    const std::string saved = storage::last_version();
    const bool known = std::find(std::begin(kVersions), std::end(kVersions), saved) != std::end(kVersions);
    choose(known ? saved : kVersions[0]);
}

void Play::choose(const std::string& version) {
    version_ = version;
    app_.ui.set_text("version", version);
    refresh_text();
}

void Play::refresh_text() {
    app_.ui.set_text("play-text", app_.ui.tr("play.launch") + " " + version_);
}

void Play::show_versions(bool shown) {
    app_.ui.set_hidden("version-veil", !shown);
    if (!shown) return;
    app_.ui.set("version-search", "value", "");
    app_.ui.focus("version-search");
    list_versions("");
}

void Play::list_versions(const std::string& search) {
    app_.ui.clear("versions");
    for (const std::string version : kVersions) {
        if (version.find(search) == std::string::npos) continue;
        const std::string key = "version:" + version;
        app_.ui.add("versions", "version-row", key);
        app_.ui.set_text(key + "/name", version);
        app_.ui.set_active(key, version == version_);
    }
}

void Play::launch() {
    const unsigned game = game_registry_begin("play");
    if (!game) return;
    ++launch_;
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

    app_.work([this, version = version_, game] {
        LaunchUserdata data = {};
        data.ui = this;
        data.game_running = const_cast<int*>(&game_running);
        data.key = "play";
        data.gen = game;
        data.on_game = [](void* play, const char*, int running) { static_cast<Play*>(play)->game(running); };
        launch_minecraft(version.c_str(), [](const char* step, int percent, void* data) {
            static_cast<Play*>(static_cast<LaunchUserdata*>(data)->ui)->progress(step, percent);
        }, &data);
        game_registry_finish("play", game);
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
    app_.set_playing(running);
    app_.ui.post([this, running] {
        app_.ui.set_hidden("play-group", running);
        app_.ui.set_hidden("stop", !running);
        Json settings = storage::settings();
        if (running && is_true(settings.get(), "hideOnLaunch")) app_.hide_window();
        if (!running && is_true(settings.get(), "reopenOnStop")) app_.show_window();
    });
}
