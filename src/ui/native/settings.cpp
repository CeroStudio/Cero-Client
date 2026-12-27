#include "app.hpp"
#include "text.hpp"

#include <algorithm>
#include <cstdlib>

extern "C" {
#include "../../../include/config/ram.h"
#include "../../../include/utils/sysmem.h"
}

namespace {

const char* const kSections[] = {"game", "interface", "account", "about"};
const char* const kSwitches[] = {"hideOnLaunch", "reopenOnStop"};
// The first one is the default: keep it like "accent" in assets/ui/theme.xml.
const char* const kAccents[] = {"#8b5cf6", "#3b82f6", "#10b981", "#f59e0b", "#ef4444", "#ec4899"};
constexpr long kRamStep = 512;

std::string accent() {
    const std::string saved = text_of(storage::settings().get(), "accentColor");
    return saved.empty() ? kAccents[0] : saved;
}

} // namespace

void Settings::start() {
    husk::Window& ui = app_.ui;
    ui.set_color("accent", accent());
    ui.on_row("click", "section", [this](const std::string& name, const std::string&) { open(name); });
    ui.on("change", "ram", [this](const std::string& value) {
        storage::set_setting("ram", cJSON_CreateNumber(std::atof(value.c_str())));
        show_ram();
    });
    ui.on_row("click", "switch", [this](const std::string& name, const std::string&) {
        storage::set_setting(name.c_str(), cJSON_CreateBool(!storage::enabled(name)));
        show();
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
    ui.on_click("logout", [this] {
        app_.confirm("settings.logoutModal.confirm", "settings.logoutModal.warning", "settings.account.logout.button", [this] { app_.sign_out(); });
    });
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
}

void Settings::show() {
    husk::Window& ui = app_.ui;
    show_ram();
    for (const std::string name : kSwitches) {
        const bool on = storage::enabled(name);
        ui.set_active("switch:" + name, on);
        ui.set("switch:" + name, "justify", on ? "end" : "start");
    }
    const std::string chosen = accent();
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

void Settings::reset() {
    storage::reset_settings();
    app_.ui.set_color("accent", accent());
    app_.ui.set_language("");
    app_.refresh_text();
    show();
}
