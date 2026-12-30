// Mods, resource packs and shaders of an instance: search on the sites, files, dependencies and updates.
// Everything here can take time: never on the main thread.
#pragma once

#include <map>
#include <string>
#include <vector>

namespace content {

enum class Kind { mod, pack, shader, modpack };
enum class Site { modrinth, curseforge };

// The instance that receives the files.
struct Target {
    std::string folder, game, loader;
};

struct Project {
    Site site = Site::modrinth;
    std::string id, title, author, summary, icon;
    double downloads = 0;
};

struct Item {
    std::string file; // name without the end of the files that are turned off
    std::string title, version, icon;
    std::string project, release, sha1, date; // empty when no site knows the file
    Site site = Site::modrinth;
    bool stable = true, enabled = true;
    std::vector<std::string> needs; // other projects of the same site
};

struct Found {
    bool ok = false, more = false;
    std::vector<Project> projects;
};
// The modpacks do not depend on the target.
Found search(Site site, Kind kind, const Target& target, const std::string& text, int offset);

struct Details {
    bool ok = false;
    Project project;
    std::string picture, license, date;
};
Details details(Site site, const std::string& project);
// For the browser.
std::string page_of(Site site, const std::string& project);

// CurseForge needs a key, that only our server has.
bool available(Site site);

// The files in the folder of the instance, with what is known about them. "identify" asks Modrinth about the unknown ones.
std::vector<Item> installed(Kind kind, const Target& target, bool identify);

struct Result {
    std::string error; // key of the text, empty if it worked
    std::string name;  // what the error is about
    int count = 0;     // files that were added
};
// With all it needs. Replaces the older file of the same project. Nothing changes if something is missing.
Result install(Site site, Kind kind, const Target& target, const std::string& project);
// Files whose project has a newer release.
std::vector<std::string> outdated(Kind kind, const Target& target);
bool remove(Kind kind, const Target& target, const std::string& file);
bool enable(Kind kind, const Target& target, const std::string& file, bool enabled);

struct PackRelease {
    std::string id, version, game, title, url, file, sha1, date;
    bool stable = false;
};
// The newest first. False if the site did not answer.
bool pack_releases(Site site, const std::string& project, std::vector<PackRelease>& out);
// Files that a modpack put in the folder.
void remember(Kind kind, const Target& target, const std::vector<Item>& items);

// Files that Modrinth has, by hash. False if the site did not answer.
struct Source {
    std::string url, sha512;
    double size = 0;
};
bool find_sources(const std::vector<std::string>& hashes, std::map<std::string, Source>& out);
// Of a file. Empty if it cannot be read.
std::string hash_of(const std::string& path);
std::string path_of(Kind kind, const Target& target, const Item& item);

const char* folder_of(Kind kind);
// Creates it if needed.
std::string make_folder(Kind kind, const Target& target);
// Shaders and mods do nothing without a loader.
bool possible(Kind kind, const std::string& loader);

} // namespace content
