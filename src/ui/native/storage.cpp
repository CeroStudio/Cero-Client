#include "storage.hpp"

#include <algorithm>
#include <cstdio>
#include <mutex>
#include <cstdlib>
#include <filesystem>
#include <set>

extern "C" {
#include "../../../include/config/config.h"
#include "../../../include/launch/account_store.h"
#include "../../../include/platform/paths.h"
#include "../../../include/platform/platform_defines.h"
}

std::string text_of(const cJSON* object, const char* key) {
    const cJSON* item = cJSON_GetObjectItemCaseSensitive(object, key);
    return cJSON_IsString(item) ? item->valuestring : "";
}

bool is_true(const cJSON* object, const char* key) {
    return cJSON_IsTrue(cJSON_GetObjectItemCaseSensitive(object, key));
}

std::string print_json(const Json& json) {
    char* text = cJSON_PrintUnformatted(json.get());
    const std::string out = text ? text : "";
    cJSON_free(text);
    return out;
}

namespace storage {
namespace {

struct Close {
    void operator()(FILE* file) const { fclose(file); }
};
using File = std::unique_ptr<FILE, Close>;

// The same defaults as where the C code reads them.
const std::set<std::string> kOnByDefault = {"reopenOnStop", "notifications", "discord", "discordDetails", "discordTime", "discordPlayer"};

} // namespace

bool read(const std::string& path, std::string& content, size_t limit) {
    File file(fopen(path.c_str(), "rb"));
    if (!file) return false;
    content.clear();
    char buffer[16384];
    while (size_t count = fread(buffer, 1, sizeof(buffer), file.get())) {
        content.append(buffer, count);
        if (content.size() > limit) return false;
    }
    return !ferror(file.get());
}

bool write(const std::string& path, const std::string& content) {
    // Replaced at once: another thread can be reading it, and a stop in the middle must not lose it.
    const std::string tmp = path + ".tmp";
    FILE* file = fopen(tmp.c_str(), "wb");
    if (!file) return false;
    const bool written = fwrite(content.data(), 1, content.size(), file) == content.size();
    std::error_code error;
    if (fclose(file) == 0 && written) std::filesystem::rename(tmp, path, error);
    if (written && !error) return true;
    remove(tmp.c_str());
    return false;
}

std::string path(const char* name) {
    return std::string(client_path) + PATH_SEP + name;
}

Json settings() {
    std::string content;
    Json json = read(path("settings.json"), content) ? parse_json(content) : nullptr;
    return cJSON_IsObject(json.get()) ? std::move(json) : Json(cJSON_CreateObject());
}

void set_setting(const char* key, cJSON* value) {
    Json json = settings();
    cJSON_DeleteItemFromObjectCaseSensitive(json.get(), key);
    cJSON_AddItemToObject(json.get(), key, value);
    const std::string text = print_json(json);
    if (!text.empty()) write(path("settings.json"), text);
}

bool enabled(const std::string& option) {
    const Json json = settings();
    const cJSON* value = cJSON_GetObjectItemCaseSensitive(json.get(), option.c_str());
    return cJSON_IsBool(value) ? cJSON_IsTrue(value) : kOnByDefault.count(option) > 0;
}

void reset_settings() { write(path("settings.json"), "{}"); }

std::string account_path() {
    char path[MAX_PATH_SIZE + 16];
    return build_account_path(path, sizeof(path)) ? path : "";
}

namespace {

Json account_file() {
    std::string content;
    return read(account_path(), content) ? parse_json(content) : nullptr;
}

Account read_account(const cJSON* json) { return {text_of(json, "name"), text_of(json, "uuid"), is_true(json, "offline")}; }

} // namespace

Account account() { return read_account(account_file().get()); }

std::vector<Account> other_accounts() {
    std::vector<Account> out;
    const Json file = account_file();
    const cJSON* one;
    cJSON_ArrayForEach(one, cJSON_GetObjectItemCaseSensitive(file.get(), "others")) {
        Account account = read_account(one);
        if (!account.name.empty() && !account.uuid.empty()) out.push_back(std::move(account));
    }
    std::sort(out.begin(), out.end(), [](const Account& a, const Account& b) { return a.offline != b.offline ? b.offline : a.name < b.name; });
    return out;
}

std::string token() {
    char* found = account_token(account_path().c_str());
    const std::string token = found ? found : "";
    free(found);
    return token;
}

namespace {

std::string saved(const char* key) {
    char* value = config_get(key);
    if (!value) return "";
    Json json = parse_json(value);
    free(value);
    return cJSON_IsString(json.get()) ? json->valuestring : "";
}

} // namespace

std::string last_version() { return saved("lastVersion"); }
bool last_vanilla() { return saved("lastLoader") == "vanilla"; }

void set_last_played(const std::string& version, bool vanilla) {
    config_set("lastVersion", ("\"" + version + "\"").c_str());
    config_set("lastLoader", vanilla ? "\"vanilla\"" : "\"cero\"");
}

namespace {

std::mutex g_play_time; // a game that runs adds to it while the player looks at another version

Json play_times() {
    std::string content;
    Json json = read(path("playtime.json"), content) ? parse_json(content) : nullptr;
    return cJSON_IsObject(json.get()) ? std::move(json) : Json(cJSON_CreateObject());
}

} // namespace

PlayTime play_time(const std::string& version) {
    const std::lock_guard<std::mutex> lock(g_play_time);
    const Json json = play_times();
    PlayTime time;
    const cJSON* item;
    cJSON_ArrayForEach(item, json.get()) {
        if (!cJSON_IsNumber(item)) continue;
        time.total += static_cast<long>(item->valuedouble);
        if (version == item->string) time.version = static_cast<long>(item->valuedouble);
    }
    return time;
}

void add_play_time(const std::string& version, long seconds) {
    const std::lock_guard<std::mutex> lock(g_play_time);
    Json json = play_times();
    const cJSON* before = cJSON_GetObjectItemCaseSensitive(json.get(), version.c_str());
    const double total = (cJSON_IsNumber(before) ? before->valuedouble : 0) + static_cast<double>(seconds);
    cJSON_DeleteItemFromObjectCaseSensitive(json.get(), version.c_str());
    cJSON_AddNumberToObject(json.get(), version.c_str(), total);
    const std::string text = print_json(json);
    if (!text.empty()) write(path("playtime.json"), text);
}

} // namespace storage
