// Notifications above all the applications, in the corner of the screen.
#pragma once

#include "../../../husk/include/husk.hpp"

#include <set>
#include <string>
#include <vector>

class App;

// Everything runs on the main thread.
class Notifications {
public:
    explicit Notifications(App& app) : app_(app) {}

    // A click does this action of the tray menu. A new one replaces the one with the same action.
    // Nothing happens if the player looks at the launcher, or does not want them.
    // player: whose head is shown. button: text key, or empty.
    void show(const std::string& action, const std::string& player, const std::string& title, const std::string& text, const std::string& button = "");
    void remove(const std::string& action);
    void clear();
    husk::Window& window() { return window_; }

private:
    struct Notice {
        std::string action;
        unsigned number = 0; // changes each time it waits again
    };
    bool open();
    void follow_look();
    void show_head(const std::string& row, const std::string& player);
    void wait(Notice& notice);

    App& app_;
    husk::Window window_;
    bool opened_ = false, failed_ = false, pointed_ = false;
    std::string language_;
    std::set<std::string> heads_;
    std::vector<Notice> notices_; // the oldest first
    unsigned count_ = 0;
};
