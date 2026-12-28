#include "../../include/config/settings.h"
#include "../../include/config/config.h"
#include "../../include/platform/paths.h"
#include "../../include/vendor/cJSON.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define MAX_FILE (64 * 1024)

static cJSON* load(void) {
    char path[MAX_PATH_SIZE + 32];
    if (!build_settings_path(path, sizeof(path))) return NULL;
    FILE* f = fopen(path, "rb");
    if (!f) return NULL;
    cJSON* json = NULL;
    char* text = malloc(MAX_FILE);
    if (text) {
        text[fread(text, 1, MAX_FILE - 1, f)] = '\0';
        json = cJSON_Parse(text);
        free(text);
    }
    fclose(f);
    return json;
}

long setting_number(const char* key, long fallback) {
    cJSON* json = load();
    const cJSON* item = cJSON_GetObjectItemCaseSensitive(json, key);
    long value = cJSON_IsNumber(item) && item->valuedouble >= 0 && item->valuedouble < 1e9 ? (long)item->valuedouble : fallback;
    cJSON_Delete(json);
    return value;
}

int setting_enabled(const char* key, int fallback) {
    cJSON* json = load();
    const cJSON* item = cJSON_GetObjectItemCaseSensitive(json, key);
    int value = cJSON_IsBool(item) ? cJSON_IsTrue(item) : fallback;
    cJSON_Delete(json);
    return value;
}

char* setting_text(const char* key) {
    cJSON* json = load();
    const cJSON* item = cJSON_GetObjectItemCaseSensitive(json, key);
    char* value = NULL;
    if (cJSON_IsString(item)) {
        size_t size = strlen(item->valuestring) + 1;
        value = malloc(size);
        if (value) memcpy(value, item->valuestring, size);
    }
    cJSON_Delete(json);
    return value;
}
