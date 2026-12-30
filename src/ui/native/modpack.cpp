#include "modpack.hpp"
#include "net.hpp"
#include "storage.hpp"
#include "text.hpp"

#include <algorithm>
#include <atomic>
#include <ctime>
#include <filesystem>
#include <fstream>
#include <map>
#include <set>

extern "C" {
#include "../../../include/crypto/sha1.h"
#include "../../../include/instances/instance.h"
#include "../../../include/launch/forge.h"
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
    std::vector<std::string> missing, unknown;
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

// Where the files of CurseForge are, and what they are.
std::string find_curseforge(const std::vector<long long>& files, const std::vector<long long>& projects, Pack& pack) {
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
    return find_curseforge(files, projects, pack);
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

// The pack was read. A key has no archive.
Result finish(Workshop& workshop, Archive* archive, Pack& pack, const std::string& chosen, const Progress& progress) {
    bool stopped = false;
    if (!download(pack.files, workshop.game(), progress, stopped)) return {stopped ? "content.stopped" : "content.error.network", "", {}};
    if (!progress("content.step.unpack", 92)) return {"content.stopped", "", {}};
    if (archive) {
        const std::string error = unpack(*archive, pack.overrides, workshop.game());
        if (!error.empty()) return {error, "", {}};
    }
    content::Target target{workshop.game().string(), pack.game, pack.loader};
    for (const auto& [kind, items] : pack.known) content::remember(kind, target, items);
    if (!progress("content.step.unpack", 98)) return {"content.stopped", "", {}};

    std::string name = trimmed(chosen);
    if (name.empty()) name = trimmed(pack.name);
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
    return {"", id, pack.missing, pack.unknown};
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

    return finish(workshop, &archive, pack, chosen.empty() ? site_name : chosen, progress);
}

// --- Export ---

// Settings that make the pack. Neither the worlds nor the options of the player, which also name their servers.
const char* const kSettings[] = {"config", "defaultconfigs", "kubejs", "scripts"};
const char kOff[] = ".disabled";

struct Local {
    content::Kind kind = content::Kind::mod;
    content::Item item;
    std::string path, sha1; // on the disk. No hash: a folder
    std::string inside;     // in the pack
    content::Source source; // without address if Modrinth does not have it
};

// Empty if it worked.
std::string look(const content::Target& target, const Progress& progress, std::vector<Local>& out) {
    for (const content::Kind kind : {content::Kind::mod, content::Kind::pack, content::Kind::shader}) {
        if (!content::possible(kind, target.loader)) continue;
        for (content::Item& item : content::installed(kind, target, false)) {
            Local one;
            one.kind = kind;
            one.path = content::path_of(kind, target, item);
            one.inside = std::string(content::folder_of(kind)) + "/" + item.file + (item.enabled ? "" : kOff);
            one.item = std::move(item);
            out.push_back(std::move(one));
        }
    }
    std::vector<std::string> hashes;
    for (size_t i = 0; i < out.size(); ++i) {
        if (!progress("content.step.look", static_cast<int>(40 * i / out.size()))) return "content.stopped";
        std::error_code ignored;
        if (fs::is_directory(fs::path(out[i].path), ignored)) continue;
        out[i].sha1 = content::hash_of(out[i].path);
        if (out[i].sha1.empty()) return "content.error.read";
        hashes.push_back(out[i].sha1);
    }
    if (!progress("content.step.look", 40)) return "content.stopped";
    std::map<std::string, content::Source> known;
    if (!content::find_sources(hashes, known)) return "content.error.search";
    for (Local& one : out) {
        const auto found = known.find(one.sha1);
        if (found != known.end() && safe_path(one.inside)) one.source = found->second;
    }
    return "";
}

// What "the latest" means today: a pack names its loader. Empty if the site does not answer.
std::string latest_build(const std::string& loader, const std::string& game) {
    const net::Reply reply = net::request("GET", versions_url(loader, game));
    const Json json = parse_json(reply.body);
    if (!reply.ok()) return "";
    if (loader == "forge") {
        const cJSON* promos = child(json.get(), "promos");
        const std::string recommended = text_of(promos, (game + "-recommended").c_str());
        return recommended.empty() ? text_of(promos, (game + "-latest").c_str()) : recommended;
    }
    std::string best;
    const cJSON* one;
    if (loader == "neoforge") {
        cJSON_ArrayForEach(one, child(json.get(), "versions"))
            if (cJSON_IsString(one) && neoforge_matches(game.c_str(), one->valuestring) && loader_version_better(one->valuestring, best.c_str())) best = one->valuestring;
        return best;
    }
    if (loader == "fabric") return text_of(child(cJSON_GetArrayItem(json.get(), 0), "loader"), "version");
    cJSON_ArrayForEach(one, json.get()) {
        const std::string version = text_of(child(one, "loader"), "version");
        if (!version.empty() && loader_version_better(version.c_str(), best.c_str())) best = version;
    }
    return best;
}

class Writer {
public:
    explicit Writer(const std::string& path) { open_ = mz_zip_writer_init_file(&zip_, path.c_str(), 0); }
    ~Writer() {
        if (open_) mz_zip_writer_end(&zip_);
    }
    Writer(const Writer&) = delete;
    Writer& operator=(const Writer&) = delete;

    bool add(const std::string& name, const std::string& content) {
        const std::string end = name.substr(name.rfind('.') + 1);
        const bool packed = end == "jar" || end == "zip" || end == "png" || end == "ogg";
        return open_ && mz_zip_writer_add_mem(&zip_, name.c_str(), content.data(), content.size(), packed ? MZ_NO_COMPRESSION : MZ_DEFAULT_LEVEL);
    }
    bool add_file(const std::string& name, const fs::path& path) {
        std::string content;
        return storage::read(path.string(), content, kMaxOne) && add(name, content);
    }
    // With what it contains.
    bool add_folder(const std::string& name, const fs::path& path) {
        std::error_code error;
        for (fs::recursive_directory_iterator at(path, error); !error && at != fs::recursive_directory_iterator(); at.increment(error)) {
            std::error_code ignored;
            if (at->is_symlink(ignored) || !at->is_regular_file(ignored)) continue;
            if (!add_file(name + "/" + at->path().lexically_relative(path).generic_u8string(), at->path())) return false;
        }
        return !error;
    }
    bool finish() { return open_ && mz_zip_writer_finalize_archive(&zip_); }

private:
    mz_zip_archive zip_ = {};
    bool open_ = false;
};

std::string index_of(const Source& source, const std::string& build, const std::vector<Local>& files) {
    Json json(cJSON_CreateObject());
    cJSON_AddNumberToObject(json.get(), "formatVersion", 1);
    cJSON_AddStringToObject(json.get(), "game", "minecraft");
    cJSON_AddStringToObject(json.get(), "versionId", written(local_time(std::time(nullptr)), "%Y.%m.%d").c_str());
    cJSON_AddStringToObject(json.get(), "name", source.name.c_str());
    cJSON* list = cJSON_AddArrayToObject(json.get(), "files");
    for (const Local& file : files) {
        if (file.source.url.empty()) continue;
        cJSON* one = cJSON_CreateObject();
        cJSON_AddItemToArray(list, one);
        cJSON_AddStringToObject(one, "path", file.inside.c_str());
        cJSON* hashes = cJSON_AddObjectToObject(one, "hashes");
        cJSON_AddStringToObject(hashes, "sha1", file.sha1.c_str());
        cJSON_AddStringToObject(hashes, "sha512", file.source.sha512.c_str());
        cJSON_AddItemToArray(cJSON_AddArrayToObject(one, "downloads"), cJSON_CreateString(file.source.url.c_str()));
        cJSON_AddNumberToObject(one, "fileSize", file.source.size);
    }
    cJSON* needs = cJSON_AddObjectToObject(json.get(), "dependencies");
    cJSON_AddStringToObject(needs, "minecraft", source.target.game.c_str());
    const std::string& loader = source.target.loader;
    if (loader != "vanilla") cJSON_AddStringToObject(needs, loader == "fabric" || loader == "quilt" ? (loader + "-loader").c_str() : loader.c_str(), build.c_str());
    return print_json(json);
}

// Free, and that every system accepts.
fs::path export_path(const std::string& title) {
    std::string name;
    for (const char c : title) name += static_cast<unsigned char>(c) < 32 || std::string("\\/:*?\"<>|").find(c) != std::string::npos ? '-' : c;
    while (!name.empty() && (name.back() == '.' || name.back() == ' ')) name.pop_back();
    if (name.empty() || name[0] == '.') name = "Modpack" + name;
    const fs::path folder = fs::u8path(storage::path("exports"));
    std::error_code error;
    fs::create_directories(folder, error);
    fs::path path = folder / fs::u8path(name + ".mrpack");
    for (int i = 2; fs::exists(path, error); ++i) path = folder / fs::u8path(name + " (" + std::to_string(i) + ").mrpack");
    return path;
}

// --- Keys ---

std::string shared_list(const Source& source, const std::vector<Local>& files, std::vector<std::string>& unknown) {
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), "name", source.name.c_str());
    cJSON_AddStringToObject(json.get(), "game", source.target.game.c_str());
    cJSON_AddStringToObject(json.get(), "loader", source.target.loader.c_str());
    cJSON_AddStringToObject(json.get(), "build", source.build.c_str());
    cJSON* list = cJSON_AddArrayToObject(json.get(), "files");
    for (const Local& file : files) {
        // The player can have put another file under the same name.
        const bool curseforge = file.item.site == content::Site::curseforge && !file.item.project.empty() && !file.sha1.empty() && file.item.sha1 == file.sha1;
        if (file.source.url.empty() && !curseforge) {
            unknown.push_back(file.item.title);
            continue;
        }
        cJSON* one = cJSON_CreateObject();
        cJSON_AddItemToArray(list, one);
        cJSON_AddStringToObject(one, "kind", content::folder_of(file.kind));
        cJSON_AddStringToObject(one, "file", file.item.file.c_str());
        cJSON_AddStringToObject(one, "sha1", file.sha1.c_str());
        cJSON_AddStringToObject(one, "site", file.source.url.empty() ? "curseforge" : "modrinth");
        if (file.source.url.empty()) {
            cJSON_AddStringToObject(one, "project", file.item.project.c_str());
            cJSON_AddStringToObject(one, "release", file.item.release.c_str());
        }
        if (!file.item.enabled) cJSON_AddTrueToObject(one, "off");
    }
    cJSON* missing = cJSON_AddArrayToObject(json.get(), "missing");
    for (const std::string& name : unknown) cJSON_AddItemToArray(missing, cJSON_CreateString(name.c_str()));
    return print_json(json);
}

std::string read_shared(const std::string& text, Pack& pack) {
    const Json json = parse_json(text);
    pack.name = text_of(json.get(), "name");
    pack.game = text_of(json.get(), "game");
    pack.loader = text_of(json.get(), "loader");
    pack.build = text_of(json.get(), "build");
    if (pack.game.empty() || pack.game.size() > 60 || pack.build.size() > 60) return "content.error.key";
    if (loader_type_from_str(pack.loader.c_str()) == LOADER_VANILLA && pack.loader != "vanilla") return "content.error.key";

    std::set<std::string> off; // by hash
    std::vector<std::string> hashes;
    std::vector<long long> files, projects;
    std::vector<File> modrinth;
    const cJSON* list = child(json.get(), "files");
    if (static_cast<size_t>(cJSON_GetArraySize(list)) > kMaxFiles) return "content.error.key";
    const cJSON* one;
    cJSON_ArrayForEach(one, list) {
        const std::string kind = text_of(one, "kind"), sha1 = text_of(one, "sha1");
        if (sha1.size() != 40 || (kind != "mods" && kind != "resourcepacks" && kind != "shaderpacks")) return "content.error.key";
        if (is_true(one, "off")) off.insert(sha1);
        if (text_of(one, "site") == "curseforge") {
            files.push_back(std::atoll(text_of(one, "release").c_str()));
            projects.push_back(std::atoll(text_of(one, "project").c_str()));
            continue;
        }
        const std::string file = text_of(one, "file");
        if (file.find('/') != std::string::npos || !safe_path(kind + "/" + file)) return "content.error.key";
        hashes.push_back(sha1);
        modrinth.push_back({kind + "/" + file, "", sha1});
    }
    cJSON_ArrayForEach(one, child(json.get(), "missing")) if (cJSON_IsString(one)) pack.unknown.push_back(one->valuestring);

    std::map<std::string, content::Source> known;
    if (!content::find_sources(hashes, known)) return "content.error.network";
    for (File& file : modrinth) {
        file.url = known[file.sha1].url;
        if (file.url.empty()) pack.unknown.push_back(file.path.substr(file.path.find('/') + 1)); // the site removed it
        else pack.files.push_back(std::move(file));
    }
    const std::string error = find_curseforge(files, projects, pack);
    if (!error.empty()) return error;
    for (File& file : pack.files) if (off.count(file.sha1)) file.path += kOff;
    return "";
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

std::string versions_url(const std::string& loader, const std::string& game) {
    if (loader == "fabric") return "https://meta.fabricmc.net/v2/versions/loader/" + net::escaped(game);
    if (loader == "quilt") return "https://meta.quiltmc.org/v3/versions/loader/" + net::escaped(game);
    if (loader == "forge") return "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json";
    return "https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge";
}

Exported save(const Source& source, const Progress& progress) try {
    std::vector<Local> files;
    std::string error = look(source.target, progress, files);
    if (!error.empty()) return {error, ""};
    const fs::path folder = fs::u8path(source.target.folder);
    std::error_code ignored;
    if (files.empty() && std::none_of(std::begin(kSettings), std::end(kSettings), [&](const char* name) { return fs::is_directory(folder / name, ignored); }))
        return {"content.error.empty", ""};
    std::string build = source.build;
    if (build.empty() && source.target.loader != "vanilla") build = latest_build(source.target.loader, source.target.game);
    if (build.empty() && source.target.loader != "vanilla") return {"content.error.search", ""};

    Workshop workshop;
    if (!workshop.ok()) return {"content.error.write", ""};
    {
        Writer writer(workshop.archive());
        if (!writer.add("modrinth.index.json", index_of(source, build, files))) return {"content.error.write", ""};
        for (size_t i = 0; i < files.size(); ++i) {
            if (!progress("content.step.write", 50 + static_cast<int>(40 * i / files.size()))) return {"content.stopped", ""};
            const Local& file = files[i];
            if (!file.source.url.empty()) continue;
            const std::string name = "overrides/" + file.inside;
            const fs::path path(file.path);
            if (!(file.sha1.empty() ? writer.add_folder(name, path) : writer.add_file(name, path))) return {"content.error.write", ""};
        }
        if (!progress("content.step.write", 90)) return {"content.stopped", ""};
        for (const char* name : kSettings)
            if (fs::is_directory(folder / name, ignored) && !writer.add_folder(std::string("overrides/") + name, folder / name)) return {"content.error.write", ""};
        if (!writer.finish()) return {"content.error.write", ""};
    }
    const fs::path path = export_path(source.name);
    std::error_code failure;
    fs::rename(fs::path(workshop.archive()), path, failure);
    if (failure) return {"content.error.write", ""};
    return {"", path.u8string()};
} catch (const std::exception&) {
    return {"content.error.write", ""};
}

Shared share(const Source& source, const Progress& progress) try {
    Shared out;
    const std::string token = storage::token();
    if (token.empty()) return {"content.error.account", "", 0, {}};
    std::vector<Local> files;
    out.error = look(source.target, progress, files);
    if (!out.error.empty()) return out;
    if (files.empty()) return {"content.error.empty", "", 0, {}};
    const std::string list = shared_list(source, files, out.unknown);
    if (!progress("content.step.share", 80)) return {"content.stopped", "", 0, {}};
    const net::Reply reply = net::request("POST", net::kApi + "/api/packs", token, list);
    const Json json = parse_json(reply.body);
    out.key = reply.ok() ? read_key(text_of(json.get(), "key")) : "";
    out.days = static_cast<int>(number(json.get(), "days"));
    if (out.key.empty()) out.error = reply.status == 401 ? "content.error.account" : "content.error.share";
    return out;
} catch (const std::exception&) {
    return {"content.error.share", "", 0, {}};
}

Result receive(const std::string& key, const Progress& progress) try {
    const std::string token = storage::token();
    if (token.empty()) return {"content.error.account", "", {}, {}};
    if (!progress("content.step.pack", 1)) return {"content.stopped", "", {}, {}};
    const net::Reply reply = net::request("GET", net::kApi + "/api/packs/" + net::escaped(key), token);
    if (!reply.ok()) return {reply.status == 404 ? "content.error.key" : reply.status == 401 ? "content.error.account" : "content.error.network", "", {}, {}};
    Pack pack;
    const std::string error = read_shared(reply.body, pack);
    if (!error.empty()) return {error, "", {}, {}};
    Workshop workshop;
    if (!workshop.ok()) return {"content.error.write", "", {}, {}};
    return finish(workshop, nullptr, pack, "", progress);
} catch (const std::exception&) {
    return {"content.error.write", "", {}, {}};
}

std::string written_key(const std::string& key) {
    std::string out;
    for (size_t i = 0; i < key.size(); ++i) out += (i && i % 4 == 0 ? "-" : "") + std::string(1, key[i]);
    return out;
}

std::string read_key(const std::string& text) {
    std::string key;
    for (char c : text) {
        if (c >= 'a' && c <= 'z') c -= 32;
        if ((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) key += c;
        else if (c != '-' && c != ' ' && c != '\t' && c != '\r' && c != '\n') return "";
    }
    return key.size() == 12 ? key : "";
}

} // namespace modpack
