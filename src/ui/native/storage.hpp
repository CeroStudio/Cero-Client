// Files of the launcher: account, settings and pictures.
#pragma once

#include <memory>
#include <string>
#include <vector>

extern "C" {
#include "../../../include/vendor/cJSON.h"
}

struct JsonDelete {
    void operator()(cJSON* json) const { cJSON_Delete(json); }
};
using Json = std::unique_ptr<cJSON, JsonDelete>;

inline Json parse_json(const std::string& text) { return Json(cJSON_Parse(text.c_str())); }
std::string text_of(const cJSON* object, const char* key);
bool is_true(const cJSON* object, const char* key);
std::string print_json(const Json& json);

namespace storage {

// False if the file is absent or bigger than the limit.
bool read(const std::string& path, std::string& content, size_t limit = 1024 * 1024);
bool write(const std::string& path, const std::string& content);
// In the folder of the launcher.
std::string path(const char* name);

Json settings();
void set_setting(const char* key, cJSON* value);
// An option that is on or off, with its default value.
bool enabled(const std::string& option);
void reset_settings();

struct Account {
    std::string name, uuid;
    bool offline = false; // plays without the servers of Microsoft, so without friends nor skins
};
// The one in use. Without name, the player has to sign in.
Account account();
// The other ones, those of Microsoft first.
std::vector<Account> other_accounts();
std::string account_path();
// Token of the Minecraft account, renewed if needed. Can take time. Empty if the player must sign in again.
std::string token();

std::string last_version();
// Without CeroClient.
bool last_vanilla();
void set_last_played(const std::string& version, bool vanilla);

// Time spent in the games of the "Play" screen, in seconds. The instances keep their own.
struct PlayTime {
    long version = 0, total = 0;
};
PlayTime play_time(const std::string& version);
void add_play_time(const std::string& version, long seconds);

} // namespace storage
