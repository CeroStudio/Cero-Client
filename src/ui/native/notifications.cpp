#include "app.hpp"
#include "net.hpp"
#include "text.hpp"

#include <algorithm>
#include <chrono>
#include <thread>

namespace {

constexpr int kWidth = 340;
constexpr size_t kMost = 3;
constexpr std::chrono::seconds kShown{7};

} // namespace

// Only made for the first notification.
bool Notifications::open() {
    if (opened_ || failed_) return opened_;
    failed_ = true;
    window_.read = app_.ui.read;
    window_.log = app_.ui.log;
    if (!window_.open_popup(app_.ui, kWidth)) return false;
    if (!window_.load_theme("ui/theme.xml") || !window_.load("ui/notifications.xml")) return false;
    window_.on_row("click", "notice", [this](const std::string& action, const std::string& part) {
        remove(action);
        if (part != "close") app_.tray_action(action);
    });
    // They stay while the player reads them.
    window_.on("enter", "", [this](const std::string&) { pointed_ = true; });
    window_.on("leave", "", [this](const std::string&) {
        pointed_ = false;
        for (Notice& notice : notices_) wait(notice);
    });
    failed_ = false;
    return opened_ = true;
}

// The color and the language of the launcher.
void Notifications::follow_look() {
    window_.set_color("accent", accent_color());
    const std::string language = app_.ui.language();
    if (language == language_) return;
    language_ = language;
    window_.add_language(language, "lang/" + language + ".json");
    window_.set_language(language);
}

void Notifications::show(const std::string& action, const std::string& player, const std::string& title, const std::string& text, const std::string& button) {
    if (app_.focused() || !storage::enabled("notifications") || !open()) return;
    follow_look();
    const std::string row = "notice:" + action;
    auto found = std::find_if(notices_.begin(), notices_.end(), [&](const Notice& one) { return one.action == action; });
    if (found == notices_.end()) {
        if (notices_.size() >= kMost) remove(std::string(notices_.front().action));
        if (!window_.add("notices", "notice", row)) return;
        notices_.push_back({action});
        found = notices_.end() - 1;
    }
    window_.set_text(row + "/title", title);
    window_.set_text(row + "/text", text);
    window_.set_hidden(row + "/button", button.empty());
    if (!button.empty()) window_.set_tr(row + "/button-text", button);
    show_head(row, player);
    wait(*found);
    window_.show();
}

void Notifications::show_head(const std::string& row, const std::string& player) {
    window_.set(row + "/head", "src", "head-" + player);
    if (!heads_.insert(player).second) return;
    app_.work([this, player] {
        const net::Reply head = net::request("GET", "https://mc-heads.net/avatar/" + net::escaped(player) + "/64");
        if (head.ok()) window_.set_picture("head-" + player, head.body);
        else app_.ui.post([this, player] { heads_.erase(player); });
    });
}

// Closes it later, except if something happens before.
void Notifications::wait(Notice& notice) {
    notice.number = ++count_;
    app_.work([this, action = notice.action, number = notice.number] {
        std::this_thread::sleep_for(kShown);
        app_.ui.post([this, action, number] {
            const bool same = std::any_of(notices_.begin(), notices_.end(), [&](const Notice& one) { return one.number == number; });
            if (same && !pointed_) remove(action);
        });
    });
}

void Notifications::remove(const std::string& action) {
    auto found = std::find_if(notices_.begin(), notices_.end(), [&](const Notice& one) { return one.action == action; });
    if (found == notices_.end()) return;
    window_.remove("notice:" + action);
    notices_.erase(found);
    if (!notices_.empty()) return;
    window_.hide();
    pointed_ = false; // the mouse does not leave a window that closes
}

void Notifications::clear() {
    while (!notices_.empty()) remove(std::string(notices_.front().action));
}
