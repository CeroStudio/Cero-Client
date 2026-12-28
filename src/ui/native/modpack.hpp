// A modpack becomes a new instance: its files, its settings and its loader. Never on the main thread.
#pragma once

#include "content.hpp"

#include <functional>

namespace modpack {

struct Result {
    std::string error;                // key of the text, empty if it worked
    std::string instance;             // id of the new one
    std::vector<std::string> missing; // their authors only allow the site of CurseForge
};
// Key of the text and percentage. Returning false stops the work.
using Progress = std::function<bool(const char* step, int percent)>;

// What a stop in the middle of a work left. Only when the launcher starts.
void clean();
// Without a name, the one of the pack. Nothing stays if something fails.
Result install(const content::PackRelease& release, const std::string& name, const Progress& progress);
// File of Modrinth (.mrpack) or CurseForge (.zip).
Result import(const std::string& content, const Progress& progress);

} // namespace modpack
