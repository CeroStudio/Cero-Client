// A modpack becomes a new instance: its files, its settings and its loader. Never on the main thread.
#pragma once

#include "content.hpp"

#include <functional>

namespace modpack {

struct Result {
    std::string error;                // key of the text, empty if it worked
    std::string instance;             // id of the new one
    std::vector<std::string> missing; // their authors only allow the site of CurseForge
    std::vector<std::string> unknown; // of a key: no site has them
};
// Key of the text and percentage. Returning false stops the work.
using Progress = std::function<bool(const char* step, int percent)>;

// What a stop in the middle of a work left. Only when the launcher starts.
void clean();
// Without a name, the one of the pack. Nothing stays if something fails.
Result install(const content::PackRelease& release, const std::string& name, const Progress& progress);
// File of Modrinth (.mrpack) or CurseForge (.zip).
Result import(const std::string& content, const Progress& progress);


// An instance that becomes a pack.
struct Source {
    std::string name, build; // no build: the latest
    content::Target target;
};
struct Exported {
    std::string error, path;
};
// File of Modrinth, in the folder "exports". What the site does not have is inside, like the settings of the mods.
Exported save(const Source& source, const Progress& progress);

struct Shared {
    std::string error, key;
    int days = 0;
    std::vector<std::string> unknown; // the friend will not have them
};
// The server only keeps the list of the files.
Shared share(const Source& source, const Progress& progress);
Result receive(const std::string& key, const Progress& progress);
// "ABCD-EFGH-JKLM", and the other way: empty if it cannot be a key.
std::string written_key(const std::string& key);
std::string read_key(const std::string& text);

// Where the versions of a loader are.
std::string versions_url(const std::string& loader, const std::string& game);

} // namespace modpack
