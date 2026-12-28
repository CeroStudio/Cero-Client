#include "app.hpp"
#include "net.hpp"
#include "text.hpp"

#include <algorithm>

extern "C" {
#include "../../../include/instances/instance.h"
#include "../../../include/launch/forge.h"
#include "../../../include/launch/game_registry.h"
#include "../../../include/launch/launch_minecraft.h"
#include "../../../include/config/ram.h"
}

namespace {

struct Loader {
    const char *id, *name;
};
constexpr Loader kLoaders[] = {
    {"vanilla", "Vanilla"}, {"fabric", "Fabric"}, {"forge", "Forge"}, {"neoforge", "NeoForge"}, {"quilt", "Quilt"},
};

const char kGameVersions[] = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
constexpr long kRamStep = 512;

std::string versions_url(const std::string& loader, const std::string& game) {
    if (loader == "fabric") return "https://meta.fabricmc.net/v2/versions/loader/" + net::escaped(game);
    if (loader == "quilt") return "https://meta.quiltmc.org/v3/versions/loader/" + net::escaped(game);
    if (loader == "forge") return "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json";
    return "https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge";
}

long number(const cJSON* object, const char* key) {
    const cJSON* item = cJSON_GetObjectItemCaseSensitive(object, key);
    return cJSON_IsNumber(item) ? static_cast<long>(item->valuedouble) : 0;
}

} // namespace

std::string Instances::loader_name(const std::string& id) {
    for (const Loader& loader : kLoaders)
        if (id == loader.id) return loader.name;
    return id;
}

Games find_all_games() {
    const std::string file = storage::path("version_manifest.json");
    std::string text = net::request("GET", kGameVersions).body;
    Json json = parse_json(text);
    if (cJSON_IsArray(cJSON_GetObjectItemCaseSensitive(json.get(), "versions"))) storage::write(file, text);
    else json = storage::read(file, text, 8 * 1024 * 1024) ? parse_json(text) : nullptr;
    Games games;
    const cJSON* item;
    cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(json.get(), "versions")) {
        const std::string id = text_of(item, "id");
        if (!id.empty()) games.all.push_back({id, text_of(item, "type") == "release"});
    }
    games.latest = text_of(cJSON_GetObjectItemCaseSensitive(json.get(), "latest"), "release");
    return games;
}

void Instances::start() {
    load();
    husk::Window& ui = app_.ui;
    ui.on_click("instance-create", [this] { open_new(); });
    ui.on_click("modpacks", [this] { app_.catalog().open_modpacks(); });
    ui.on_row("click", "instance", [this](const std::string& id, const std::string& part) {
        if (part == "play") launch(id);
        if (part == "stop") stop(id);
        if (part == "edit") open_edit(id);
        if (part == "remove") ask_remove(id);
        if (part == "content")
            if (const Instance* one = find(id)) app_.catalog().open(*one);
    });

    ui.on_click("instance-new-cancel", [this] { app_.ui.set_hidden("instance-new", true); });
    ui.on_click("instance-new-create", [this] { create(); });
    ui.on("submit", "instance-new-name", [this](const std::string&) { create(); });
    ui.on("change", "instance-search", [this](const std::string&) { list_games(); });
    ui.on_click("instance-snapshots", [this] {
        snapshots_ = !snapshots_;
        list_games();
    });
    ui.on_row("click", "loader", [this](const std::string& loader, const std::string&) {
        if (loader == loader_) return;
        loader_ = loader;
        find_loaders();
    });
    ui.on_row("click", "game", [this](const std::string& version, const std::string&) {
        if (version == game_) return;
        if (!marked_.empty()) app_.ui.set_active("game:" + marked_, false);
        app_.ui.set_active("game:" + version, true);
        game_ = marked_ = version;
        find_loaders();
    });
    ui.on_row("click", "build", [this](const std::string& version, const std::string&) {
        app_.ui.set_active("build:" + (build_.empty() ? "auto" : build_), false);
        app_.ui.set_active("build:" + version, true);
        build_ = version == "auto" ? "" : version;
    });

    ui.on_click("instance-edit-cancel", [this] { app_.ui.set_hidden("instance-edit", true); });
    ui.on_click("instance-edit-save", [this] { save(); });
    ui.on("submit", "instance-edit-name", [this](const std::string&) { save(); });
    ui.on("change", "instance-ram", [this](const std::string& value) {
        ram_ = std::atol(value.c_str());
        show_ram();
    });
    ui.on_click("instance-ram-default", [this] {
        own_ram_ = !own_ram_;
        show_ram();
    });
}

void Instances::open() {
    load();
    show();
}

void Instances::refresh_text() { show(); }

void Instances::load() {
    instances_init();
    std::string text(1024 * 1024, '\0');
    instances_.clear();
    if (!instances_list_json(&text[0], text.size())) return;
    const Json list = parse_json(text);
    const cJSON* item;
    cJSON_ArrayForEach(item, list.get()) {
        Instance one;
        one.id = text_of(item, "id");
        one.name = text_of(item, "name");
        one.game = text_of(item, "mcVersion");
        one.loader = text_of(item, "loader");
        one.build = text_of(item, "loaderVersion");
        one.ram = number(item, "ramMb");
        one.created = number(item, "createdAt");
        one.played = number(item, "lastPlayed");
        one.time = number(item, "playSeconds");
        if (!one.id.empty()) instances_.push_back(std::move(one));
    }
    std::stable_sort(instances_.begin(), instances_.end(), [](const Instance& a, const Instance& b) {
        return a.played != b.played ? a.played > b.played : a.created > b.created;
    });
}

const Instances::Instance* Instances::find(const std::string& id) const {
    auto found = std::find_if(instances_.begin(), instances_.end(), [&](const Instance& one) { return one.id == id; });
    return found == instances_.end() ? nullptr : &*found;
}

void Instances::show() {
    app_.refresh_tray();
    husk::Window& ui = app_.ui;
    ui.clear("instances");
    ui.set_hidden("instances-empty", !instances_.empty());
    for (const Instance& one : instances_) {
        const std::string key = "instance:" + one.id;
        ui.add("instances", "instance", key);
        ui.set_text(key + "/name", one.name);
        ui.set_text(key + "/game", "Minecraft " + one.game);
        ui.set_text(key + "/loader", loader_name(one.loader) + (one.build.empty() ? "" : " " + one.build));
        if (one.loader != "vanilla") ui.set(key + "/loader", "color", one.loader);
        ui.set_hidden(key + "/ram", one.ram <= 0);
        ui.set_text(key + "/ram-text", written_memory(ui, one.ram));
        show_state(one.id);
    }
}

// What changes during a launch.
void Instances::show_state(const std::string& id) {
    husk::Window& ui = app_.ui;
    const Instance* one = find(id);
    if (!one) return;
    const std::string key = "instance:" + id;
    const auto found = launches_.find(id);
    const Launch launch = found == launches_.end() ? Launch() : found->second;
    const bool preparing = launch.state == State::preparing;
    const bool running = launch.state == State::running || launch.state == State::closing;
    ui.set_hidden(key + "/live", !running);
    ui.set_hidden(key + "/play", preparing || running);
    ui.set_hidden(key + "/progress", !preparing);
    ui.set_hidden(key + "/stop", !running);
    ui.set_disabled(key + "/stop", launch.state == State::closing);
    ui.set_tr(key + "/stop-text", launch.state == State::closing ? "instances.stopping" : "play.close");
    ui.set_disabled(key + "/remove", preparing || running);
    if (preparing) {
        ui.set_tr(key + "/step", launch.step.empty() ? "instances.launching" : launch.step);
        ui.set_progress(key + "/bar", launch.percent / 100.0);
    }
    ui.set(key + "/last", "color", launch.error.empty() ? "muted" : "danger");
    if (!launch.error.empty()) ui.set_tr(key + "/last", launch.error);
    else if (one->played <= 0) ui.set_tr(key + "/last", "instances.never");
    else ui.set_text(key + "/last", filled(ui.tr("instances.lastPlayed"), "{date}", written_date(ui, local_time(one->played))));
    ui.set_text(key + "/time", filled(ui.tr("time.played"), "{time}", written_duration(ui, one->time)));
}

// --- Game ---

void Instances::launch(const std::string& id) {
    const unsigned game = game_registry_begin(id.c_str());
    if (!game) return;
    launches_[id] = {State::preparing, "", "", 0, game};
    show_state(id);
    app_.work([this, id, game] {
        LaunchUserdata data = {};
        data.ui = this;
        data.key = id.c_str();
        data.gen = game;
        data.on_game = [](void* self, const char* key, int running) { static_cast<Instances*>(self)->game(key, running); };
        launch_instance(id.c_str(), [](const char* step, int percent, void* data) {
            const auto* launch = static_cast<LaunchUserdata*>(data);
            static_cast<Instances*>(launch->ui)->progress(launch->key, step, percent);
        }, &data);
        game_registry_finish(id.c_str(), game);
        app_.ui.post([this, id, game] {
            // Stopped, or never started. The player can already have started it again.
            if (launches_[id].game != game) return;
            launches_[id].state = State::idle;
            load();
            show();
        });
    });
}

// From the thread of the launch, like game().
void Instances::progress(const std::string& id, const std::string& step, int percent) {
    app_.ui.post([this, id, step, percent] {
        Launch& launch = launches_[id];
        if (percent < 0) {
            launch.error = step;
        } else {
            launch.step = step;
            launch.percent = percent;
        }
        show_state(id);
    });
}

void Instances::game(const std::string& id, bool running) {
    if (!running) app_.playtime().end(id);
    else app_.playtime().begin(id, [this, id](long seconds) {
        instance_add_play_time(id.c_str(), seconds);
        app_.ui.post([this, id] {
            ::Instance saved;
            if (!instance_get(id.c_str(), &saved)) return;
            for (Instance& one : instances_)
                if (one.id == id) one.time = saved.play_seconds;
            show_state(id);
        });
    });
    app_.ui.post([this, id, running] {
        launches_[id].state = running ? State::running : State::idle;
        load(); // the date changed
        show();
    });
    app_.game_changed(running);
}

void Instances::stop(const std::string& id) {
    if (!game_registry_kill(id.c_str())) return;
    launches_[id].state = State::closing;
    show_state(id);
}

// --- New instance ---

void Instances::open_new() {
    husk::Window& ui = app_.ui;
    loader_ = "vanilla";
    snapshots_ = false;
    ui.set("instance-new-name", "value", "");
    ui.set("instance-search", "value", "");
    ui.set_hidden("instance-new", false);
    ui.focus("instance-new-name");
    if (games_.empty()) {
        find_games();
    } else {
        game_ = latest_;
        list_games();
    }
    find_loaders();
}

void Instances::fail_new(const std::string& text) {
    app_.ui.set_hidden("instance-new-error", text.empty());
    app_.ui.set_text("instance-new-error", text);
}

void Instances::find_games() {
    app_.ui.clear("games");
    app_.ui.set_hidden("games-empty", false);
    app_.ui.set_tr("games-empty", "instances.loadingVersions");
    app_.work([this] {
        const Games found = find_all_games();
        app_.ui.post([this, found] {
            games_ = found.all;
            latest_ = game_ = found.latest;
            list_games();
            if (games_.empty()) app_.ui.set_tr("games-empty", "instances.fetchError");
            find_loaders();
        });
    });
}

void Instances::list_games() {
    husk::Window& ui = app_.ui;
    const std::string search = trimmed(ui.value("instance-search"));
    ui.clear("games");
    bool any = false;
    marked_.clear();
    for (const Game& game : games_) {
        if ((!snapshots_ && !game.release) || game.id.find(search) == std::string::npos) continue;
        ui.add("games", "game", "game:" + game.id);
        ui.set_text("game:" + game.id + "/name", game.id);
        if (game.id == game_) ui.set_active("game:" + (marked_ = game_), true);
        any = true;
    }
    ui.set("games", "scroll", "start");
    ui.set_hidden("games-empty", any);
    ui.set_tr("games-empty", "instances.noMatch");
    ui.set_active("instance-snapshots", snapshots_);
    ui.set("instance-snapshots", "justify", snapshots_ ? "end" : "start");
}

// The versions of the loader for this game.
void Instances::find_loaders() {
    husk::Window& ui = app_.ui;
    const unsigned question = ++question_;
    for (const Loader& loader : kLoaders) ui.set_active(std::string("loader:") + loader.id, loader_ == loader.id);
    fail_new("");
    build_.clear();
    ui.clear("builds");
    ui.set_hidden("builds-side", loader_ == "vanilla");
    ready_ = loader_ == "vanilla" && !game_.empty();
    ui.set_disabled("instance-new-create", !ready_);
    if (loader_ == "vanilla" || game_.empty()) return;
    ui.set_hidden("builds-loading", false);

    const std::string url = versions_url(loader_, game_);
    const auto known = answers_.find(url);
    if (known != answers_.end()) return list_loaders(known->second);
    app_.work([this, question, url] {
        const net::Reply reply = net::request("GET", url);
        app_.ui.post([this, question, url, reply] {
            if (reply.ok()) answers_[url] = reply.body;
            if (question != question_) return;
            // Fabric and Quilt refuse the games they do not know.
            if (reply.ok() || (reply.status >= 400 && reply.status < 500)) return list_loaders(reply.ok() ? reply.body : "");
            app_.ui.set_hidden("builds-loading", true);
            fail_new(app_.ui.tr("instances.fetchError"));
        });
    });
}

void Instances::list_loaders(const std::string& answer) {
    husk::Window& ui = app_.ui;
    ui.set_hidden("builds-loading", true);

    std::map<std::string, std::string> builds; // and the text next to it
    const Json json = parse_json(answer);
    const cJSON* item;
    if (loader_ == "forge") {
        const std::string prefix = game_ + "-";
        cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(json.get(), "promos")) {
            const std::string name = item->string;
            if (!cJSON_IsString(item) || name.rfind(prefix, 0) != 0) continue;
            std::string& tag = builds[item->valuestring];
            if (name == prefix + "recommended") tag = "instances.recommended";
        }
    } else if (loader_ == "neoforge") {
        cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(json.get(), "versions"))
            if (cJSON_IsString(item) && neoforge_matches(game_.c_str(), item->valuestring)) builds[item->valuestring];
    } else {
        cJSON_ArrayForEach(item, json.get()) {
            const cJSON* loader = cJSON_GetObjectItemCaseSensitive(item, "loader");
            const std::string version = text_of(loader, "version");
            if (!version.empty()) builds[version] = is_true(loader, "stable") ? "instances.stable" : "";
        }
    }
    if (builds.empty()) {
        const std::string text = filled(ui.tr("instances.noLoaderVersion"), "{loader}", loader_name(loader_));
        return fail_new(filled(text, "{version}", game_));
    }

    std::vector<std::pair<std::string, std::string>> sorted(builds.begin(), builds.end());
    std::sort(sorted.begin(), sorted.end(), [](const auto& a, const auto& b) {
        return loader_version_cmp(a.first.c_str(), b.first.c_str()) > 0;
    });
    ui.add("builds", "build", "build:auto");
    ui.set_tr("build:auto/name", "instances.loaderAuto");
    ui.set_active("build:auto", true);
    for (const auto& [version, tag] : sorted) {
        const std::string key = "build:" + version;
        ui.add("builds", "build", key);
        ui.set_text(key + "/name", version);
        if (!tag.empty()) ui.set_tr(key + "/tag", tag);
    }
    ui.set("builds", "scroll", "start");
    ready_ = true;
    ui.set_disabled("instance-new-create", false);
}

void Instances::create() {
    if (!ready_) return;
    std::string name = shortened(trimmed(app_.ui.value("instance-new-name")));
    if (name.empty()) name = (loader_ == "vanilla" ? "Minecraft" : loader_name(loader_)) + " " + game_;
    char id[64];
    instances_init();
    if (!instance_create(name.c_str(), game_.c_str(), loader_type_from_str(loader_.c_str()), build_.c_str(), id, sizeof(id)))
        return fail_new(app_.ui.tr("instances.errGeneric"));
    app_.ui.set_hidden("instance-new", true);
    open();
}

// --- Changes ---

void Instances::open_edit(const std::string& id) {
    const Instance* one = find(id);
    if (!one) return;
    husk::Window& ui = app_.ui;
    edited_ = id;
    own_ram_ = one->ram > 0;
    const long max = std::max(max_ram_mb() / kRamStep, 2L) * kRamStep;
    ram_ = std::min(own_ram_ ? one->ram : 4096, max);
    ui.set("instance-ram", "max", std::to_string(max));
    ui.set("instance-ram", "value", std::to_string(ram_));
    ui.set("instance-edit-name", "value", one->name);
    ui.set_hidden("instance-edit-error", true);
    show_ram();
    ui.set_hidden("instance-edit", false);
    ui.focus("instance-edit-name");
}

void Instances::show_ram() {
    husk::Window& ui = app_.ui;
    ui.set_disabled("instance-ram", !own_ram_);
    ui.set_active("instance-ram-default", !own_ram_);
    ui.set("instance-ram-default", "justify", own_ram_ ? "start" : "end");
    ui.set_text("instance-ram-value", own_ram_ ? written_memory(ui, ram_) : ui.tr("instances.ramDefault"));
}

void Instances::save() {
    husk::Window& ui = app_.ui;
    const Instance* one = find(edited_);
    if (!one) return ui.set_hidden("instance-edit", true);
    const std::string name = shortened(trimmed(ui.value("instance-edit-name")));
    const long ram = own_ram_ ? ram_ : 0;
    const char* error = nullptr;
    if (name.empty()) error = "instances.errName";
    else if ((name != one->name && !instance_rename(one->id.c_str(), name.c_str())) ||
             (ram != one->ram && !instance_set_ram(one->id.c_str(), ram))) error = "instances.errGeneric";
    ui.set_hidden("instance-edit-error", !error);
    if (error) return ui.set_tr("instance-edit-error", error);
    ui.set_hidden("instance-edit", true);
    open();
}

void Instances::ask_remove(const std::string& id) {
    const Instance* one = find(id);
    if (!one) return;
    app_.confirm("instances.deleteTitle", "instances.deleteConfirm", "instances.delete", [this, id] {
        instance_delete(id.c_str());
        launches_.erase(id);
        open();
    });
    app_.ui.set_text("dialog-text", filled(app_.ui.tr("instances.deleteConfirm"), "{name}", one->name));
}
