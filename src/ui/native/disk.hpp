// Space taken by the files of the launcher and of the game.
#pragma once

#include <string>
#include <vector>

namespace disk {

struct Part {
    const char* id;
    // In the folder of the launcher. The first one is what the player opens.
    std::vector<const char*> folders;
    // Made by the launcher or by the game, which make it again when it is needed.
    bool replaceable;
};
const std::vector<Part>& parts();

// Can take time.
double size_mb(const Part& part);
// Of the disk of the launcher. Negative if it is not known.
double free_mb();
// Can take time. False if a game runs: it uses these files.
bool clear(const Part& part);

} // namespace disk
