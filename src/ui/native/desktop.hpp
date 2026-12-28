// What depends on the system: icon near the clock and choice of a file.
#pragma once

#include <functional>
#include <string>
#include <vector>

namespace desktop {

// A line of the menu of the icon. Without label: a separator. A line with a bigger depth is in the submenu of the one before.
struct Line {
    std::string id, label;
    int depth = 0;

    bool operator==(const Line& other) const { return id == other.id && label == other.label && depth == other.depth; }
};
// Returns false where the icon is not available. The functions are called from another thread.
bool start_tray(void (*on_show)(), void (*on_action)(const char* id));
void set_tray(const std::vector<Line>& lines);
// Some desktops have no place for it.
bool tray_shown();

// Waits until the player closes it, when a program of the system can show it.
void show_error(const std::string& text);

struct PickedFile {
    std::string name, content;
    bool too_big = false;
    bool no_picker = false; // Linux and FreeBSD without xdg-desktop-portal, kdialog and zenity
};
struct Kinds {
    std::vector<std::string> extensions;
    std::string mac; // the same kinds for macOS: "public.png", "public.image"
};
// Calls the function from another thread, or never if the player cancels.
void pick_file(const std::string& title, const Kinds& kinds, size_t limit, std::function<void(PickedFile)> done);

// With the application chosen by the player for this kind of file.
void open_file(const std::string& path);

} // namespace desktop
