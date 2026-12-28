#include "app.hpp"
#include "disk.hpp"
#include "text.hpp"

#include <algorithm>
#include <cstdlib>
#include <filesystem>
#include <utility>

extern "C" {
#include "../../../include/config/ram.h"
#include "../../../include/config/settings.h"
#include "../../../include/discord/discord_rpc.h"
#include "../../../include/utils/sysmem.h"
}

namespace {

const char* const kSections[] = {"game", "storage", "network", "discord", "interface", "account", "about"};
const char* const kSwitches[] = {"gameFullscreen", "hideOnLaunch", "reopenOnStop", "quitOnClose", "notifications",
                                 "discord", "discordDetails", "discordTime", "discordPlayer"};
// The first one is the default: keep it like "accent" in assets/ui/theme.xml.
const char* const kAccents[] = {"#8b5cf6", "#3b82f6", "#10b981", "#f59e0b", "#ef4444", "#ec4899"};
constexpr long kRamStep = 512;
constexpr long kMostDownloads = 32;
// Fields that hold a number.
constexpr std::pair<const char*, const char*> kNumbers[] = {{"game-width", "gameWidth"}, {"game-height", "gameHeight"}};

const char* disk_name(const std::string& part) {
    if (part == "instances") return "nav.instances";
    if (part == "screenshots") return "tray.screenshots";
    if (part == "packs") return "tray.packs";
    return nullptr;
}

} // namespace

std::string accent_color() {
    const std::string saved = text_of(storage::settings().get(), "accentColor");
    return saved.empty() ? kAccents[0] : saved;
}

void Settings::start() {
    husk::Window& ui = app_.ui;
    ui.set_color("accent", accent_color());
    ui.on_row("click", "section", [this](const std::string& name, const std::string&) { open(name); });
    ui.on("change", "ram", [this](const std::string& value) {
        storage::set_setting("ram", cJSON_CreateNumber(std::atof(value.c_str())));
        show_ram();
    });
    ui.on_row("click", "switch", [this](const std::string& name, const std::string&) {
        storage::set_setting(name.c_str(), cJSON_CreateBool(!storage::enabled(name)));
        show();
        if (name.rfind("discord", 0) == 0) refresh_discord();
    });
    for (const auto& [field, key] : kNumbers) ui.on("change", field, [this, name = key](const std::string& value) { save_number(name, value); });
    ui.on("change", "java-options", [](const std::string& value) { storage::set_setting("javaOptions", cJSON_CreateString(value.c_str())); });
    ui.on("change", "download-limit", [this](const std::string& value) {
        save_number("downloadLimit", value);
        show_network();
    });
    ui.on("change", "download-count", [this](const std::string& value) {
        save_number("downloadCount", value);
        show_network();
    });
    for (const disk::Part& part : disk::parts()) {
        const std::string row = std::string("disk:") + part.id;
        ui.add(part.replaceable ? "disk-launcher" : "disk-player", "disk-row", row);
        ui.set_hidden(row + "/clear", !part.replaceable);
    }
    ui.on_row("click", "disk", [this](const std::string& id, const std::string& button) {
        if (button == "clear") return ask_clear(id);
        if (button != "open") return;
        for (const disk::Part& part : disk::parts()) {
            if (id != part.id) continue;
            const std::string folder = storage::path(part.folders[0]);
            std::error_code ignored;
            std::filesystem::create_directories(folder, ignored);
            desktop::open_file(folder);
        }
    });
    ui.on_row("click", "accent", [this](const std::string& color, const std::string&) {
        storage::set_setting("accentColor", cJSON_CreateString(color.c_str()));
        app_.ui.set_color("accent", color);
        show();
    });
    ui.on_click("choose-language", [this] {
        app_.ui.set_hidden("language-veil", false);
        app_.ui.set("languages", "scroll", "language:" + app_.ui.language());
    });
    ui.on_click("language-veil", [this] { app_.ui.set_hidden("language-veil", true); });
    ui.on_row("click", "language", [this](const std::string& code, const std::string&) {
        storage::set_setting("lang", cJSON_CreateString(code.c_str()));
        app_.ui.set_hidden("language-veil", true);
        app_.ui.set_language(code);
        app_.refresh_text();
        show();
    });
    ui.on_click("logout", [this] { app_.ask_sign_out(); });
    ui.on_click("settings-reset", [this] {
        app_.confirm("settings.data.reset.title", "settings.data.reset.confirm", "settings.data.reset.button", [this] { reset(); });
    });
    for (const auto& [code, name] : ui.languages()) {
        ui.add("languages", "language-row", "language:" + code);
        ui.set_text("language:" + code + "/name", name);
    }
    for (const std::string color : kAccents) {
        ui.add("accents", "accent-color", "accent:" + color);
        ui.set("accent:" + color + "/dot", "background", color);
    }
    // The same limits as the launch of the game.
    ui.set("ram", "max", std::to_string(std::max(max_ram_mb() / kRamStep, 2L) * kRamStep));
    open(kSections[0]);
}

void Settings::open(const std::string& section) {
    for (const std::string name : kSections) {
        app_.ui.set_hidden("settings:" + name, name != section);
        app_.ui.set_active("section:" + name, name == section);
    }
    app_.ui.set("settings-scroll", "scroll", "start");
    if (section == "storage") show_disk();
}

void Settings::show() {
    husk::Window& ui = app_.ui;
    show_ram();
    show_network();
    for (const auto& [field, key] : kNumbers) {
        const long number = setting_number(key, 0);
        ui.set(field, "value", number ? std::to_string(number) : "");
    }
    ui.set("java-options", "value", text_of(storage::settings().get(), "javaOptions"));
    ui.set_hidden("discord-options", !storage::enabled("discord"));
    for (const disk::Part& part : disk::parts()) {
        const char* name = disk_name(part.id);
        ui.set_tr(std::string("disk:") + part.id + "/name", name ? name : std::string("settings.storage.") + part.id);
    }
    for (const std::string name : kSwitches) {
        const bool on = storage::enabled(name);
        ui.set_active("switch:" + name, on);
        ui.set("switch:" + name, "justify", on ? "end" : "start");
    }
    const std::string chosen = accent_color();
    for (const std::string color : kAccents) ui.set_active("accent:" + color, color == chosen);
    for (const auto& [code, name] : ui.languages()) {
        ui.set_active("language:" + code, code == ui.language());
        if (code == ui.language()) ui.set_text("language", name);
    }
    ui.set_text("account-name", app_.account().name);
    ui.set_text("account-uuid", app_.account().uuid);
}

void Settings::show_ram() {
    husk::Window& ui = app_.ui;
    const long ram = get_configured_ram_mb();
    ui.set("ram", "value", std::to_string(ram));
    ui.set_text("ram-value", written_memory(ui, ram));
    const long total = sysmem_total_mb();
    ui.set_hidden("ram-total", total <= 0);
    ui.set_text("ram-total", filled(ui.tr("settings.ram.detected"), "{size}", written_memory(ui, total)));
}

void Settings::save_number(const char* key, const std::string& value) {
    const bool number = !value.empty() && value.size() <= 5 && value.find_first_not_of("0123456789") == std::string::npos;
    storage::set_setting(key, cJSON_CreateNumber(number ? std::atoi(value.c_str()) : 0));
}

void Settings::show_network() {
    husk::Window& ui = app_.ui;
    const long limit = setting_number("downloadLimit", 0), count = setting_number("downloadCount", kMostDownloads);
    ui.set("download-limit", "value", std::to_string(limit));
    ui.set_text("download-limit-value", limit ? filled(ui.tr("settings.network.rate"), "{size}", std::to_string(limit)) : ui.tr("settings.network.none"));
    ui.set("download-count", "value", std::to_string(count));
    ui.set_text("download-count-value", std::to_string(count));
}

void Settings::show_disk() {
    const unsigned measure = ++measure_;
    app_.work([this, measure] {
        const double free = disk::free_mb();
        app_.ui.post([this, free] {
            husk::Window& ui = app_.ui;
            ui.set_text("disk-free", free < 0 ? "" : filled(ui.tr("settings.storage.free"), "{size}", written_memory(ui, static_cast<long>(free))));
        });
        for (const disk::Part& part : disk::parts()) {
            const double size = disk::size_mb(part);
            app_.ui.post([this, measure, size, row = std::string("disk:") + part.id] {
                if (measure != measure_) return;
                app_.ui.set_text(row + "/size", written_memory(app_.ui, static_cast<long>(size + 0.999)));
                app_.ui.set_disabled(row + "/clear", size <= 0);
            });
        }
    });
}

void Settings::ask_clear(const std::string& part) {
    app_.confirm("settings.storage.title", part == "temporary" ? "settings.storage.confirmTemporary" : "settings.storage.confirm",
                 "settings.storage.clear", [this, part] { clear(part); });
}

void Settings::clear(const std::string& id) {
    app_.ui.set_disabled("disk:" + id + "/clear", true);
    app_.work([this, id] {
        bool done = false;
        for (const disk::Part& part : disk::parts())
            if (id == part.id) done = disk::clear(part);
        app_.ui.post([this, id, done] {
            if (done) return show_disk();
            app_.ui.set_tr("disk:" + id + "/size", "settings.storage.running");
            app_.ui.set_disabled("disk:" + id + "/clear", false);
        });
    });
}

void Settings::refresh_discord() {
    app_.work([] { discord_rpc_refresh(); });
}

void Settings::reset() {
    storage::reset_settings();
    refresh_discord();
    app_.ui.set_color("accent", accent_color());
    app_.ui.set_language("");
    app_.refresh_text();
    show();
}
