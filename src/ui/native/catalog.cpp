#include "app.hpp"
#include "net.hpp"
#include "text.hpp"

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <thread>

extern "C" {
#include "../../../include/instances/instance.h"
#include "../../../include/launch/game_registry.h"
}

namespace {

constexpr struct {
    const char* id;
    content::Kind kind;
    const char *none, *add;
} kKinds[] = {
    {"mod", content::Kind::mod, "content.noMods", "content.addMods"},
    {"pack", content::Kind::pack, "content.noPacks", "content.addPacks"},
    {"shader", content::Kind::shader, "content.noShaders", "content.addShaders"},
};
constexpr unsigned kIcon = 88; // twice the size on the screen
constexpr size_t kMaxPack = 512 * 1024 * 1024;
constexpr size_t kMaxIcon = 2 * 1024 * 1024;
const char kDetailsPicture[] = "details-picture";
constexpr unsigned kPicture = 900;
constexpr size_t kMaxPicture = 8 * 1024 * 1024;

// While the player is still writing.
constexpr auto kPause = std::chrono::milliseconds(300);

// 12 345 678: 12.3M
std::string shortened_number(const husk::Window& ui, double value) {
    const char* unit = value >= 1e9 ? "B" : value >= 1e6 ? "M" : value >= 1e3 ? "K" : "";
    const long tenths = static_cast<long>(value / (value >= 1e9 ? 1e9 : value >= 1e6 ? 1e6 : value >= 1e3 ? 1e3 : 1) * 10);
    std::string text = std::to_string(tenths / 10);
    if (*unit && tenths < 1000 && tenths % 10) text += ui.tr("instances.decimal") + std::to_string(tenths % 10);
    return text + unit;
}

std::string key_of(const char* list, size_t index) { return std::string(list) + ":" + std::to_string(index); }

// The first ones.
std::string listed(const std::vector<std::string>& names) {
    constexpr size_t kMax = 12;
    std::string text;
    for (size_t i = 0; i < names.size() && i < kMax; ++i) text += (i ? ", " : "") + names[i];
    return text + (names.size() > kMax ? "..." : "");
}

bool picture_site(const std::string& url) {
    return url.rfind("https://cdn.modrinth.com/", 0) == 0 || url.rfind("https://media.forgecdn.net/", 0) == 0;
}

} // namespace

void Catalog::start() {
    husk::Window& ui = app_.ui;
    ui.on_click("content-back", [this] {
        ++view_;
        ++*question_;
        forget_pictures();
        app_.show_page("instances");
    });
    ui.on_click("content-folder", [this] {
        const std::string folder = content::make_folder(kind_, target_);
        app_.work([folder] { desktop::open_file(folder); });
    });
    ui.on_click("content-browse", [this] { browse(!browsing_); });
    ui.on_row("click", "content-kind", [this](const std::string& id, const std::string&) {
        for (const auto& one : kKinds)
            if (id == one.id && one.kind != kind_) choose(one.kind);
    });
    ui.on_row("click", "content-site", [this](const std::string& id, const std::string&) {
        site_ = id == "curseforge" ? content::Site::curseforge : content::Site::modrinth;
        search(false);
    });
    ui.on("change", "content-search", [this](const std::string&) { search(false); });
    ui.on_click("content-more", [this] { search(true); });
    ui.on_click("content-update-all", [this] {
        for (const content::Site site : {content::Site::modrinth, content::Site::curseforge}) {
            std::vector<std::string> projects;
            for (const content::Item& item : files_)
                if (item.site == site && outdated_.count(item.file)) projects.push_back(item.project);
            install(site, projects);
        }
    });
    ui.on_row("click", "project", [this](const std::string& id, const std::string& part) {
        const size_t index = std::strtoul(id.c_str(), nullptr, 10);
        if (index >= found_.size()) return;
        if (part.empty()) {
            details_index_ = index;
            return open_details(found_[index], false);
        }
        if (part != "add") return;
        if (kind_ == content::Kind::modpack) open_pack(index);
        else install(found_[index].site, {found_[index].id});
    });
    ui.on_click("details-close", [this] { close_details(); });
    ui.on_click("details-page", [this] {
        const std::string page = content::page_of(details_.project.site, details_.project.id);
        app_.work([page] { desktop::open_file(page); });
    });
    ui.on_click("details-install", [this] {
        // The list can have changed under the window.
        if (details_index_ >= found_.size() || found_[details_index_].id != details_.project.id) return;
        if (kind_ == content::Kind::modpack) {
            close_details();
            return open_pack(details_index_);
        }
        install(details_.project.site, {details_.project.id});
        if (!busy_.count(details_.project.id)) close_details(); // the reason is on the page
    });
    ui.on_click("content-import", [this] { pick_pack(); });
    ui.on_click("content-key", [this] { open_key(); });
    ui.on_click("key-install", [this] { use_key(); });
    ui.on("submit", "key-value", [this](const std::string&) { use_key(); });
    ui.on_click("key-cancel", [this] { close_key(); });
    ui.on_click("content-share", [this] { open_share(); });
    ui.on_click("share-file", [this] { share_file(); });
    ui.on_click("share-key", [this] { share_key(); });
    ui.on_click("share-copy", [this] {
        app_.ui.copy(modpack::written_key(shared_key_));
        app_.ui.set("share-copy-icon", "name", "check");
    });
    ui.on_click("share-cancel", [this] {
        if (!share_stop_) return close_share();
        *share_stop_ = true; // at the next step
        app_.ui.set_disabled("share-cancel", true);
    });
    ui.on_row("click", "pack-release", [this](const std::string& id, const std::string&) { choose_release(std::strtoul(id.c_str(), nullptr, 10)); });
    ui.on_click("pack-install", [this] { install_pack(); });
    ui.on("submit", "pack-name", [this](const std::string&) { install_pack(); });
    ui.on_click("pack-cancel", [this] {
        if (!pack_stop_) return close_pack();
        *pack_stop_ = true; // at the next step
        app_.ui.set_disabled("pack-cancel", true);
    });
    app_.work([] { modpack::clean(); });
    ui.on_row("click", "file", [this](const std::string& id, const std::string& part) {
        const size_t index = std::strtoul(id.c_str(), nullptr, 10);
        if (index >= files_.size()) return;
        content::Item& item = files_[index];
        if (part.empty() && !item.project.empty()) {
            content::Project project;
            project.site = item.site;
            project.id = item.project;
            project.title = item.title;
            project.icon = item.icon;
            return open_details(project, true);
        }
        if (part == "update") install(item.site, {item.project});
        if (part == "remove") ask_remove(index);
        if (part == "enabled" && changing_allowed()) {
            if (content::enable(kind_, target_, item.file, !item.enabled)) item.enabled = !item.enabled;
            else say(app_.ui.tr("content.error.write"), true);
            show_file(index);
        }
    });
}

void Catalog::open_modpacks() {
    husk::Window& ui = app_.ui;
    id_.clear();
    target_ = {};
    name_.clear();
    build_.clear();
    kind_ = content::Kind::modpack;
    site_ = content::Site::modrinth;
    ++view_;
    files_.clear();
    outdated_.clear();
    ui.set_tr("content-name", "content.modpacks");
    ui.set_text("content-game", "");
    ui.set_hidden("content-game", true);
    for (const auto& one : kKinds) ui.set_hidden(std::string("content-kind:") + one.id, true);
    ui.set("content-search", "value", "");
    say("", false);
    app_.show_page("content");
    browse(true);
    find_sites();
}

void Catalog::find_sites() {
    app_.work([this] {
        if (!content::available(content::Site::curseforge)) return;
        app_.ui.post([this] {
            curseforge_ = true;
            show_state();
        });
    });
}

void Catalog::open(const Instances::Instance& instance) {
    char folder[4096];
    instance_get_dir(instance.id.c_str(), folder, sizeof(folder));
    id_ = instance.id;
    target_ = {folder, instance.game, instance.loader};
    name_ = instance.name;
    build_ = instance.build;
    husk::Window& ui = app_.ui;
    ui.set_text("content-name", instance.name);
    ui.set_hidden("content-game", false);
    ui.set_text("content-game", "Minecraft " + instance.game + " · " + Instances::loader_name(instance.loader));
    for (const auto& one : kKinds) ui.set_hidden(std::string("content-kind:") + one.id, !content::possible(one.kind, instance.loader));
    site_ = content::Site::modrinth;
    app_.show_page("content");
    choose(content::possible(content::Kind::mod, instance.loader) ? content::Kind::mod : content::Kind::pack);
    find_sites();
}

void Catalog::choose(content::Kind kind) {
    kind_ = kind;
    ++view_;
    files_.clear();
    outdated_.clear();
    loaded_ = false;
    app_.ui.set("content-search", "value", "");
    for (const auto& one : kKinds) app_.ui.set_active(std::string("content-kind:") + one.id, one.kind == kind);
    say("", false);
    forget_pictures();
    browse(false);
    load(true);
}

void Catalog::browse(bool browsing) {
    browsing_ = browsing;
    app_.ui.set_hidden("content-files", browsing);
    app_.ui.set_hidden("content-found", !browsing);
    if (browsing) search(false);
    else show_files();
}

void Catalog::refresh_text() {
    if (!view_) return;
    close_details();
    show_files();
    show_found();
}

void Catalog::say(const std::string& text, bool error) {
    app_.ui.set_text("content-message", text);
    app_.ui.set("content-message", "color", error ? "danger" : "online");
    app_.ui.set_hidden("content-message", text.empty());
}

// The game keeps its files open.
bool Catalog::changing_allowed() {
    const bool running = game_registry_is_running(id_.c_str());
    say(running ? app_.ui.tr("content.running") : "", true);
    return !running;
}

// What does not depend on a row.
void Catalog::show_state() {
    show_details_state();
    husk::Window& ui = app_.ui;
    for (const auto& one : kKinds) {
        if (one.kind != kind_) continue;
        ui.set("content-browse-icon", "name", browsing_ ? "back" : "plus");
        ui.set_tr("content-browse-text", browsing_ ? "content.back" : one.add);
        ui.set_tr("content-empty", !browsing_ ? one.none : failed_ ? "content.error.search" : "content.noResult");
    }
    const bool modpacks = kind_ == content::Kind::modpack;
    if (modpacks) ui.set_tr("content-empty", failed_ ? "content.error.search" : "content.noModpack");
    ui.set_hidden("content-folder", modpacks);
    ui.set_hidden("content-browse", modpacks);
    ui.set_hidden("content-share", modpacks);
    ui.set_hidden("content-import", !modpacks);
    ui.set_hidden("content-key", !modpacks);
    ui.set_hidden("content-search", !browsing_);
    ui.set_hidden("content-sites", !browsing_ || !curseforge_);
    ui.set_active("content-site:modrinth", site_ == content::Site::modrinth);
    ui.set_active("content-site:curseforge", site_ == content::Site::curseforge);
    ui.set_hidden("content-more", !more_ || searching_);
    ui.set_hidden("content-loading", browsing_ ? !searching_ || !found_.empty() : loaded_);
    ui.set_hidden("content-empty", browsing_ ? searching_ || !found_.empty() : !loaded_ || !files_.empty());
    ui.set_hidden("content-update-all", browsing_ || outdated_.empty());
    ui.set_disabled("content-update-all", !busy_.empty());
    ui.set_text("content-update-text", filled(ui.tr("content.updateAll"), "{count}", std::to_string(outdated_.size())));
}

// --- Files of the instance ---

void Catalog::load(bool identify) {
    const auto read = [this, view = view_, kind = kind_, target = target_](bool ask) {
        auto files = content::installed(kind, target, ask);
        app_.ui.post([this, view, files = std::move(files), ask]() mutable {
            if (view != view_) return;
            files_ = std::move(files);
            loaded_ = true;
            show_files();
            for (size_t i = 0; i < found_.size(); ++i) show_project(i);
            if (ask) find_updates();
        });
    };
    app_.work([read, identify] {
        read(false); // at once, then with the answer of the site
        if (identify) read(true);
    });
}

void Catalog::show_files() {
    app_.ui.clear("files");
    for (size_t i = 0; i < files_.size(); ++i) {
        app_.ui.add("files", "file", key_of("file", i));
        show_picture(key_of("file", i), files_[i].icon);
        show_file(i);
    }
    show_state();
}

void Catalog::show_file(size_t index) {
    husk::Window& ui = app_.ui;
    const content::Item& item = files_[index];
    const std::string key = key_of("file", index);
    const bool busy = !item.project.empty() && busy_.count(item.project);
    ui.set_text(key + "/title", item.title);
    ui.set_text(key + "/version", item.version.empty() || item.version == item.file ? item.file : item.version + " · " + item.file);
    ui.set(key + "/title", "opacity", item.enabled ? "1" : "0.45");
    ui.set_active(key + "/enabled", item.enabled);
    ui.set(key + "/enabled", "justify", item.enabled ? "end" : "start");
    ui.set_hidden(key + "/busy", !busy);
    ui.set_hidden(key + "/update", busy || !outdated_.count(item.file));
    ui.set_disabled(key + "/remove", busy);
    ui.set_disabled(key + "/enabled", busy);
}

void Catalog::find_updates() {
    app_.work([this, view = view_, kind = kind_, target = target_] {
        const auto files = content::outdated(kind, target);
        app_.ui.post([this, view, files] {
            if (view != view_) return;
            outdated_ = {files.begin(), files.end()};
            for (size_t i = 0; i < files_.size(); ++i) show_file(i);
            show_state();
        });
    });
}

void Catalog::ask_remove(size_t index) {
    const content::Item item = files_[index];
    std::string users;
    for (const content::Item& other : files_)
        if (!item.project.empty() && other.site == item.site && std::count(other.needs.begin(), other.needs.end(), item.project))
            users += (users.empty() ? "" : ", ") + other.title;
    app_.confirm("content.removeTitle", "content.removeText", "content.remove", [this, item, kind = kind_, target = target_] {
        if (!changing_allowed()) return;
        if (!content::remove(kind, target, item.file)) say(app_.ui.tr("content.error.write"), true);
        outdated_.erase(item.file);
        load(false);
    });
    const std::string text = filled(app_.ui.tr(users.empty() ? "content.removeText" : "content.removeNeeded"), "{name}", item.title);
    app_.ui.set_text("dialog-text", filled(text, "{mods}", users));
}

// --- Search ---

void Catalog::search(bool more) {
    if (!browsing_ || (more && searching_)) return;
    if (!more) {
        found_.clear();
        app_.ui.clear("found");
        app_.ui.set("content-found", "scroll", "start");
        forget_pictures();
    }
    searching_ = true;
    failed_ = false;
    show_state();
    const unsigned number = ++*question_;
    app_.work([this, number, question = question_, site = site_, kind = kind_, target = target_, offset = static_cast<int>(found_.size()),
               text = trimmed(app_.ui.value("content-search"))] {
        if (!text.empty()) std::this_thread::sleep_for(kPause);
        if (*question != number) return;
        auto found = content::search(site, kind, target, text, offset);
        app_.ui.post([this, number, found = std::move(found)]() mutable {
            if (*question_ != number) return;
            searching_ = false;
            failed_ = !found.ok;
            if (found.ok) more_ = found.more;
            const size_t before = found_.size();
            for (auto& project : found.projects) found_.push_back(std::move(project));
            if (failed_ && before) say(app_.ui.tr("content.error.search"), true);
            for (size_t i = before; i < found_.size(); ++i) {
                app_.ui.add("found", "project", key_of("project", i));
                show_picture(key_of("project", i), found_[i].icon);
                show_project(i);
            }
            show_state();
        });
    });
}

void Catalog::show_found() {
    for (size_t i = 0; i < found_.size(); ++i) show_project(i);
    show_state();
}

void Catalog::show_project(size_t index) {
    husk::Window& ui = app_.ui;
    const content::Project& project = found_[index];
    const std::string key = key_of("project", index);
    const bool busy = busy_.count(project.id) > 0;
    const bool added = std::any_of(files_.begin(), files_.end(), [&](const content::Item& item) { return item.site == project.site && item.project == project.id; });
    ui.set_text(key + "/title", project.title);
    ui.set_text(key + "/summary", project.summary);
    ui.set_text(key + "/details", project.author + (project.author.empty() ? "" : " · ") + filled(ui.tr("content.downloads"), "{count}", shortened_number(ui, project.downloads)));
    ui.set_hidden(key + "/busy", !busy);
    ui.set_hidden(key + "/added", busy || !added);
    ui.set_hidden(key + "/add", busy || added);
}

// --- One project ---

void Catalog::open_details(content::Project project, bool installed) {
    husk::Window& ui = app_.ui;
    const unsigned question = ++details_question_;
    details_ = {};
    details_.project = std::move(project);
    details_installed_ = installed;
    details_open_ = true;
    ui.set("details-scroll", "scroll", "start");
    ui.set("details-icon", "src", "content-" + details_.project.icon);
    ui.set_picture(kDetailsPicture, "");
    ui.set_hidden("details-picture", true);
    ui.set_hidden("details-loading", false);
    ui.set_hidden("details-error", true);
    show_details();
    ui.set_hidden("details", false);
    app_.work([this, question, site = details_.project.site, id = details_.project.id] {
        content::Details found = content::details(site, id);
        app_.ui.post([this, question, found] {
            if (question != details_question_) return;
            app_.ui.set_hidden("details-loading", true);
            app_.ui.set_hidden("details-error", found.ok);
            if (!found.ok) return;
            const std::string icon = details_.project.icon, author = details_.project.author;
            details_ = found;
            details_.project.icon = icon; // the picture that is already here
            if (!author.empty()) details_.project.author = author;
            show_details();
        });
        if (!found.ok || !picture_site(found.picture)) return;
        const net::Reply reply = net::download(found.picture, "", kMaxPicture);
        app_.ui.post([this, question, reply] {
            if (question == details_question_ && reply.ok() && app_.ui.set_picture(kDetailsPicture, reply.body, kPicture)) app_.ui.set_hidden("details-picture", false);
        });
    });
}

void Catalog::show_details() {
    husk::Window& ui = app_.ui;
    const content::Project& project = details_.project;
    ui.set_text("details-title", project.title);
    const std::string downloads = project.downloads > 0 ? filled(ui.tr("content.downloads"), "{count}", shortened_number(ui, project.downloads)) : "";
    ui.set_text("details-author", project.author + (project.author.empty() || downloads.empty() ? "" : " · ") + downloads);
    ui.set_text("details-summary", project.summary);
    std::string more;
    int year, month, day;
    if (std::sscanf(details_.date.c_str(), "%4d-%2d-%2d", &year, &month, &day) == 3) {
        std::tm time = {};
        time.tm_year = year - 1900;
        time.tm_mon = month - 1;
        time.tm_mday = day;
        more = filled(ui.tr("content.updatedOn"), "{date}", written_date(ui, time));
    }
    if (!details_.license.empty()) more += (more.empty() ? "" : " · ") + filled(ui.tr("content.license"), "{name}", details_.license);
    ui.set_text("details-more", more);
    ui.set_hidden("details-more", more.empty());
    show_details_state();
}

void Catalog::show_details_state() {
    if (!details_open_) return;
    husk::Window& ui = app_.ui;
    const content::Project& project = details_.project;
    const bool busy = busy_.count(project.id) > 0;
    const bool added = details_installed_ || std::any_of(files_.begin(), files_.end(), [&](const content::Item& item) { return item.site == project.site && item.project == project.id; });
    ui.set_hidden("details-busy", !busy);
    ui.set_hidden("details-added", busy || !added);
    ui.set_hidden("details-install", busy || added);
}

void Catalog::close_details() {
    if (!details_open_) return;
    ++details_question_;
    details_open_ = false;
    app_.ui.set_hidden("details", true);
    app_.ui.set_picture(kDetailsPicture, "");
}

// --- Changes ---

void Catalog::install(content::Site site, const std::vector<std::string>& projects) {
    std::vector<std::string> wanted;
    for (const std::string& project : projects)
        if (!project.empty() && !busy_.count(project)) wanted.push_back(project);
    if (wanted.empty() || !changing_allowed()) return;
    busy_.insert(wanted.begin(), wanted.end());
    const auto show = [this] {
        for (size_t i = 0; i < files_.size(); ++i) show_file(i);
        show_found();
    };
    show();
    app_.work([this, show, site, wanted, view = view_, kind = kind_, target = target_] {
        // One after the other: two mods often need the same one.
        static std::mutex one_at_a_time;
        std::lock_guard<std::mutex> lock(one_at_a_time);
        content::Result last, failure;
        for (const std::string& project : wanted) {
            last = content::install(site, kind, target, project);
            if (!last.error.empty()) failure = last;
        }
        // The list comes with the end of the work: the button must not come back in between.
        auto files = content::installed(kind, target, false);
        app_.ui.post([this, show, wanted, view, last, failure, files = std::move(files)]() mutable {
            for (const std::string& project : wanted) busy_.erase(project);
            if (view != view_) return show();
            files_ = std::move(files);
            show_files();
            show_found();
            if (!failure.error.empty()) say(filled(app_.ui.tr(failure.error), "{name}", failure.name), true);
            else if (last.count > 1 && wanted.size() == 1) say(filled(app_.ui.tr("content.withNeeds"), "{count}", std::to_string(last.count - 1)), false);
            find_updates();
        });
    });
}

// --- Modpacks ---

void Catalog::show_pack_error(const std::string& key) {
    app_.ui.set_hidden("pack-error", key.empty());
    if (key.empty()) app_.ui.set_text("pack-error", "");
    else app_.ui.set_tr("pack-error", key);
}

void Catalog::open_pack(size_t index) {
    if (pack_stop_) return;
    husk::Window& ui = app_.ui;
    const content::Project project = found_[index];
    const unsigned question = ++pack_question_;
    pack_ = project.title;
    releases_.clear();
    ui.clear("pack-releases");
    ui.set("pack-releases", "scroll", "start");
    ui.set_text("pack-title", project.title);
    ui.set("pack-name", "value", shortened(project.title));
    ui.set_hidden("pack-choice", false);
    ui.set_hidden("pack-work", true);
    ui.set_hidden("pack-install", false);
    ui.set_disabled("pack-install", true);
    ui.set_disabled("pack-cancel", false);
    ui.set_hidden("pack-loading", false);
    show_pack_error("");
    ui.set_hidden("pack", false);
    app_.work([this, question, project] {
        std::vector<content::PackRelease> releases;
        const bool answered = content::pack_releases(project.site, project.id, releases);
        app_.ui.post([this, question, answered, releases = std::move(releases)]() mutable {
            if (question != pack_question_) return;
            husk::Window& ui = app_.ui;
            ui.set_hidden("pack-loading", true);
            if (releases.empty()) return show_pack_error(answered ? "content.noResult" : "content.error.search");
            releases_ = std::move(releases);
            size_t best = releases_.size();
            for (size_t i = 0; i < releases_.size(); ++i) {
                ui.add("pack-releases", "pack-release", key_of("pack-release", i));
                ui.set_text(key_of("pack-release", i) + "/name", releases_[i].version);
                ui.set_text(key_of("pack-release", i) + "/game", releases_[i].game);
                if (releases_[i].stable && best == releases_.size()) best = i;
            }
            choose_release(best == releases_.size() ? 0 : best);
        });
    });
}

void Catalog::choose_release(size_t index) {
    if (index >= releases_.size()) return;
    app_.ui.set_active(key_of("pack-release", release_), false);
    app_.ui.set_active(key_of("pack-release", index), true);
    release_ = index;
    app_.ui.set_disabled("pack-install", false);
    show_pack_error("");
}

void Catalog::close_pack() {
    if (pack_stop_) return;
    ++pack_question_;
    app_.ui.set_hidden("pack", true);
}

void Catalog::install_pack() {
    if (pack_stop_ || release_ >= releases_.size()) return;
    const std::string name = trimmed(app_.ui.value("pack-name"));
    content::PackRelease release = releases_[release_];
    release.title = pack_;
    work_on_pack(pack_, [release, name](const modpack::Progress& progress) { return modpack::install(release, name, progress); });
}

void Catalog::import(std::string content) {
    if (pack_stop_) return;
    ++pack_question_;
    const auto shared = std::make_shared<std::string>(std::move(content));
    work_on_pack(app_.ui.tr("content.import"), [shared](const modpack::Progress& progress) { return modpack::import(*shared, progress); });
}

void Catalog::work_on_pack(const std::string& title, std::function<modpack::Result(const modpack::Progress&)> job) {
    husk::Window& ui = app_.ui;
    const auto stop = pack_stop_ = std::make_shared<std::atomic<bool>>(false);
    ui.set_text("pack-title", title);
    ui.set_tr("pack-step", "content.step.pack");
    ui.set_progress("pack-bar", 0);
    ui.set_hidden("pack-choice", true);
    ui.set_hidden("pack-work", false);
    ui.set_hidden("pack-install", true);
    ui.set_disabled("pack-cancel", false);
    show_pack_error("");
    ui.set_hidden("pack", false);
    app_.work([this, stop, job = std::move(job)] {
        const modpack::Result result = job([this, stop](const char* step, int percent) {
            app_.ui.post([this, step = std::string(step), percent] {
                app_.ui.set_tr("pack-step", step);
                app_.ui.set_progress("pack-bar", percent / 100.0);
            });
            return !*stop;
        });
        app_.ui.post([this, result] {
            pack_stop_.reset();
            app_.ui.set_disabled("pack-cancel", false);
            if (result.error == "content.stopped") return close_pack();
            if (!result.error.empty()) {
                app_.ui.set_hidden("pack-work", true);
                return show_pack_error(result.error);
            }
            close_pack();
            app_.show_page("instances");
            if (result.missing.empty() && result.unknown.empty()) return;
            const std::string unknown = filled(app_.ui.tr("content.unknownText"), "{mods}", listed(result.unknown));
            if (result.missing.empty()) {
                app_.confirm("content.missingTitle", "content.unknownText", "content.import", [this] {
                    open_modpacks(); // where its errors are shown
                    pick_pack();
                });
                return app_.ui.set_text("dialog-text", unknown);
            }
            app_.confirm("content.missingTitle", "content.missingText", "content.folder", [this, id = result.instance] {
                char folder[4096];
                instance_get_dir(id.c_str(), folder, sizeof(folder));
                const std::string mods = content::make_folder(content::Kind::mod, {folder, "", ""});
                app_.work([mods] { desktop::open_file(mods); });
            });
            app_.ui.set_text("dialog-text", filled(app_.ui.tr("content.missingText"), "{mods}", listed(result.missing)) + (result.unknown.empty() ? "" : "\n\n" + unknown));
        });
    });
}

void Catalog::pick_pack() {
    desktop::pick_file(app_.ui.tr("content.import"), {{"mrpack", "zip"}, "\"mrpack\", \"zip\""}, kMaxPack, [this](desktop::PickedFile file) {
        app_.ui.post([this, file = std::move(file)]() mutable {
            if (file.no_picker) say(app_.ui.tr("files.noPicker"), true);
            else if (file.too_big) say(app_.ui.tr("content.error.pack"), true);
            else import(std::move(file.content));
        });
    });
}

// --- For a friend ---

void Catalog::open_key() {
    app_.ui.set("key-value", "value", "");
    app_.ui.set_hidden("key-error", true);
    app_.ui.set_hidden("key", false);
    app_.ui.focus("key-value");
}

void Catalog::close_key() { app_.ui.set_hidden("key", true); }

void Catalog::use_key() {
    if (pack_stop_) return;
    const std::string key = modpack::read_key(app_.ui.value("key-value"));
    app_.ui.set_hidden("key-error", !key.empty());
    if (key.empty()) return;
    close_key();
    ++pack_question_;
    work_on_pack(app_.ui.tr("content.useKey"), [key](const modpack::Progress& progress) { return modpack::receive(key, progress); });
}

// "choice", "work" or "done".
void Catalog::show_share(const char* part, const std::string& error) {
    husk::Window& ui = app_.ui;
    for (const char* one : {"choice", "work", "done"}) ui.set_hidden(std::string("share-") + one, std::string(one) != part);
    ui.set_disabled("share-cancel", false);
    ui.set_hidden("share-error", error.empty());
    if (!error.empty()) ui.set_tr("share-error", error);
}

void Catalog::open_share() {
    if (share_stop_ || id_.empty()) return;
    app_.ui.set_text("share-title", filled(app_.ui.tr("content.shareTitle"), "{name}", name_));
    show_share("choice", "");
    app_.ui.set_hidden("share", false);
}

void Catalog::close_share() {
    if (!share_stop_) app_.ui.set_hidden("share", true);
}

modpack::Progress Catalog::share_progress() {
    const auto stop = share_stop_ = std::make_shared<std::atomic<bool>>(false);
    app_.ui.set_tr("share-step", "content.step.look");
    app_.ui.set_progress("share-bar", 0);
    show_share("work", "");
    return [this, stop](const char* step, int percent) {
        app_.ui.post([this, step = std::string(step), percent] {
            app_.ui.set_tr("share-step", step);
            app_.ui.set_progress("share-bar", percent / 100.0);
        });
        return !*stop;
    };
}

void Catalog::share_file() {
    if (share_stop_) return;
    app_.work([this, source = modpack::Source{name_, build_, target_}, progress = share_progress()] {
        const modpack::Exported result = modpack::save(source, progress);
        app_.ui.post([this, result] {
            share_stop_.reset();
            if (result.error == "content.stopped") return close_share();
            if (!result.error.empty()) return show_share("choice", result.error);
            close_share();
            const size_t cut = result.path.find_last_of("/\\");
            say(filled(app_.ui.tr("content.exported"), "{name}", result.path.substr(cut + 1)), false);
            app_.work([folder = result.path.substr(0, cut)] { desktop::open_file(folder); });
        });
    });
}

void Catalog::share_key() {
    if (share_stop_) return;
    app_.work([this, source = modpack::Source{name_, build_, target_}, progress = share_progress()] {
        const modpack::Shared result = modpack::share(source, progress);
        app_.ui.post([this, result] {
            share_stop_.reset();
            if (result.error == "content.stopped") return close_share();
            if (!result.error.empty()) return show_share("choice", result.error);
            husk::Window& ui = app_.ui;
            shared_key_ = result.key;
            ui.set_text("share-code", modpack::written_key(result.key));
            ui.set("share-copy-icon", "name", "copy");
            ui.set_text("share-days", filled(ui.tr("content.keyDays"), "{count}", std::to_string(result.days)));
            ui.set_hidden("share-unknown", result.unknown.empty());
            ui.set_text("share-unknown", filled(ui.tr("content.keyUnknown"), "{mods}", listed(result.unknown)));
            show_share("done", "");
        });
    });
}

// --- Pictures ---

void Catalog::show_picture(const std::string& key, const std::string& url) {
    if (!picture_site(url)) return;
    app_.ui.set(key + "/icon", "src", "content-" + url);
    if (!pictures_.insert(url).second) return;
    wanted_pictures_.push_back(url);
    if (loading_pictures_ >= 4) return;
    ++loading_pictures_;
    next_picture();
}

// A few at a time.
void Catalog::next_picture() {
    if (wanted_pictures_.empty()) {
        --loading_pictures_;
        return;
    }
    const std::string url = wanted_pictures_.front();
    wanted_pictures_.erase(wanted_pictures_.begin());
    app_.work([this, url] {
        const net::Reply reply = net::download(url, "", kMaxIcon);
        app_.ui.post([this, url, reply] {
            if (reply.ok() && pictures_.count(url)) app_.ui.set_picture("content-" + url, reply.body, kIcon);
            next_picture();
        });
    });
}

void Catalog::forget_pictures() {
    std::set<std::string> kept;
    for (const content::Item& item : files_) kept.insert(item.icon);
    for (auto one = pictures_.begin(); one != pictures_.end();) {
        if (kept.count(*one)) {
            ++one;
            continue;
        }
        app_.ui.set_picture("content-" + *one, "");
        one = pictures_.erase(one);
    }
    wanted_pictures_.erase(std::remove_if(wanted_pictures_.begin(), wanted_pictures_.end(), [&](const std::string& url) { return !pictures_.count(url); }), wanted_pictures_.end());
}
