// What depends on the system: icon near the clock and choice of a file.
#pragma once

#include <functional>
#include <string>

namespace desktop {

// Returns false where the icon is not available. The functions are called from another thread.
bool start_tray(const std::string& show, const std::string& quit, void (*on_show)(), void (*on_quit)());
// Before tray_shutdown.
void stop_tray();

struct PickedFile {
    std::string name, content;
    bool too_big = false;
};
// Calls the function from another thread, or never if the player cancels.
void pick_png(const std::string& title, size_t limit, std::function<void(PickedFile)> done);

} // namespace desktop
