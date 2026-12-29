#define CURL_STATICLIB

#ifdef _WIN32
  #include <winsock2.h>
  #include <ws2tcpip.h>
  #include <windows.h>
#endif

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <curl/curl.h>
#include <stdbool.h>
#include "../../include/net/download.h"
#include "../../include/core/logger.h"
#include "../../include/utils/file_utils.h"
#include "../../include/net/ca_bundle.h"
#include "../../include/config/settings.h"

#ifdef _WIN32
  static SRWLOCK g_rate_lock = SRWLOCK_INIT;
  #define RATE_LOCK()   AcquireSRWLockExclusive(&g_rate_lock)
  #define RATE_UNLOCK() ReleaseSRWLockExclusive(&g_rate_lock)
#else
  #include <pthread.h>
  #include <time.h>
  static pthread_mutex_t g_rate_lock = PTHREAD_MUTEX_INITIALIZER;
  #define RATE_LOCK()   pthread_mutex_lock(&g_rate_lock)
  #define RATE_UNLOCK() pthread_mutex_unlock(&g_rate_lock)
#endif

static double seconds_now(void) {
#ifdef _WIN32
    return (double)GetTickCount64() / 1000;
#else
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (double)t.tv_sec + (double)t.tv_nsec / 1e9;
#endif
}

static void wait_seconds(double seconds) {
#ifdef _WIN32
    Sleep((DWORD)(seconds * 1000));
#else
    struct timespec t = { (time_t)seconds, (long)((seconds - (double)(time_t)seconds) * 1e9) };
    nanosleep(&t, NULL);
#endif
}

/* Waits so that all the downloads together stay under the limit of the settings, which can change meanwhile. */
static void keep_rate(size_t bytes) {
    static double limit = 0, checked = -1, free_at = 0; /* bytes per second */
    RATE_LOCK();
    double now = seconds_now();
    if (checked < 0 || now - checked >= 1) {
        limit = (double)setting_number("downloadLimit", 0) * 1024 * 1024;
        checked = now;
    }
    double pause = 0;
    if (limit > 0) {
        if (free_at < now) free_at = now;
        pause = free_at - now;
        free_at += (double)bytes / limit;
    }
    RATE_UNLOCK();
    if (pause > 0.002) wait_seconds(pause);
}

size_t write_data(void *ptr, size_t size, size_t nmemb, FILE *stream) {
    keep_rate(size * nmemb);
    return fwrite(ptr, size, nmemb, stream);
}

static int replace_file(const char* from, const char* to) {
#ifdef _WIN32
    return MoveFileExA(from, to, MOVEFILE_REPLACE_EXISTING) != 0;
#else
    return rename(from, to) == 0;
#endif
}

/* Written beside, then put in place: without connection, the file of the last time stays. */
int download_file(const char* url, const char* path) {
    static unsigned count = 0;
    RATE_LOCK();
    const unsigned number = count++ % 64; /* the same file can be asked twice at the same time */
    RATE_UNLOCK();
    char part[4200];
    if (snprintf(part, sizeof(part), "%s.%u.part", path, number) >= (int)sizeof(part)) return 0;

    CURL *curl;
    FILE *fp;
    CURLcode res;
    bool success = false;

    ensure_parent_dirs(path);

    curl = curl_easy_init();
    if (curl) {
        const char* ca = ca_bundle_path();
        if (ca) curl_easy_setopt(curl, CURLOPT_CAINFO, ca);
        fp = fopen(part, "wb");
        if (fp) {
            curl_easy_setopt(curl, CURLOPT_URL, url);

            curl_easy_setopt(curl, CURLOPT_WRITEFUNCTION, write_data);

            curl_easy_setopt(curl, CURLOPT_WRITEDATA, fp);

            curl_easy_setopt(curl, CURLOPT_FOLLOWLOCATION, 1L);
            curl_easy_setopt(curl, CURLOPT_FAILONERROR, 1L);

            res = curl_easy_perform(curl);
            const bool written = fclose(fp) == 0;

            if (res == CURLE_OK && written && replace_file(part, path)) {
                log_msg("success", "Downloaded %s in %s\n", url, path);
                success = true;
            } else {
                log_msg("error", "Cannot download %s: %s\n", url, res == CURLE_OK ? "the file cannot be written" : curl_easy_strerror(res));
                remove(part);
            }
        }
        curl_easy_cleanup(curl);
    }
    return success;
}

typedef struct {
    const download_job_t* job;
    FILE* fp;
    CURL* easy;
    int ok;
} dl_slot_t;

static size_t write_cb(void* ptr, size_t sz, size_t nm, void* ud) {
    keep_rate(sz * nm);
    return fwrite(ptr, sz, nm, (FILE*)ud);
}

static int start_job(CURLM* multi, dl_slot_t* slot, const download_job_t* job) {
    ensure_parent_dirs(job->path);
    FILE* fp = fopen(job->path, "wb");
    if (!fp) { log_msg("error", "fopen failed: %s\n", job->path); return 0; }

    CURL* e = curl_easy_init();
    const char* ca = ca_bundle_path();
    if (ca) curl_easy_setopt(e, CURLOPT_CAINFO, ca);
    curl_easy_setopt(e, CURLOPT_URL, job->url);
    curl_easy_setopt(e, CURLOPT_WRITEFUNCTION, write_cb);
    curl_easy_setopt(e, CURLOPT_WRITEDATA, fp);
    curl_easy_setopt(e, CURLOPT_FOLLOWLOCATION, 1L);
    curl_easy_setopt(e, CURLOPT_PRIVATE, slot);
    curl_easy_setopt(e, CURLOPT_NOSIGNAL, 1L);
    curl_easy_setopt(e, CURLOPT_CONNECTTIMEOUT, 15L);

    slot->job = job;
    slot->fp = fp;
    slot->easy = e;
    slot->ok = 0;

    curl_multi_add_handle(multi, e);
    return 1;
}

int download_files_parallel(const download_job_t* jobs, int count, int max_parallel) {
    if (count <= 0) return 0;
    if (max_parallel <= 0) max_parallel = 8;
    long chosen = setting_number("downloadCount", 0);
    if (chosen > 0 && chosen < max_parallel) max_parallel = (int)chosen;
    if (max_parallel > count) max_parallel = count;

    CURLM* multi = curl_multi_init();
    curl_multi_setopt(multi, CURLMOPT_MAX_TOTAL_CONNECTIONS, (long)max_parallel);

    int next = 0, running = 0, done = 0, success = 0;

    while (next < count && running < max_parallel) {
        dl_slot_t* slot = calloc(1, sizeof(*slot));
        if (start_job(multi, slot, &jobs[next])) running++;
        else free(slot);
        next++;
    }

    int still_running = 0;
    curl_multi_perform(multi, &still_running);

    while (running > 0) {
        int numfds;
        curl_multi_poll(multi, NULL, 0, 1000, &numfds);
        curl_multi_perform(multi, &still_running);

        CURLMsg* msg;
        int msgs_left;
        while ((msg = curl_multi_info_read(multi, &msgs_left))) {
            if (msg->msg != CURLMSG_DONE) continue;

            CURL* e = msg->easy_handle;
            dl_slot_t* slot = NULL;
            curl_easy_getinfo(e, CURLINFO_PRIVATE, &slot);

            long code = 0;
            curl_easy_getinfo(e, CURLINFO_RESPONSE_CODE, &code);

            fclose(slot->fp);

            if (msg->data.result == CURLE_OK && (code == 200 || code == 0)) {
                slot->ok = 1;
                success++;
            } else {
                log_msg("error", "Failed %s (curl=%d http=%ld)\n",
                        slot->job->url, msg->data.result, code);
                remove(slot->job->path);
            }

            curl_multi_remove_handle(multi, e);
            curl_easy_cleanup(e);
            free(slot);
            running--;
            done++;

            if (next < count) {
                dl_slot_t* ns = calloc(1, sizeof(*ns));
                if (start_job(multi, ns, &jobs[next])) running++;
                else free(ns);
                next++;
            }

            if (done % 10 == 0 || done == count)
                log_msg("info", "Download progress: %d/%d\n", done, count);
        }
    }

    curl_multi_cleanup(multi);
    return success;
}
