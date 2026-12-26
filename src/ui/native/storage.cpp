#include "storage.hpp"

#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <mutex>

extern "C" {
#include "../../../include/config/config.h"
#include "../../../include/net/ms_auth.h"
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
    return cJSON_IsBool(value) ? cJSON_IsTrue(value) : option == "reopenOnStop";
}

void reset_settings() { write(path("settings.json"), "{}"); }

std::string account_path() {
    char path[MAX_PATH_SIZE + 16];
    return build_account_path(path, sizeof(path)) ? path : "";
}

Account account() {
    std::string content;
    if (!read(account_path(), content)) return {};
    Json json = parse_json(content);
    return {text_of(json.get(), "name"), text_of(json.get(), "uuid")};
}

std::string token() {
    // Two renewals at the same time would cancel each other.
    static std::mutex mutex;
    std::lock_guard<std::mutex> lock(mutex);
    const std::string path = account_path();
    if (ms_auth_validate(path.c_str()) != 0 && ms_auth_refresh(path.c_str()) != 0) return "";
    std::string content;
    if (!read(path, content)) return "";
    return text_of(parse_json(content).get(), "mc_token");
}

std::string last_version() {
    char* value = config_get("lastVersion");
    if (!value) return "";
    Json json = parse_json(value);
    free(value);
    return cJSON_IsString(json.get()) ? json->valuestring : "";
}

void set_last_version(const std::string& version) {
    config_set("lastVersion", ("\"" + version + "\"").c_str());
}

} // namespace storage
