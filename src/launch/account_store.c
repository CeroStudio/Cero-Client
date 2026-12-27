#include "../../include/platform/platform_defines.h"
#include "../../include/launch/account_store.h"
#include "../../include/launch/mc_json.h"
#include "../../include/net/ms_auth.h"
#include "../../include/platform/keyring.h"
#include "../../include/core/logger.h"

#ifdef _WIN32
  #include <windows.h>
  #include <wincrypt.h>
#else
  #include <fcntl.h>
  #include <sys/stat.h>
  #include <unistd.h>
#endif

#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

static pthread_mutex_t state_lock = PTHREAD_MUTEX_INITIALIZER; /* never held while waiting for something */
static pthread_mutex_t renewal_lock = PTHREAD_MUTEX_INITIALIZER;
static unsigned generation = 0;
static cJSON* cached = NULL; /* the keyring is not asked for each request */

unsigned account_generation(void) {
    pthread_mutex_lock(&state_lock);
    const unsigned now = generation;
    pthread_mutex_unlock(&state_lock);
    return now;
}

static const char* text(const cJSON* json, const char* key) {
    const cJSON* item = cJSON_GetObjectItemCaseSensitive(json, key);
    return cJSON_IsString(item) ? item->valuestring : NULL;
}

/* Keeps a copy, unless the player signed out in the meantime. */
static int keep(const cJSON* account, unsigned from) {
    pthread_mutex_lock(&state_lock);
    const int current = from == generation;
    if (current) {
        cJSON_Delete(cached);
        cached = cJSON_Duplicate(account, 1);
    }
    pthread_mutex_unlock(&state_lock);
    return current;
}

/* Written beside, then put in place at once: a stop in the middle does not lose the account. */
static int write_private(const char* path, const char* content) {
    char tmp[4096];
    if (snprintf(tmp, sizeof(tmp), "%s.tmp", path) >= (int)sizeof(tmp)) return 0;
    const size_t size = strlen(content);
#ifdef _WIN32
    FILE* file = fopen(tmp, "wb");
    if (!file) return 0;
    int ok = fwrite(content, 1, size, file) == size;
    ok = fclose(file) == 0 && ok;
    ok = ok && MoveFileExA(tmp, path, MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH);
#else
    unlink(tmp);
    const int fd = open(tmp, O_WRONLY | O_CREAT | O_EXCL, 0600);
    if (fd < 0) return 0;
    size_t done = 0;
    while (done < size) {
        const ssize_t count = write(fd, content + done, size - done);
        if (count <= 0) break;
        done += (size_t)count;
    }
    int ok = done == size && fsync(fd) == 0;
    ok = close(fd) == 0 && ok;
    ok = ok && rename(tmp, path) == 0;
#endif
    if (!ok) remove(tmp);
    return ok;
}

#ifdef _WIN32

static char* protect(const char* secret) {
    DATA_BLOB in = {(DWORD)strlen(secret), (BYTE*)secret}, out = {0, NULL};
    if (!CryptProtectData(&in, L"CeroClient", NULL, NULL, NULL, CRYPTPROTECT_UI_FORBIDDEN, &out)) return NULL;
    DWORD size = 0;
    char* encoded = NULL;
    const DWORD format = CRYPT_STRING_BASE64 | CRYPT_STRING_NOCRLF;
    if (CryptBinaryToStringA(out.pbData, out.cbData, format, NULL, &size) && (encoded = malloc(size))
        && !CryptBinaryToStringA(out.pbData, out.cbData, format, encoded, &size)) {
        free(encoded);
        encoded = NULL;
    }
    LocalFree(out.pbData);
    return encoded;
}

static char* unprotect(const char* encoded) {
    DATA_BLOB in = {0, NULL}, out = {0, NULL};
    if (!CryptStringToBinaryA(encoded, 0, CRYPT_STRING_BASE64, NULL, &in.cbData, NULL, NULL)) return NULL;
    char* secret = NULL;
    in.pbData = malloc(in.cbData);
    if (in.pbData && CryptStringToBinaryA(encoded, 0, CRYPT_STRING_BASE64, in.pbData, &in.cbData, NULL, NULL)
        && CryptUnprotectData(&in, NULL, NULL, NULL, NULL, CRYPTPROTECT_UI_FORBIDDEN, &out)) {
        secret = malloc((size_t)out.cbData + 1);
        if (secret) {
            memcpy(secret, out.pbData, out.cbData);
            secret[out.cbData] = '\0';
        }
        SecureZeroMemory(out.pbData, out.cbData);
        LocalFree(out.pbData);
    }
    free(in.pbData);
    return secret;
}

#endif

/* Adds to the file what finds the secret again. Returns 0 if the system cannot protect it. */
static int hide_secret(cJSON* file, const char* secret) {
#ifdef _WIN32
    char* encoded = protect(secret);
    char* back = encoded ? unprotect(encoded) : NULL;
    const int ok = back && strcmp(back, secret) == 0;
    if (ok) {
        cJSON_AddStringToObject(file, "store", "dpapi");
        cJSON_AddStringToObject(file, "secret", encoded);
    }
    free(back);
    free(encoded);
    return ok;
#else
    /* Read again: the old file is about to lose its tokens. */
    char* back = keyring_store(secret) ? keyring_load() : NULL;
    const int ok = back && strcmp(back, secret) == 0;
    if (ok) cJSON_AddStringToObject(file, "store", "keyring");
    free(back);
    return ok;
#endif
}

static char* find_secret(const cJSON* file) {
    const char* store = text(file, "store");
#ifdef _WIN32
    const char* encoded = text(file, "secret");
    return store && encoded && strcmp(store, "dpapi") == 0 ? unprotect(encoded) : NULL;
#else
    return store && strcmp(store, "keyring") == 0 ? keyring_load() : NULL;
#endif
}

/* account has everything. Returns 0 if it could not be written. */
static int write_account(const char* path, const cJSON* account, unsigned from) {
    cJSON* secret = cJSON_CreateObject();
    cJSON_AddStringToObject(secret, "mc_token", text(account, "mc_token"));
    cJSON_AddStringToObject(secret, "ms_refresh", text(account, "ms_refresh"));
    char* hidden = cJSON_PrintUnformatted(secret);
    cJSON_Delete(secret);

    cJSON* file = cJSON_Duplicate(account, 1);
    if (hidden && hide_secret(file, hidden)) {
        cJSON_DeleteItemFromObjectCaseSensitive(file, "mc_token");
        cJSON_DeleteItemFromObjectCaseSensitive(file, "ms_refresh");
    }
    cJSON_free(hidden);
    char* content = cJSON_Print(file);
    const int in_keyring = text(file, "store") != NULL;
    cJSON_Delete(file);

    /* With the lock: signing out at this moment must win. */
    pthread_mutex_lock(&state_lock);
    const int current = from == generation;
    const int ok = current && content && write_private(path, content);
    pthread_mutex_unlock(&state_lock);
    cJSON_free(content);
    if (!current && in_keyring) keyring_clear();
    if (current && !ok) log_msg("error", "The account cannot be written in %s\n", path);
    return ok;
}

cJSON* account_load(const char* path) {
    pthread_mutex_lock(&state_lock);
    const unsigned from = generation;
    cJSON* account = cached ? cJSON_Duplicate(cached, 1) : NULL;
    pthread_mutex_unlock(&state_lock);
    if (account) return account;

    char* content = read_file(path);
    account = content ? cJSON_Parse(content) : NULL;
    free(content);
    if (!account) return NULL;

    const int plain = text(account, "store") == NULL;
    if (!plain) {
        char* hidden = find_secret(account);
        cJSON* secret = hidden ? cJSON_Parse(hidden) : NULL;
        free(hidden);
        cJSON_DeleteItemFromObjectCaseSensitive(account, "store");
        cJSON_DeleteItemFromObjectCaseSensitive(account, "secret");
        if (text(secret, "mc_token") && text(secret, "ms_refresh")) {
            cJSON_AddStringToObject(account, "mc_token", text(secret, "mc_token"));
            cJSON_AddStringToObject(account, "ms_refresh", text(secret, "ms_refresh"));
        } else {
            log_msg("warn", "The tokens of the account cannot be read: the keyring is closed or changed\n");
        }
        cJSON_Delete(secret);
    }
    if (!text(account, "mc_token") || !text(account, "ms_refresh")) {
        cJSON_Delete(account);
        return NULL;
    }
    /* A file of an older version, or a keyring that did not exist the last time. */
    if (plain) write_account(path, account, from);
    if (!keep(account, from)) {
        cJSON_Delete(account);
        return NULL;
    }
    return account;
}

int account_save(const char* path, unsigned from, const char* uuid, const char* name,
                 const char* mc_token, const char* ms_refresh) {
    cJSON* account = cJSON_CreateObject();
    cJSON_AddStringToObject(account, "uuid", uuid);
    cJSON_AddStringToObject(account, "name", name);
    cJSON_AddStringToObject(account, "mc_token", mc_token);
    cJSON_AddStringToObject(account, "ms_refresh", ms_refresh);
    cJSON_AddNumberToObject(account, "saved_at", (double)time(NULL));
    /* Kept even if the disk is full: this session can go on. */
    const int current = keep(account, from);
    const int ok = current && write_account(path, account, from);
    cJSON_Delete(account);
    return ok ? 0 : -1;
}

void account_remove(const char* path) {
    pthread_mutex_lock(&state_lock);
    generation++;
    cJSON_Delete(cached);
    cached = NULL;
    remove(path);
    pthread_mutex_unlock(&state_lock);
}

void account_forget_secret(void) {
    /* Not if another account was saved since. */
    pthread_mutex_lock(&state_lock);
    const int replaced = cached != NULL;
    pthread_mutex_unlock(&state_lock);
    if (!replaced) keyring_clear();
}

char* account_token(const char* path) {
    char* token = NULL;
    /* Two renewals at the same time would cancel each other. */
    pthread_mutex_lock(&renewal_lock);
    if (ms_auth_validate(path) == 0 || ms_auth_refresh(path) == 0) {
        cJSON* account = account_load(path);
        const char* found = text(account, "mc_token");
        if (found) token = strdup(found);
        cJSON_Delete(account);
    }
    pthread_mutex_unlock(&renewal_lock);
    return token;
}
