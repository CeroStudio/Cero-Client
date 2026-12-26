#include "../../include/config/ram.h"
#include "../../include/config/config.h"
#include "../../include/platform/paths.h"
#include "../../include/utils/sysmem.h"
#include "../../include/vendor/cJSON.h"
#include <stdio.h>
#include <stdlib.h>

#define MIN_RAM_MB     512
#define DEFAULT_RAM_MB 2048

/* What the game can take: the system keeps 15 %, and at least 1 GB. */
long max_ram_mb(void) {
    long total_mb = sysmem_total_mb();
    if (total_mb <= 0) return 4096;
    long reserve = total_mb / 100 * 15;
    if (reserve < 1024) reserve = 1024;
    long max_mb = total_mb - reserve;
    return max_mb < MIN_RAM_MB ? MIN_RAM_MB : max_mb;
}

static long saved_ram_mb(void) {
    char path[MAX_PATH_SIZE + 32];
    if (!build_settings_path(path, sizeof(path))) return DEFAULT_RAM_MB;
    FILE* f = fopen(path, "rb");
    if (!f) return DEFAULT_RAM_MB;

    long ram_mb = DEFAULT_RAM_MB;
    char* text = malloc(64 * 1024);
    if (text) {
        text[fread(text, 1, 64 * 1024 - 1, f)] = '\0';
        cJSON* json = cJSON_Parse(text);
        cJSON* ram = cJSON_GetObjectItem(json, "ram");
        if (cJSON_IsNumber(ram) && ram->valuedouble > 0) ram_mb = (long)ram->valuedouble;
        cJSON_Delete(json);
        free(text);
    }
    fclose(f);
    return ram_mb;
}

long get_configured_ram_mb(void) {
    long ram_mb = saved_ram_mb();
    long max_mb = max_ram_mb();
    if (ram_mb < MIN_RAM_MB) return MIN_RAM_MB;
    return ram_mb > max_mb ? max_mb : ram_mb;
}
