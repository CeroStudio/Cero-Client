#include "modpack.hpp"
#include "net.hpp"
#include "storage.hpp"
#include "text.hpp"

#include <algorithm>
#include <atomic>
#include <filesystem>
#include <fstream>
#include <map>
#include <set>

extern "C" {
#include "../../../include/crypto/sha1.h"
#include "../../../include/instances/instance.h"
#include "../../../include/net/download.h"
#include "../../../include/vendor/miniz.h"
}

namespace fs = std::filesystem;

namespace modpack {
namespace {

constexpr size_t kMaxFiles = 5000;
constexpr size_t kMaxText = 16 * 1024 * 1024;
constexpr uint64_t kMaxUnpacked = 4ull << 30; // a small archive can hide a huge one
constexpr uint64_t kMaxOne = 1ull << 30;
constexpr size_t kAtOnce = 16;  // downloads between two steps of the progress
constexpr size_t kQuestion = 50; // files asked at once to CurseForge
const char kTemporary[] = ".pack-"; // next to the instances

struct File {
    std::string path, url, sha1;
};

struct Pack {
    std::string name, game, loader = "vanilla", build;
    std::vector<std::string> overrides; // folders of the archive
    std::vector<File> files;
    std::map<content::Kind, std::vector<content::Item>> known; // those of CurseForge
    std::vector<std::string> missing;
};

class Archive {
public:
    explicit Archive(const std::string& path) {
        // Reads the file little by little: some packs are big.
        open_ = mz_zip_reader_init_file(&zip_, path.c_str(), 0);
    }
    ~Archive() {
        if (open_) mz_zip_reader_end(&zip_);
    }
    Archive(const Archive&) = delete;
    Archive& operator=(const Archive&) = delete;

    bool ok() const { return open_; }
    int count() { return static_cast<int>(mz_zip_reader_get_num_files(&zip_)); }
    bool describe(int index, mz_zip_archive_file_stat& stat) { return mz_zip_reader_file_stat(&zip_, index, &stat); }
    bool read(int index, std::string& out, uint64_t limit) {
        mz_zip_archive_file_stat stat;
        if (!describe(index, stat) || stat.m_uncomp_size > limit) return false;
        out.resize(static_cast<size_t>(stat.m_uncomp_size));
        return out.empty() || mz_zip_reader_extract_to_mem(&zip_, index, &out[0], out.size(), 0);
    }
    bool read(const char* name, std::string& out) {
        const int index = mz_zip_reader_locate_file(&zip_, name, nullptr, 0);
        return index >= 0 && read(index, out, kMaxText);
    }

private:
    mz_zip_archive zip_ = {};
    bool open_ = false;
};

const cJSON* child(const cJSON* object, const char* key) { return cJSON_GetObjectItemCaseSensitive(object, key); }
long long number(const cJSON* object, const char* key) {
    const cJSON* item = child(object, key);
    return cJSON_IsNumber(item) ? static_cast<long long>(item->valuedouble) : 0;
}
bool starts_with(const std::string& text, const std::string& start) { return text.rfind(start, 0) == 0; }

// A pack only writes in its instance, and never in what the launcher downloads itself.
bool safe_path(const std::string& path) {
    if (path.empty() || path.size() > 400 || path.find_first_of("\\:*?\"<>|") != std::string::npos) return false;
    if (std::any_of(path.begin(), path.end(), [](unsigned char c) { return c < 32; })) return false;
    size_t begin = 0;
    while (begin <= path.size()) {
        const size_t end = std::min(path.find('/', begin), path.size());
        std::string part = path.substr(begin, end - begin);
        // Windows ignores the dots and spaces at the end.
        if (part.empty() || part.back() == '.' || part.back() == ' ') return false;
        if (begin == 0) {
            for (char& c : part) if (c >= 'A' && c <= 'Z') c += 32;
            for (const char* ours : {"versions", "libraries", "assets", "runtime", "natives", "cero-content.json"})
                if (part == ours) return false;
        }
        begin = end + 1;
    }
    return true;
}

// The sites that the format of Modrinth allows.
bool safe_url(const std::string& url) {
    for (const char* site : {"https://cdn.modrinth.com/", "https://github.com/", "https://raw.githubusercontent.com/", "https://gitlab.com/"})
        if (starts_with(url, site)) return true;
    return false;
}
bool safe_curseforge_url(const std::string& url) {
    return starts_with(url, "https://edge.forgecdn.net/") || starts_with(url, "https://mediafilez.forgecdn.net/") || starts_with(url, "https://cdn.modrinth.com/");
}

// --- Formats ---

std::string read_modrinth(const std::string& text, Pack& pack) {
    const Json json = parse_json(text);
    if (number(json.get(), "formatVersion") != 1 || text_of(json.get(), "game") != "minecraft") return "content.error.pack";
    pack.name = text_of(json.get(), "name");
    pack.overrides = {"overrides", "client-overrides"};
    const cJSON* needs = child(json.get(), "dependencies");
    pack.game = text_of(needs, "minecraft");
    for (const auto& [key, loader] : {std::pair("fabric-loader", "fabric"), std::pair("quilt-loader", "quilt"), std::pair("neoforge", "neoforge"), std::pair("forge", "forge")}) {
        if (text_of(needs, key).empty()) continue;
        pack.loader = loader;
        pack.build = text_of(needs, key);
        break;
    }
    const cJSON* one;
    cJSON_ArrayForEach(one, child(json.get(), "files")) {
        if (text_of(child(one, "env"), "client") == "unsupported") continue; // for the servers
        File file{text_of(one, "path"), "", text_of(child(one, "hashes"), "sha1")};
        const cJSON* url;
        cJSON_ArrayForEach(url, child(one, "downloads"))
            if (file.url.empty() && cJSON_IsString(url) && safe_url(url->valuestring)) file.url = url->valuestring;
        if (!safe_path(file.path) || file.url.empty() || file.sha1.size() != 40) return "content.error.pack";
        pack.files.push_back(std::move(file));
    }
    return "";
}

// Asks about many files or mods, some at a time. False if the server does not answer.
bool ask_curseforge(const std::string& path, const char* name, const std::vector<long long>& ids, const std::function<void(const cJSON*)>& each) {
    for (size_t begin = 0; begin < ids.size(); begin += kQuestion) {
        std::string list;
        for (size_t i = begin; i < std::min(begin + kQuestion, ids.size()); ++i) list += (list.empty() ? "" : ",") + std::to_string(ids[i]);
        const net::Reply reply = net::request("POST", net::kApi + "/api/curseforge/" + path, storage::token(), "{\"" + std::string(name) + "\":[" + list + "]}");
        if (!reply.ok()) return false;
        const Json json = parse_json(reply.body);
        const cJSON* one;
        cJSON_ArrayForEach(one, child(json.get(), "data")) each(one);
    }
    return true;
}

std::string read_curseforge(const std::string& text, Pack& pack) {
    const Json json = parse_json(text);
    const cJSON* minecraft = child(json.get(), "minecraft");
    if (text_of(json.get(), "manifestType") != "minecraftModpack") return "content.error.pack";
    pack.name = text_of(json.get(), "name");
    pack.game = text_of(minecraft, "version");
    pack.overrides = {text_of(json.get(), "overrides")};
    const cJSON* one;
    cJSON_ArrayForEach(one, child(minecraft, "modLoaders")) {
        const std::string id = text_of(one, "id");
        const size_t cut = id.find('-');
        if (cut == std::string::npos || (pack.loader != "vanilla" && !is_true(one, "primary"))) continue;
        pack.loader = id.substr(0, cut);
        pack.build = id.substr(cut + 1);
        if (starts_with(pack.build, pack.game + "-")) pack.build.erase(0, pack.game.size() + 1);
    }
    if (loader_type_from_str(pack.loader.c_str()) == LOADER_VANILLA && pack.loader != "vanilla") return "content.error.pack";

    std::vector<long long> files, projects;
    cJSON_ArrayForEach(one, child(json.get(), "files")) {
        if (number(one, "fileID") <= 0 || number(one, "projectID") <= 0) return "content.error.pack";
        files.push_back(number(one, "fileID"));
        projects.push_back(number(one, "projectID"));
    }
    if (files.size() > kMaxFiles) return "content.error.pack";
    if (files.empty()) return "";
    if (!content::available(content::Site::curseforge)) return "content.error.noCurseforge";

    struct Project {
        std::string title, icon;
        long long kind = 0;
    };
    std::map<long long, Project> described;
    if (!ask_curseforge("mods", "modIds", projects, [&](const cJSON* mod) {
            described[number(mod, "id")] = {text_of(mod, "name"), text_of(child(mod, "logo"), "thumbnailUrl"), number(mod, "classId")};
        })) return "content.error.network";
    size_t found = 0;
    std::string error;
    const bool answered = ask_curseforge("mods/files", "fileIds", files, [&](const cJSON* file) {
        ++found;
        const Project& project = described[number(file, "modId")];
        const std::string name = text_of(file, "fileName"), url = text_of(file, "downloadUrl");
        const content::Kind kind = project.kind == 12 ? content::Kind::pack : project.kind == 6552 ? content::Kind::shader : content::Kind::mod;
        // A world is not a file to put somewhere: the player does it.
        if (url.empty() || project.kind == 17) {
            pack.missing.push_back(project.title.empty() ? name : project.title);
            return;
        }
        const cJSON* hash;
        content::Item item;
        cJSON_ArrayForEach(hash, child(file, "hashes")) if (number(hash, "algo") == 1) item.sha1 = text_of(hash, "value");
        const std::string path = std::string(content::folder_of(kind)) + "/" + name;
        if (name.find('/') != std::string::npos || !safe_path(path) || !safe_curseforge_url(url) || item.sha1.size() != 40) {
            error = "content.error.pack";
            return;
        }
        pack.files.push_back({path, url, item.sha1});
        item.file = name;
        item.title = project.title.empty() ? name : project.title;
        item.icon = project.icon;
        item.version = text_of(file, "displayName");
        item.site = content::Site::curseforge;
        item.project = std::to_string(number(file, "modId"));
        item.release = std::to_string(number(file, "id"));
        item.date = text_of(file, "fileDate");
        item.stable = number(file, "releaseType") == 1;
        const cJSON* need;
        cJSON_ArrayForEach(need, child(file, "dependencies"))
            if (number(need, "relationType") == 3) item.needs.push_back(std::to_string(number(need, "modId")));
        pack.known[kind].push_back(std::move(item));
    });
    if (!answered) return "content.error.network";
    if (!error.empty()) return error;
    return found < std::set<long long>(files.begin(), files.end()).size() ? "content.error.gone" : "";
}

// --- Work ---

std::atomic<unsigned> g_count{0};

// Where a pack is prepared. Disappears if it is not kept.
class Workshop {
public:
    Workshop() {
        const fs::path root = fs::u8path(storage::path("instances"));
        std::error_code error;
        fs::create_directories(root, error);
        folder_ = root / (kTemporary + std::to_string(std::time(nullptr)) + "-" + std::to_string(++g_count));
        fs::create_directories(folder_ / "game", error);
        ok_ = !error;
    }
    ~Workshop() {
        std::error_code error;
        fs::remove_all(folder_, error);
    }
    Workshop(const Workshop&) = delete;
    Workshop& operator=(const Workshop&) = delete;

    bool ok() const { return ok_; }
    std::string archive() const { return (folder_ / "pack.zip").string(); }
    fs::path game() const { return folder_ / "game"; }

private:
    fs::path folder_;
    bool ok_ = false;
};

bool download(std::vector<File>& files, const fs::path& folder, const Progress& progress, bool& stopped) {
    std::set<std::string> seen;
    files.erase(std::remove_if(files.begin(), files.end(), [&](const File& file) { return !seen.insert(file.path).second; }), files.end());
    std::vector<std::string> paths;
    for (const File& file : files) {
        const fs::path path = folder / fs::u8path(file.path);
        std::error_code error;
        fs::create_directories(path.parent_path(), error);
        paths.push_back(path.string());
    }
    for (size_t begin = 0; begin < files.size(); begin += kAtOnce) {
        if (!progress("content.step.files", 5 + static_cast<int>(85 * begin / files.size()))) {
            stopped = true;
            return false;
        }
        std::vector<size_t> left;
        for (size_t i = begin; i < std::min(begin + kAtOnce, files.size()); ++i) left.push_back(i);
        for (int attempt = 0; attempt < 3 && !left.empty(); ++attempt) {
            std::vector<download_job_t> jobs;
            for (const size_t i : left) jobs.push_back({files[i].url.c_str(), paths[i].c_str()});
            download_files_parallel(jobs.data(), static_cast<int>(jobs.size()), 8);
            left.erase(std::remove_if(left.begin(), left.end(), [&](size_t i) { return sha1_file_matches(paths[i].c_str(), files[i].sha1.c_str()); }), left.end());
        }
        if (!left.empty()) return false;
    }
    return true;
}

std::string unpack(Archive& archive, const std::vector<std::string>& overrides, const fs::path& folder) {
    uint64_t total = 0;
    for (const std::string& name : overrides) {
        if (name.empty()) continue;
        const std::string start = name + "/";
        for (int i = 0; i < archive.count(); ++i) {
            mz_zip_archive_file_stat stat;
            if (!archive.describe(i, stat)) return "content.error.pack";
            const std::string path = stat.m_filename;
            if (!starts_with(path, start) || path.back() == '/') continue;
            const std::string inside = path.substr(start.size());
            if (!safe_path(inside)) continue;
            total += stat.m_uncomp_size;
            std::string content;
            if (total > kMaxUnpacked || !archive.read(i, content, kMaxOne)) return "content.error.pack";
            const fs::path target = folder / fs::u8path(inside);
            std::error_code error;
            fs::create_directories(target.parent_path(), error);
            std::ofstream file(target, std::ios::binary); // any letter, even on Windows
            file.write(content.data(), static_cast<std::streamsize>(content.size()));
            file.close();
            if (!file) return "content.error.write";
        }
    }
    return "";
}

// The archive is in the workshop.
Result build(Workshop& workshop, const std::string& chosen, const std::string& site_name, const Progress& progress) {
    Archive archive(workshop.archive());
    Pack pack;
    std::string text, error = "content.error.pack";
    if (!archive.ok()) return {error, "", {}};
    if (archive.read("modrinth.index.json", text)) error = read_modrinth(text, pack);
    else if (archive.read("manifest.json", text)) error = read_curseforge(text, pack);
    if (!error.empty()) return {error, "", {}};
    if (pack.game.empty() || pack.game.size() > 60 || pack.build.size() > 60 || pack.files.size() > kMaxFiles) return {"content.error.pack", "", {}};

    bool stopped = false;
    if (!download(pack.files, workshop.game(), progress, stopped)) return {stopped ? "content.stopped" : "content.error.network", "", {}};
    if (!progress("content.step.unpack", 92)) return {"content.stopped", "", {}};
    error = unpack(archive, pack.overrides, workshop.game());
    if (!error.empty()) return {error, "", {}};
    content::Target target{workshop.game().string(), pack.game, pack.loader};
    for (const auto& [kind, items] : pack.known) content::remember(kind, target, items);
    if (!progress("content.step.unpack", 98)) return {"content.stopped", "", {}};

    std::string name = trimmed(chosen);
    if (name.empty()) name = trimmed(site_name.empty() ? pack.name : site_name);
    if (name.empty()) name = "Modpack";
    char id[64], folder[4096];
    instances_init();
    if (!instance_create(shortened(name).c_str(), pack.game.c_str(), loader_type_from_str(pack.loader.c_str()), pack.build.c_str(), id, sizeof(id)))
        return {"content.error.write", "", {}};
    instance_get_dir(id, folder, sizeof(folder));
    std::error_code failure;
    fs::remove(folder, failure); // empty: its place is for the prepared one
    fs::rename(workshop.game(), folder, failure);
    if (failure) {
        instance_delete(id);
        return {"content.error.write", "", {}};
    }
    return {"", id, pack.missing};
}

} // namespace

void clean() {
    std::error_code error;
    std::vector<fs::path> old;
    for (fs::directory_iterator at(fs::u8path(storage::path("instances")), error); !error && at != fs::directory_iterator(); at.increment(error))
        if (starts_with(at->path().filename().u8string(), kTemporary)) old.push_back(at->path());
    for (const fs::path& path : old) fs::remove_all(path, error);
}

Result install(const content::PackRelease& release, const std::string& name, const Progress& progress) try {
    if (release.url.empty()) return {"content.error.packRefused", "", {}};
    if (!safe_curseforge_url(release.url)) return {"content.error.pack", "", {}};
    Workshop workshop;
    if (!workshop.ok()) return {"content.error.write", "", {}};
    if (!progress("content.step.pack", 1)) return {"content.stopped", "", {}};
    const std::string path = workshop.archive();
    if (!download_file(release.url.c_str(), path.c_str()) || !sha1_file_matches(path.c_str(), release.sha1.c_str())) return {"content.error.network", "", {}};
    return build(workshop, name, release.title, progress);
} catch (const std::exception&) { // a name that the system refuses
    return {"content.error.write", "", {}};
}

Result import(const std::string& content, const Progress& progress) try {
    Workshop workshop;
    if (!workshop.ok() || !storage::write(workshop.archive(), content)) return {"content.error.write", "", {}};
    if (!progress("content.step.pack", 1)) return {"content.stopped", "", {}};
    return build(workshop, "", "", progress);
} catch (const std::exception&) {
    return {"content.error.write", "", {}};
}

} // namespace modpack
