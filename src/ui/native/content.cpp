#include "content.hpp"
#include "net.hpp"
#include "storage.hpp"

#include <algorithm>
#include <filesystem>
#include <map>
#include <mutex>
#include <set>

extern "C" {
#include "../../../include/crypto/sha1.h"
#include "../../../include/net/download.h"
}

namespace fs = std::filesystem;

namespace content {
namespace {

const char kModrinth[] = "https://api.modrinth.com/v2";
const char kIndex[] = "cero-content.json"; // where the files come from
const char kOff[] = ".disabled";           // the end that other launchers use too
constexpr int kPage = 20;
constexpr size_t kMaxNeeds = 64;

struct KindInfo {
    const char *modrinth, *folder, *end;
    int curseforge;
};
const KindInfo& info(Kind kind) {
    static const KindInfo all[] = {{"mod", "mods", ".jar", 6}, {"resourcepack", "resourcepacks", ".zip", 12}, {"shader", "shaderpacks", ".zip", 6552}, {"modpack", "", "", 4471}};
    return all[static_cast<int>(kind)];
}

struct Release {
    Site site = Site::modrinth;
    std::string id, project, version, file, url, sha1, date;
    bool stable = false;
    std::vector<std::string> needs;
};

// One change at a time in the index.
std::mutex g_index;

double number(const cJSON* object, const char* key) {
    const cJSON* item = cJSON_GetObjectItemCaseSensitive(object, key);
    return cJSON_IsNumber(item) ? item->valuedouble : 0;
}
const cJSON* child(const cJSON* object, const char* key) { return cJSON_GetObjectItemCaseSensitive(object, key); }
std::string whole(double value) { return std::to_string(static_cast<long long>(value)); }
void add(cJSON* object, const char* key, const std::string& text) { cJSON_AddStringToObject(object, key, text.c_str()); }

std::string quoted(const std::vector<std::string>& texts) {
    Json list(cJSON_CreateArray());
    for (const std::string& text : texts) cJSON_AddItemToArray(list.get(), cJSON_CreateString(text.c_str()));
    return print_json(list);
}

bool ends_with(const std::string& text, const std::string& end) {
    return text.size() >= end.size() && text.compare(text.size() - end.size(), end.size(), end) == 0;
}
bool starts_with(const std::string& text, const std::string& start) { return text.rfind(start, 0) == 0; }

fs::path folder(Kind kind, const Target& target) { return fs::u8path(target.folder) / info(kind).folder; }

// A name from a site must stay in the folder.
bool safe_name(const std::string& name, Kind kind) {
    if (name.size() > 200 || !ends_with(name, info(kind).end) || name[0] == '.') return false;
    return name.find_first_of("/\\:*?\"<>|") == std::string::npos &&
           std::none_of(name.begin(), name.end(), [](unsigned char c) { return c < 32; });
}

bool safe_url(const std::string& url) {
    return starts_with(url, "https://cdn.modrinth.com/") || starts_with(url, "https://edge.forgecdn.net/") ||
           starts_with(url, "https://mediafilez.forgecdn.net/");
}

// The loaders whose files work in this instance.
std::vector<std::string> loaders(Kind kind, const Target& target) {
    if (kind == Kind::pack) return {"minecraft"};
    if (kind == Kind::shader) return {"iris", "optifine", "canvas", "vanilla"};
    if (target.loader == "quilt") return {"quilt", "fabric"};
    // NeoForge started as a copy of Forge.
    if (target.loader == "neoforge" && target.game == "1.20.1") return {"neoforge", "forge"};
    return {target.loader};
}

// --- Index of an instance ---

using Index = std::map<std::string, Item>; // by kind and file

std::string key_of(Kind kind, const std::string& file) { return std::string(info(kind).folder) + "/" + file; }
std::string index_path(const Target& target) { return target.folder + "/" + kIndex; }

Index read_index(const Target& target) {
    Index index;
    std::string text;
    if (!storage::read(index_path(target), text, 8 * 1024 * 1024)) return index;
    const Json json = parse_json(text);
    const cJSON* one;
    cJSON_ArrayForEach(one, json.get()) {
        Item item;
        if (!one->string) continue;
        item.title = text_of(one, "title");
        item.version = text_of(one, "version");
        item.icon = text_of(one, "icon");
        item.site = text_of(one, "site") == "curseforge" ? Site::curseforge : Site::modrinth;
        item.project = text_of(one, "project");
        item.release = text_of(one, "release");
        item.sha1 = text_of(one, "sha1");
        item.date = text_of(one, "date");
        item.stable = is_true(one, "stable");
        const cJSON* need;
        cJSON_ArrayForEach(need, child(one, "needs")) if (cJSON_IsString(need)) item.needs.push_back(need->valuestring);
        index[one->string] = std::move(item);
    }
    return index;
}

bool write_index(const Target& target, const Index& index) {
    Json json(cJSON_CreateObject());
    for (const auto& [key, item] : index) {
        cJSON* one = cJSON_AddObjectToObject(json.get(), key.c_str());
        add(one, "title", item.title);
        add(one, "version", item.version);
        add(one, "icon", item.icon);
        add(one, "site", item.site == Site::curseforge ? "curseforge" : "modrinth");
        add(one, "project", item.project);
        add(one, "release", item.release);
        add(one, "sha1", item.sha1);
        add(one, "date", item.date);
        cJSON_AddBoolToObject(one, "stable", item.stable);
        cJSON* needs = cJSON_AddArrayToObject(one, "needs");
        for (const std::string& need : item.needs) cJSON_AddItemToArray(needs, cJSON_CreateString(need.c_str()));
    }
    return storage::write(index_path(target), print_json(json));
}

// --- Sites ---

net::Reply curseforge(const std::string& path) {
    return net::request("GET", net::kApi + "/api/curseforge/" + path, storage::token());
}

std::string sha1_of(const cJSON* hashes) { // CurseForge
    const cJSON* hash;
    cJSON_ArrayForEach(hash, hashes) if (number(hash, "algo") == 1) return text_of(hash, "value");
    return "";
}

Release read_modrinth(const cJSON* json) {
    Release out;
    out.id = text_of(json, "id");
    out.project = text_of(json, "project_id");
    out.version = text_of(json, "version_number");
    out.date = text_of(json, "date_published");
    out.stable = text_of(json, "version_type") == "release";
    const cJSON *file, *chosen = cJSON_GetArrayItem(child(json, "files"), 0);
    cJSON_ArrayForEach(file, child(json, "files")) if (is_true(file, "primary")) chosen = file;
    out.file = text_of(chosen, "filename");
    out.url = text_of(chosen, "url");
    out.sha1 = text_of(child(chosen, "hashes"), "sha1");
    const cJSON* need;
    cJSON_ArrayForEach(need, child(json, "dependencies"))
        if (text_of(need, "dependency_type") == "required" && !text_of(need, "project_id").empty()) out.needs.push_back(text_of(need, "project_id"));
    return out;
}

Release read_curseforge(const cJSON* json) {
    Release out;
    out.site = Site::curseforge;
    out.id = whole(number(json, "id"));
    out.project = whole(number(json, "modId"));
    out.version = text_of(json, "displayName");
    out.date = text_of(json, "fileDate");
    out.stable = number(json, "releaseType") == 1;
    out.file = text_of(json, "fileName");
    out.url = text_of(json, "downloadUrl"); // none if the author refuses the other launchers
    out.sha1 = sha1_of(child(json, "hashes"));
    const cJSON* need;
    cJSON_ArrayForEach(need, child(json, "dependencies"))
        if (number(need, "relationType") == 3) out.needs.push_back(whole(number(need, "modId")));
    return out;
}

std::string curseforge_loader(Kind kind, const Target& target) {
    if (kind != Kind::mod) return "";
    // Quilt also runs the mods of Fabric, which are far more numerous.
    const int number = target.loader == "forge" ? 1 : target.loader == "neoforge" ? 6 : 4;
    return "&modLoaderType=" + std::to_string(number);
}

// The newest that works in this instance, stable if there is one. False if the site did not answer.
bool find_release(Site site, Kind kind, const Target& target, const std::string& project, Release& out) {
    std::vector<Release> all;
    if (site == Site::modrinth) {
        const net::Reply reply = net::request("GET", std::string(kModrinth) + "/project/" + net::escaped(project) + "/version?include_changelog=false&loaders=" +
            net::escaped(quoted(loaders(kind, target))) + "&game_versions=" + net::escaped(quoted({target.game})));
        if (!reply.ok()) return reply.status == 404;
        const Json json = parse_json(reply.body);
        const cJSON* one;
        cJSON_ArrayForEach(one, json.get()) all.push_back(read_modrinth(one));
    } else {
        const net::Reply reply = curseforge("mods/" + net::escaped(project) + "/files?pageSize=50&gameVersion=" + net::escaped(target.game) + curseforge_loader(kind, target));
        if (!reply.ok()) return reply.status == 404;
        const Json json = parse_json(reply.body);
        const cJSON* one;
        cJSON_ArrayForEach(one, child(json.get(), "data")) all.push_back(read_curseforge(one));
    }
    for (const Release& one : all)
        if (out.id.empty() || (one.stable != out.stable ? one.stable : one.date > out.date)) out = one;
    return true;
}

// Title and picture of projects, which the releases do not have.
std::map<std::string, Project> describe(Site site, const std::vector<std::string>& ids) {
    std::map<std::string, Project> out;
    if (ids.empty()) return out;
    if (site == Site::modrinth) {
        const net::Reply reply = net::request("GET", std::string(kModrinth) + "/projects?ids=" + net::escaped(quoted(ids)));
        const Json json = parse_json(reply.body);
        const cJSON* one;
        if (reply.ok()) cJSON_ArrayForEach(one, json.get()) {
            Project& project = out[text_of(one, "id")];
            project.title = text_of(one, "title");
            project.icon = text_of(one, "icon_url");
        }
        return out;
    }
    for (const std::string& id : ids) {
        const net::Reply reply = curseforge("mods/" + net::escaped(id));
        const Json json = parse_json(reply.body);
        const cJSON* data = child(json.get(), "data");
        if (!reply.ok()) continue;
        out[id].title = text_of(data, "name");
        out[id].icon = text_of(child(data, "logo"), "thumbnailUrl");
    }
    return out;
}

// The files as they are on the disk.
std::vector<Item> list_files(Kind kind, const Target& target) {
    std::vector<Item> items;
    std::error_code error;
    for (fs::directory_iterator at(folder(kind, target), error); !error && at != fs::directory_iterator(); at.increment(error)) {
        Item item;
        item.file = at->path().filename().u8string();
        if (ends_with(item.file, kOff)) {
            item.enabled = false;
            item.file.resize(item.file.size() - (sizeof(kOff) - 1));
        }
        std::error_code ignored;
        const bool is_folder = at->is_directory(ignored);
        // A pack can be a folder.
        if (is_folder ? kind == Kind::mod || item.file[0] == '.' : !ends_with(item.file, info(kind).end)) continue;
        items.push_back(std::move(item));
    }
    return items;
}

fs::path place(Kind kind, const Target& target, const Item& item) {
    return folder(kind, target) / fs::u8path(item.file + (item.enabled ? "" : kOff));
}

std::string file_sha1(const fs::path& path) {
    std::string content;
    if (!storage::read(path.string(), content, 512 * 1024 * 1024)) return "";
    uint8_t digest[SHA1_DIGEST_LENGTH];
    sha1(reinterpret_cast<const uint8_t*>(content.data()), content.size(), digest);
    std::string out;
    for (const uint8_t byte : digest) {
        out += "0123456789abcdef"[byte >> 4];
        out += "0123456789abcdef"[byte & 15];
    }
    return out;
}

Item item_of(const Release& release, const Project& project) {
    Item item;
    item.file = release.file;
    item.title = project.title.empty() ? release.file : project.title;
    item.icon = project.icon;
    item.version = release.version;
    item.site = release.site;
    item.project = release.project;
    item.release = release.id;
    item.sha1 = release.sha1;
    item.date = release.date;
    item.stable = release.stable;
    item.needs = release.needs;
    return item;
}

// Files the player added alone, or with another launcher.
void identify_files(Kind kind, const Target& target, const std::vector<Item>& items) {
    std::map<std::string, std::string> files; // by hash
    for (const Item& item : items) {
        std::error_code ignored;
        if (!item.project.empty() || !item.sha1.empty() || !fs::is_regular_file(place(kind, target, item), ignored)) continue;
        const std::string hash = file_sha1(place(kind, target, item));
        if (!hash.empty()) files[hash] = item.file;
    }
    if (files.empty()) return;
    std::vector<std::string> hashes;
    for (const auto& one : files) hashes.push_back(one.first);
    const net::Reply reply = net::request("POST", std::string(kModrinth) + "/version_files", "", "{\"algorithm\":\"sha1\",\"hashes\":" + quoted(hashes) + "}");
    if (!reply.ok()) return;

    std::map<std::string, Release> found;
    std::vector<std::string> projects;
    const Json json = parse_json(reply.body);
    const cJSON* one;
    cJSON_ArrayForEach(one, json.get()) {
        if (!one->string || !files.count(one->string)) continue;
        Release release = read_modrinth(one);
        projects.push_back(release.project);
        found[one->string] = std::move(release);
    }
    const auto described = describe(Site::modrinth, projects);
    std::lock_guard<std::mutex> lock(g_index);
    Index index = read_index(target);
    for (const auto& [hash, file] : files) {
        Item item;
        const auto release = found.find(hash);
        if (release != found.end()) {
            const auto project = described.find(release->second.project);
            item = item_of(release->second, project == described.end() ? Project() : project->second);
        }
        item.sha1 = hash; // even without a site: no use asking again
        index[key_of(kind, file)] = item;
    }
    write_index(target, index);
}

} // namespace

bool find_sources(const std::vector<std::string>& hashes, std::map<std::string, Source>& out) {
    constexpr size_t kAtOnce = 100; // the answers are long
    for (size_t begin = 0; begin < hashes.size(); begin += kAtOnce) {
        const std::vector<std::string> some(hashes.begin() + begin, hashes.begin() + std::min(begin + kAtOnce, hashes.size()));
        const net::Reply reply = net::request("POST", std::string(kModrinth) + "/version_files", "", "{\"algorithm\":\"sha1\",\"hashes\":" + quoted(some) + "}");
        const Json json = parse_json(reply.body);
        if (!reply.ok() || !json) return false;
        const cJSON *one, *file;
        cJSON_ArrayForEach(one, json.get()) cJSON_ArrayForEach(file, child(one, "files")) {
            const cJSON* known = child(file, "hashes");
            if (one->string && text_of(known, "sha1") == one->string && starts_with(text_of(file, "url"), "https://cdn.modrinth.com/"))
                out[one->string] = {text_of(file, "url"), text_of(known, "sha512"), number(file, "size")};
        }
    }
    return true;
}

std::string hash_of(const std::string& path) { return file_sha1(fs::path(path)); }
std::string path_of(Kind kind, const Target& target, const Item& item) { return place(kind, target, item).string(); }

const char* folder_of(Kind kind) { return info(kind).folder; }

std::string make_folder(Kind kind, const Target& target) {
    std::error_code ignored;
    fs::create_directories(folder(kind, target), ignored);
    return folder(kind, target).string();
}

void remember(Kind kind, const Target& target, const std::vector<Item>& items) {
    std::lock_guard<std::mutex> lock(g_index);
    Index index = read_index(target);
    for (const Item& item : items) index[key_of(kind, item.file)] = item;
    write_index(target, index);
}

bool pack_releases(Site site, const std::string& project, std::vector<PackRelease>& out) {
    const bool modrinth = site == Site::modrinth;
    const net::Reply reply = modrinth ? net::request("GET", std::string(kModrinth) + "/project/" + net::escaped(project) + "/version?include_changelog=false")
                                      : curseforge("mods/" + net::escaped(project) + "/files?pageSize=50");
    const Json json = parse_json(reply.body);
    const cJSON* list = modrinth ? json.get() : child(json.get(), "data");
    if (!reply.ok() || !cJSON_IsArray(list)) return false;
    const cJSON* one;
    cJSON_ArrayForEach(one, list) {
        if (is_true(one, "isServerPack")) continue;
        const Release release = modrinth ? read_modrinth(one) : read_curseforge(one);
        PackRelease pack{release.id, release.version, "", "", release.url, release.file, release.sha1, release.date, release.stable};
        const cJSON* game; // CurseForge mixes the loaders with the versions
        cJSON_ArrayForEach(game, child(one, modrinth ? "game_versions" : "gameVersions"))
            if (cJSON_IsString(game) && game->valuestring[0] >= '0' && game->valuestring[0] <= '9') pack.game = game->valuestring;
        out.push_back(std::move(pack));
    }
    std::stable_sort(out.begin(), out.end(), [](const PackRelease& a, const PackRelease& b) { return a.date > b.date; });
    return true;
}

bool possible(Kind kind, const std::string& loader) { return kind == Kind::pack || loader != "vanilla"; }

bool available(Site site) {
    return site == Site::modrinth || curseforge("status").ok();
}

Details details(Site site, const std::string& project) {
    Details out;
    out.project.site = site;
    out.project.id = project;
    if (site == Site::curseforge) {
        const net::Reply reply = curseforge("mods/" + net::escaped(project));
        const Json json = parse_json(reply.body);
        const cJSON* data = child(json.get(), "data");
        out.ok = reply.ok() && data;
        out.project.title = text_of(data, "name");
        out.project.summary = text_of(data, "summary");
        out.project.author = text_of(cJSON_GetArrayItem(child(data, "authors"), 0), "name");
        out.project.icon = text_of(child(data, "logo"), "thumbnailUrl");
        out.project.downloads = number(data, "downloadCount");
        out.date = text_of(data, "dateModified");
        out.picture = text_of(cJSON_GetArrayItem(child(data, "screenshots"), 0), "thumbnailUrl");
        return out;
    }
    const std::string address = std::string(kModrinth) + "/project/" + net::escaped(project);
    const net::Reply reply = net::request("GET", address);
    const Json json = parse_json(reply.body);
    out.ok = reply.ok() && json;
    if (!out.ok) return out;
    out.project.title = text_of(json.get(), "title");
    out.project.summary = text_of(json.get(), "description");
    out.project.icon = text_of(json.get(), "icon_url");
    out.project.downloads = number(json.get(), "downloads");
    out.date = text_of(json.get(), "updated");
    out.license = text_of(child(json.get(), "license"), "name");
    if (out.license.empty()) out.license = text_of(child(json.get(), "license"), "id");
    const cJSON *picture, *chosen = cJSON_GetArrayItem(child(json.get(), "gallery"), 0);
    cJSON_ArrayForEach(picture, child(json.get(), "gallery")) if (is_true(picture, "featured")) chosen = picture;
    out.picture = text_of(chosen, "url");
    const net::Reply team = net::request("GET", address + "/members");
    const Json members = parse_json(team.body);
    for (int i = 0; team.ok() && i < std::min(cJSON_GetArraySize(members.get()), 3); ++i)
        out.project.author += (i ? ", " : "") + text_of(child(cJSON_GetArrayItem(members.get(), i), "user"), "username");
    return out;
}

std::string page_of(Site site, const std::string& project) {
    return (site == Site::curseforge ? "https://www.curseforge.com/projects/" : "https://modrinth.com/project/") + net::escaped(project);
}

Found search(Site site, Kind kind, const Target& target, const std::string& text, int offset) {
    Found found;
    if (site == Site::modrinth) {
        std::string facets = "[[\"project_type:" + std::string(info(kind).modrinth) + "\"]" + (target.game.empty() ? "" : "," + quoted({"versions:" + target.game}));
        if (kind == Kind::mod) {
            std::vector<std::string> any;
            for (const std::string& loader : loaders(kind, target)) any.push_back("categories:" + loader);
            facets += "," + quoted(any);
        }
        const net::Reply reply = net::request("GET", std::string(kModrinth) + "/search?limit=" + std::to_string(kPage) + "&offset=" + std::to_string(offset) +
            "&index=" + (text.empty() ? "downloads" : "relevance") + "&query=" + net::escaped(text) + "&facets=" + net::escaped(facets + "]"));
        const Json json = parse_json(reply.body);
        found.ok = reply.ok() && cJSON_IsArray(child(json.get(), "hits"));
        const cJSON* hit;
        cJSON_ArrayForEach(hit, child(json.get(), "hits"))
            found.projects.push_back({site, text_of(hit, "project_id"), text_of(hit, "title"), text_of(hit, "author"), text_of(hit, "description"),
                                      text_of(hit, "icon_url"), number(hit, "downloads")});
        found.more = offset + kPage < number(json.get(), "total_hits");
        return found;
    }
    const net::Reply reply = curseforge("mods/search?gameId=432&sortField=" + std::string(text.empty() ? "6" : "2") + "&sortOrder=desc&pageSize=" + std::to_string(kPage) +
        "&index=" + std::to_string(offset) + "&classId=" + std::to_string(info(kind).curseforge) + (target.game.empty() ? "" : "&gameVersion=" + net::escaped(target.game)) +
        curseforge_loader(kind, target) + "&searchFilter=" + net::escaped(text));
    const Json json = parse_json(reply.body);
    found.ok = reply.ok() && cJSON_IsArray(child(json.get(), "data"));
    const cJSON* hit;
    cJSON_ArrayForEach(hit, child(json.get(), "data"))
        found.projects.push_back({site, whole(number(hit, "id")), text_of(hit, "name"), text_of(cJSON_GetArrayItem(child(hit, "authors"), 0), "name"),
                                  text_of(hit, "summary"), text_of(child(hit, "logo"), "thumbnailUrl"), number(hit, "downloadCount")});
    found.more = offset + kPage < number(child(json.get(), "pagination"), "totalCount");
    return found;
}

std::vector<Item> installed(Kind kind, const Target& target, bool identify) {
    std::vector<Item> items;
    const auto load = [&] {
        std::lock_guard<std::mutex> lock(g_index);
        const Index index = read_index(target);
        items = list_files(kind, target);
        for (Item& item : items) {
            const auto known = index.find(key_of(kind, item.file));
            if (known != index.end()) {
                const Item file = item;
                item = known->second;
                item.file = file.file;
                item.enabled = file.enabled;
            }
            if (item.title.empty()) item.title = item.file;
        }
    };
    load();
    if (identify) {
        identify_files(kind, target, items);
        load();
    }
    const auto lower = [](std::string text) {
        for (char& c : text) if (c >= 'A' && c <= 'Z') c += 32;
        return text;
    };
    std::sort(items.begin(), items.end(), [&](const Item& a, const Item& b) { return lower(a.title) < lower(b.title); });
    return items;
}

Result install(Site site, Kind kind, const Target& target, const std::string& project) {
    // First, what is needed. A dependency already there stays as it is.
    std::vector<Release> releases;
    std::vector<std::string> wanted = {project};
    std::set<std::string> seen;
    for (const Item& item : installed(kind, target, false))
        if (item.site == site && item.project != project) seen.insert(item.project);
    const auto name_of = [&](const std::string& id) {
        const auto described = describe(site, {id});
        return described.empty() ? std::string("?") : described.begin()->second.title;
    };
    for (size_t i = 0; i < wanted.size(); ++i) {
        const std::string id = wanted[i]; // the list can move
        if (!seen.insert(id).second) continue;
        if (seen.size() > kMaxNeeds + 1000 || releases.size() > kMaxNeeds) return {"content.error.generic", ""};
        Release release;
        if (!find_release(site, kind, target, id, release)) return {"content.error.network", ""};
        if (release.id.empty()) return {i ? "content.error.need" : "content.error.version", name_of(id)};
        if (release.url.empty()) return {"content.error.refused", name_of(id)};
        if (!safe_name(release.file, kind) || !safe_url(release.url) || release.sha1.empty()) return {"content.error.generic", name_of(id)};
        release.project = id;
        for (const std::string& need : release.needs) wanted.push_back(need);
        releases.push_back(std::move(release));
    }

    // Then all the files, next to their place.
    const fs::path where = folder(kind, target);
    std::error_code error;
    fs::create_directories(where, error);
    std::vector<std::string> paths, ids;
    std::vector<download_job_t> jobs;
    for (const Release& one : releases) {
        paths.push_back((where / fs::u8path("." + one.file + ".part")).string());
        ids.push_back(one.project);
    }
    for (size_t i = 0; i < releases.size(); ++i) jobs.push_back({releases[i].url.c_str(), paths[i].c_str()});
    bool complete = download_files_parallel(jobs.data(), static_cast<int>(jobs.size()), 4) == static_cast<int>(jobs.size());
    for (size_t i = 0; complete && i < releases.size(); ++i) complete = sha1_file_matches(paths[i].c_str(), releases[i].sha1.c_str());
    const auto clean = [&] {
        for (const std::string& path : paths) fs::remove(path, error);
    };
    if (!complete) {
        clean();
        return {"content.error.network", ""};
    }
    const auto described = describe(site, ids);

    std::lock_guard<std::mutex> lock(g_index);
    Index index = read_index(target);
    const std::vector<Item> files = list_files(kind, target);
    // A file of the player with the same name is not ours to replace.
    for (const Release& one : releases) {
        const auto known = index.find(key_of(kind, one.file));
        const bool taken = std::any_of(files.begin(), files.end(), [&](const Item& file) { return file.file == one.file; });
        if (!taken || (known != index.end() && known->second.site == site && known->second.project == one.project)) continue;
        clean();
        return {"content.error.taken", one.file};
    }
    for (size_t i = 0; i < releases.size(); ++i) {
        const Release& one = releases[i];
        const auto project_info = described.find(one.project);
        Item item = item_of(one, project_info == described.end() ? Project() : project_info->second);
        std::vector<fs::path> old;
        for (const Item& file : files) {
            const auto known = index.find(key_of(kind, file.file));
            if (known == index.end() || known->second.site != site || known->second.project != one.project) continue;
            item.enabled = file.enabled; // an update does not turn it on
            old.push_back(place(kind, target, file));
        }
        const fs::path path = place(kind, target, item);
        fs::rename(paths[i], path, error);
        if (error) {
            clean();
            write_index(target, index);
            return {"content.error.write", item.title};
        }
        for (const fs::path& other : old) if (other != path) fs::remove(other, error);
        for (auto entry = index.begin(); entry != index.end();) {
            const bool same = starts_with(entry->first, std::string(info(kind).folder) + "/") && entry->second.site == site && entry->second.project == one.project;
            entry = same ? index.erase(entry) : std::next(entry);
        }
        index[key_of(kind, one.file)] = item;
    }
    if (!write_index(target, index)) return {"content.error.write", ""};
    return {"", "", static_cast<int>(releases.size())};
}

std::vector<std::string> outdated(Kind kind, const Target& target) {
    std::vector<std::string> files;
    const auto newer = [](const Item& item, const Release& release) {
        return !release.id.empty() && release.id != item.release && release.date > item.date && (release.stable || !item.stable);
    };
    std::map<std::string, Item> modrinth; // by hash: one question for all of them
    for (const Item& item : installed(kind, target, false)) {
        if (item.project.empty()) continue;
        if (item.site == Site::modrinth) {
            modrinth[item.sha1] = item;
            continue;
        }
        Release release;
        if (find_release(item.site, kind, target, item.project, release) && newer(item, release)) files.push_back(item.file);
    }
    if (modrinth.empty()) return files;
    std::vector<std::string> hashes;
    for (const auto& one : modrinth) hashes.push_back(one.first);
    const net::Reply reply = net::request("POST", std::string(kModrinth) + "/version_files/update", "",
        "{\"algorithm\":\"sha1\",\"hashes\":" + quoted(hashes) + ",\"loaders\":" + quoted(loaders(kind, target)) + ",\"game_versions\":" + quoted({target.game}) + "}");
    const Json json = parse_json(reply.body);
    const cJSON* one;
    if (reply.ok()) cJSON_ArrayForEach(one, json.get()) {
        const auto item = one->string ? modrinth.find(one->string) : modrinth.end();
        if (item == modrinth.end()) continue;
        Release release = read_modrinth(one);
        // The answer can be a beta that hides a newer stable release.
        if (!release.stable && item->second.stable) {
            release = Release();
            if (!find_release(Site::modrinth, kind, target, item->second.project, release)) continue;
        }
        if (newer(item->second, release)) files.push_back(item->second.file);
    }
    return files;
}

bool remove(Kind kind, const Target& target, const std::string& file) {
    std::lock_guard<std::mutex> lock(g_index);
    for (const Item& item : list_files(kind, target)) {
        if (item.file != file) continue;
        std::error_code error;
        fs::remove_all(place(kind, target, item), error);
        if (error) return false;
        Index index = read_index(target);
        index.erase(key_of(kind, file));
        return write_index(target, index);
    }
    return false;
}

bool enable(Kind kind, const Target& target, const std::string& file, bool enabled) {
    std::lock_guard<std::mutex> lock(g_index);
    for (Item item : list_files(kind, target)) {
        if (item.file != file || item.enabled == enabled) continue;
        const fs::path from = place(kind, target, item);
        item.enabled = enabled;
        std::error_code error;
        if (fs::exists(place(kind, target, item), error)) return false;
        fs::rename(from, place(kind, target, item), error);
        return !error;
    }
    return false;
}

} // namespace content
