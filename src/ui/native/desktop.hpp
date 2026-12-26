// What depends on the system: icon near the clock and choice of a file.
#pragma once

#include <functional>
#include <string>
#include <vector>

namespace desktop {

// Returns false where the icon is not available. The functions are called from another thread.
bool start_tray(const std::string& show, const std::string& quit, void (*on_show)(), void (*on_quit)());
// Before tray_shutdown.
void stop_tray();

// Waits until the player closes it.
void show_error(const std::string& text);

struct PickedFile {
    std::string name, content;
    bool too_big = false;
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
