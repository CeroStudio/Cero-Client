#include "disk.hpp"
#include "storage.hpp"

#include <filesystem>

extern "C" {
#include "../../../include/launch/game_registry.h"
#include "../../../include/launch/launch_lock.h"
}

namespace fs = std::filesystem;

namespace disk {
namespace {

// Written by the launcher or a game at this moment.
const char kOpenLog[] = "latest.log";

} // namespace

const std::vector<Part>& parts() {
    static const std::vector<Part> all = {
        {"games", {"versions", "libraries", "mappings"}, true},
        {"assets", {"assets"}, true},
        {"java", {"runtime"}, true},
        {"temporary", {"logs", "cache", "downloads", "opened"}, true},
        {"worlds", {"saves"}, false},
        {"instances", {"instances"}, false},
        {"screenshots", {"screenshots"}, false},
        {"packs", {"resourcepacks"}, false},
    };
    return all;
}

double size_mb(const Part& part) {
    std::uintmax_t bytes = 0;
    for (const char* folder : part.folders) {
        std::error_code error;
        fs::recursive_directory_iterator at(storage::path(folder), fs::directory_options::skip_permission_denied, error);
        for (; !error && at != fs::recursive_directory_iterator(); at.increment(error)) {
            std::error_code ignored;
            if (!at->is_regular_file(ignored) || at->is_symlink(ignored)) continue;
            const std::uintmax_t size = at->file_size(ignored);
            if (!ignored) bytes += size;
        }
    }
    return static_cast<double>(bytes) / (1024 * 1024);
}

double free_mb() {
    std::error_code error;
    const fs::space_info space = fs::space(storage::path("."), error);
    return error ? -1 : static_cast<double>(space.available) / (1024 * 1024);
}

bool clear(const Part& part) {
    if (!part.replaceable) return false;
    // A game that starts meanwhile waits, then downloads what is missing.
    launch_prep_lock(nullptr, nullptr);
    const bool possible = game_registry_running_count() == 0;
    if (possible) {
        for (const char* folder : part.folders) {
            std::error_code error;
            for (fs::directory_iterator at(storage::path(folder), error); !error && at != fs::directory_iterator(); at.increment(error)) {
                std::error_code ignored;
                if (at->path().filename() != kOpenLog) fs::remove_all(at->path(), ignored);
            }
        }
    }
    launch_prep_unlock();
    return possible;
}

} // namespace disk
