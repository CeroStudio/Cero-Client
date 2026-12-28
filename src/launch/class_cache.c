#include "../../include/launch/class_cache.h"
#include "../../include/launch/jvm_args.h"
#include "../../include/utils/process.h"
#include "../../include/core/logger.h"
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

#define OLDEST_JAVA 17

static uint64_t mix(uint64_t hash, const void* data, size_t size) {
    const unsigned char* bytes = (const unsigned char*)data;
    for (size_t i = 0; i < size; i++) hash = (hash ^ bytes[i]) * 1099511628211ULL;
    return hash;
}

/* Changes with the jars: Java refuses a file made for others. */
static void make_key(char* out, size_t size, int java_major, const char* classpath) {
    uint64_t hash = mix(14695981039346656037ULL, &java_major, sizeof(java_major));
    const char* at = classpath;
    while (*at) {
        size_t length = strcspn(at, CP_SEP);
        char path[MAX_PATH_SIZE];
        struct stat info;
        hash = mix(hash, at, length);
        if (length < sizeof(path)) {
            memcpy(path, at, length);
            path[length] = '\0';
            if (stat(path, &info) == 0) {
                long long values[2] = { (long long)info.st_size, (long long)info.st_mtime };
                hash = mix(hash, values, sizeof(values));
            }
        }
        at += length;
        if (*at) at++;
    }
    snprintf(out, size, "%016llx", (unsigned long long)hash);
}

static int exists(const char* path) {
    struct stat info;
    return stat(path, &info) == 0 && info.st_size > 0;
}

void class_cache_prepare(ClassCache* cache, const char* client_dir, const char* version,
                         int java_major, const char* classpath) {
    memset(cache, 0, sizeof(*cache));
    if (java_major < OLDEST_JAVA) return;
    snprintf(cache->list, sizeof(cache->list), "%s/versions/%s/cero-java.lst", client_dir, version);
    snprintf(cache->archive, sizeof(cache->archive), "%s/versions/%s/cero-java.jsa", client_dir, version);
    snprintf(cache->stamp, sizeof(cache->stamp), "%s/versions/%s/cero-java.key", client_dir, version);
    make_key(cache->key, sizeof(cache->key), java_major, classpath);

    char saved[32] = "";
    FILE* f = fopen(cache->stamp, "r");
    if (f) {
        if (!fgets(saved, sizeof(saved), f)) saved[0] = '\0';
        fclose(f);
    }
    if (strcmp(saved, cache->key) == 0) {
        /* A key without a file means that Java could not make it: no use trying each time. */
        if (exists(cache->archive))
            snprintf(cache->option, sizeof(cache->option), "-XX:SharedArchiveFile=%s", cache->archive);
        return;
    }
    cache->classpath = strdup(classpath);
    cache->recording = 1;
    remove(cache->list);
    snprintf(cache->option, sizeof(cache->option), "-XX:DumpLoadedClassList=%s", cache->list);
}

static void make_archive(const ClassCache* cache, const char* java_exe, long ram_mb) {
    /* Another game may start and write its own list meanwhile. */
    char list[MAX_PATH_SIZE + 8], made[MAX_PATH_SIZE + 8];
    snprintf(list, sizeof(list), "%s.tmp", cache->list);
    snprintf(made, sizeof(made), "%s.tmp", cache->archive);
    remove(list);
    remove(made);
    if (rename(cache->list, list) != 0) return;

    char arg_list[MAX_PATH_SIZE + 64], arg_made[MAX_PATH_SIZE + 64], arg_ram[32];
    snprintf(arg_list, sizeof(arg_list), "-XX:SharedClassListFile=%s", list);
    snprintf(arg_made, sizeof(arg_made), "-XX:SharedArchiveFile=%s", made);
    snprintf(arg_ram, sizeof(arg_ram), "-Xmx%ldM", ram_mb > 0 ? ram_mb : 2048);
    const char* argv[] = { java_exe, "-Xshare:dump", arg_list, arg_made, arg_ram, "-XX:+UseG1GC",
                           "-XX:G1HeapRegionSize=8M", "-Xlog:disable", "-Xlog:all=error:stderr",
                           "-cp", cache->classpath, NULL };
    process_handle_t process = PROCESS_HANDLE_INVALID;
    int code = -1;
    if (process_spawn(java_exe, argv, &process) == 0) {
        code = process_wait(process);
        process_close(process);
    }
    remove(list);
    remove(cache->archive);
    int done = code == 0 && rename(made, cache->archive) == 0;
    if (!done) remove(made);

    FILE* f = fopen(cache->stamp, "w");
    if (f) {
        fputs(cache->key, f);
        fclose(f);
    }
    if (done) log_msg("success", "Java class cache ready: %s\n", cache->archive);
    else      log_msg("warn", "Java class cache not made (code %d)\n", code);
}

void class_cache_finish(ClassCache* cache, const char* java_exe, long ram_mb) {
    if (cache->recording && cache->classpath && exists(cache->list)) make_archive(cache, java_exe, ram_mb);
    cache->recording = 0;
    free(cache->classpath);
    cache->classpath = NULL;
}
