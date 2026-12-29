#include "../../include/platform/platform_defines.h"
#include "../../include/launch/account_store.h"
#include "../../include/launch/mc_json.h"
#include "../../include/crypto/md5.h"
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

/* Held during everything here, even while the keyring answers: never call this on the main thread. */
static pthread_mutex_t store_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_mutex_t renewal_lock = PTHREAD_MUTEX_INITIALIZER;

/* What was read, once: the keyring is not asked for each request. */
static struct {
    cJSON* list;     /* every account, with its tokens */
    char active[64]; /* uuid, empty if the player has to sign in */
    int in_keyring;
    cJSON* closed;   /* the file, when its tokens cannot be read now: they must not be lost */
} known;

static const char* text(const cJSON* json, const char* key) {
    const cJSON* item = cJSON_GetObjectItemCaseSensitive(json, key);
    return cJSON_IsString(item) ? item->valuestring : NULL;
}

static int is_offline(const cJSON* account) {
    return cJSON_IsTrue(cJSON_GetObjectItemCaseSensitive(account, "offline"));
}

static int has_tokens(const cJSON* account) {
    return text(account, "mc_token") && text(account, "ms_refresh");
}

static cJSON* find_account(const char* uuid) {
    cJSON* account;
    cJSON_ArrayForEach(account, known.list) {
        const char* id = text(account, "uuid");
        if (id && strcmp(id, uuid) == 0) return account;
    }
    return NULL;
}

static cJSON* active_account(void) {
    return known.active[0] ? find_account(known.active) : NULL;
}

/* The offline accounts are for someone who has the game. */
static const cJSON* first_microsoft(void) {
    const cJSON* account;
    cJSON_ArrayForEach(account, known.list) if (!is_offline(account)) return account;
    return NULL;
}

static void set_active(const cJSON* account) {
    const char* uuid = account ? text(account, "uuid") : NULL;
    snprintf(known.active, sizeof(known.active), "%s", uuid ? uuid : "");
}

static void set_tokens(cJSON* account, const char* mc_token, const char* ms_refresh) {
    cJSON_DeleteItemFromObjectCaseSensitive(account, "mc_token");
    cJSON_DeleteItemFromObjectCaseSensitive(account, "ms_refresh");
    if (!mc_token || !ms_refresh) return;
    cJSON_AddStringToObject(account, "mc_token", mc_token);
    cJSON_AddStringToObject(account, "ms_refresh", ms_refresh);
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

/* The active account is at the first level, like when there was only one. */
static cJSON* make_file(void) {
    cJSON* active = active_account();
    cJSON* file = active ? cJSON_Duplicate(active, 1) : cJSON_CreateObject();
    cJSON* others = cJSON_CreateArray();
    const cJSON* account;
    cJSON_ArrayForEach(account, known.list) if (account != active) cJSON_AddItemToArray(others, cJSON_Duplicate(account, 1));
    if (cJSON_GetArraySize(others)) cJSON_AddItemToObject(file, "others", others);
    else cJSON_Delete(others);
    return file;
}

/* The tokens of every account, or NULL if there are none. To free with cJSON_free. */
static char* make_secret(void) {
    cJSON* secret = cJSON_CreateObject();
    cJSON* others = cJSON_AddObjectToObject(secret, "others");
    const cJSON* active = active_account();
    const cJSON* account;
    int count = 0;
    cJSON_ArrayForEach(account, known.list) {
        if (!has_tokens(account)) continue;
        cJSON* place = secret;
        if (account == active) cJSON_AddStringToObject(secret, "uuid", text(account, "uuid"));
        else place = cJSON_AddObjectToObject(others, text(account, "uuid"));
        cJSON_AddStringToObject(place, "mc_token", text(account, "mc_token"));
        cJSON_AddStringToObject(place, "ms_refresh", text(account, "ms_refresh"));
        count++;
    }
    char* out = count ? cJSON_PrintUnformatted(secret) : NULL;
    cJSON_Delete(secret);
    return out;
}

static void keep_field(cJSON* file, const char* key) {
    const char* value = text(known.closed, key);
    if (value) cJSON_AddStringToObject(file, key, value);
}

/* Returns 0 if it could not be written. */
static int write_accounts(const char* path) {
    if (cJSON_GetArraySize(known.list) == 0) {
        remove(path);
        if (known.in_keyring) keyring_clear();
        known.in_keyring = 0;
        return 1;
    }
    cJSON* file = make_file();
    int hidden = 0;
    if (known.closed) {
        /* The tokens stay where they are. */
        keep_field(file, "store");
        keep_field(file, "secret");
        hidden = known.in_keyring;
    } else {
        char* secret = make_secret();
        if (secret && hide_secret(file, secret)) {
            hidden = strcmp(text(file, "store"), "keyring") == 0;
            cJSON* other;
            set_tokens(file, NULL, NULL);
            cJSON_ArrayForEach(other, cJSON_GetObjectItemCaseSensitive(file, "others")) set_tokens(other, NULL, NULL);
        }
        cJSON_free(secret);
    }
    char* content = cJSON_Print(file);
    cJSON_Delete(file);
    const int ok = content && write_private(path, content);
    cJSON_free(content);
    if (ok && known.in_keyring && !hidden) keyring_clear();
    if (ok) known.in_keyring = hidden;
    else log_msg("error", "The accounts cannot be written in %s\n", path);
    return ok;
}

/* The secret of an older version does not say whose it is: the active account. */
static void read_secret(const cJSON* secret) {
    const char* uuid = text(secret, "uuid");
    cJSON* account = find_account(uuid ? uuid : known.active);
    if (account && has_tokens(secret)) set_tokens(account, text(secret, "mc_token"), text(secret, "ms_refresh"));
    const cJSON* other;
    cJSON_ArrayForEach(other, cJSON_GetObjectItemCaseSensitive(secret, "others")) {
        account = find_account(other->string);
        if (account && has_tokens(other)) set_tokens(account, text(other, "mc_token"), text(other, "ms_refresh"));
    }
}

static void read_accounts(const char* path) {
    if (known.list && !known.closed) return;
    cJSON_Delete(known.list);
    cJSON_Delete(known.closed);
    known.list = cJSON_CreateArray();
    known.closed = NULL;
    known.active[0] = '\0';
    known.in_keyring = 0;

    char* content = read_file(path);
    cJSON* file = content ? cJSON_Parse(content) : NULL;
    free(content);
    if (!cJSON_IsObject(file)) {
        cJSON_Delete(file);
        return;
    }
    cJSON* others = cJSON_DetachItemFromObjectCaseSensitive(file, "others");
    cJSON* other;
    if (text(file, "uuid") && text(file, "name")) {
        cJSON* account = cJSON_Duplicate(file, 1);
        cJSON_DeleteItemFromObjectCaseSensitive(account, "store");
        cJSON_DeleteItemFromObjectCaseSensitive(account, "secret");
        cJSON_AddItemToArray(known.list, account);
        set_active(account);
    }
    cJSON_ArrayForEach(other, others) {
        if (text(other, "uuid") && text(other, "name") && !find_account(text(other, "uuid"))) cJSON_AddItemToArray(known.list, cJSON_Duplicate(other, 1));
    }
    cJSON_Delete(others);

    const char* store = text(file, "store");
    if (store) {
        known.in_keyring = strcmp(store, "keyring") == 0;
        char* hidden = find_secret(file);
        cJSON* secret = hidden ? cJSON_Parse(hidden) : NULL;
        free(hidden);
        if (secret) {
            read_secret(secret);
        } else {
            log_msg("warn", "The tokens of the accounts cannot be read: the keyring is closed or changed\n");
            known.closed = cJSON_Duplicate(file, 1);
        }
        cJSON_Delete(secret);
    } else {
        /* A file of an older version, or a keyring that did not exist the last time. */
        const cJSON* account;
        int plain = 0;
        cJSON_ArrayForEach(account, known.list) plain |= has_tokens(account);
        if (plain) write_accounts(path);
    }
    cJSON_Delete(file);
}

cJSON* account_load(const char* path) {
    pthread_mutex_lock(&store_lock);
    read_accounts(path);
    const cJSON* active = active_account();
    cJSON* account = active && has_tokens(active) ? cJSON_Duplicate(active, 1) : NULL;
    pthread_mutex_unlock(&store_lock);
    return account;
}

static cJSON* make_account(const char* uuid, const char* name) {
    cJSON* account = cJSON_CreateObject();
    cJSON_AddStringToObject(account, "uuid", uuid);
    cJSON_AddStringToObject(account, "name", name);
    cJSON_AddNumberToObject(account, "saved_at", (double)time(NULL));
    return account;
}

static void put_account(cJSON* account) {
    cJSON* old = find_account(text(account, "uuid"));
    if (old) cJSON_ReplaceItemViaPointer(known.list, old, account);
    else cJSON_AddItemToArray(known.list, account);
}

static int save(const char* path, const char* uuid, const char* name, const char* mc_token, const char* ms_refresh, int renewal) {
    pthread_mutex_lock(&store_lock);
    read_accounts(path);
    int ok = 0;
    if (!renewal || find_account(uuid)) {
        cJSON* account = make_account(uuid, name);
        set_tokens(account, mc_token, ms_refresh);
        put_account(account);
        if (!renewal) set_active(account);
        /* The new tokens replace those that could not be read. */
        cJSON_Delete(known.closed);
        known.closed = NULL;
        /* Kept in memory even if the disk is full: this session can go on. */
        ok = write_accounts(path);
    }
    pthread_mutex_unlock(&store_lock);
    return ok ? 0 : -1;
}

int account_save(const char* path, const char* uuid, const char* name, const char* mc_token, const char* ms_refresh) {
    return save(path, uuid, name, mc_token, ms_refresh, 0);
}

int account_renew(const char* path, const char* uuid, const char* name, const char* mc_token, const char* ms_refresh) {
    return save(path, uuid, name, mc_token, ms_refresh, 1);
}

int account_valid_name(const char* name) {
    const size_t size = strlen(name);
    return size >= 3 && size <= 16
        && strspn(name, "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_") == size;
}

/* The same as the game and the servers in offline mode. */
void account_offline_uuid(const char* name, char out[33]) {
    char written[64];
    uint8_t digest[MD5_DIGEST_LENGTH];
    const int size = snprintf(written, sizeof(written), "OfflinePlayer:%s", name);
    md5((const uint8_t*)written, size < (int)sizeof(written) ? (size_t)size : sizeof(written) - 1, digest);
    digest[6] = (uint8_t)((digest[6] & 0x0F) | 0x30);
    digest[8] = (uint8_t)((digest[8] & 0x3F) | 0x80);
    for (int i = 0; i < MD5_DIGEST_LENGTH; i++) snprintf(out + i * 2, 3, "%02x", digest[i]);
}

int account_add_offline(const char* path, const char* name) {
    if (!account_valid_name(name)) return -1;
    char uuid[33];
    account_offline_uuid(name, uuid);
    pthread_mutex_lock(&store_lock);
    read_accounts(path);
    int ok = 0;
    if (first_microsoft()) {
        cJSON* account = make_account(uuid, name);
        cJSON_AddTrueToObject(account, "offline");
        put_account(account);
        set_active(account);
        ok = write_accounts(path);
    }
    pthread_mutex_unlock(&store_lock);
    return ok ? 0 : -1;
}

int account_use(const char* path, const char* uuid) {
    pthread_mutex_lock(&store_lock);
    read_accounts(path);
    const cJSON* account = find_account(uuid);
    int ok = 0;
    if (account) {
        set_active(account);
        ok = write_accounts(path);
    }
    pthread_mutex_unlock(&store_lock);
    return ok ? 0 : -1;
}

void account_remove(const char* path, const char* uuid) {
    pthread_mutex_lock(&store_lock);
    read_accounts(path);
    cJSON* account = find_account(uuid);
    if (account) {
        cJSON_Delete(cJSON_DetachItemViaPointer(known.list, account));
        const cJSON* microsoft = first_microsoft();
        if (!microsoft) {
            /* No token is left to protect. */
            cJSON_Delete(known.closed);
            known.closed = NULL;
            set_active(NULL);
        } else if (!active_account()) {
            set_active(microsoft);
        }
        write_accounts(path);
    }
    pthread_mutex_unlock(&store_lock);
}

char* account_token(const char* path) {
    char* token = NULL;
    /* Two renewals at the same time would cancel each other. */
    pthread_mutex_lock(&renewal_lock);
    /* Again if the player changes the account in the meantime. */
    for (int again = 1, tries = 0; again && tries < 3; tries++) {
        again = 0;
        cJSON* before = account_load(path);
        if (before && (ms_auth_validate(path) == 0 || ms_auth_refresh(path) == 0)) {
            cJSON* account = account_load(path);
            again = !account || strcmp(text(account, "uuid"), text(before, "uuid")) != 0;
            if (!again) token = strdup(text(account, "mc_token"));
            cJSON_Delete(account);
        }
        cJSON_Delete(before);
    }
    pthread_mutex_unlock(&renewal_lock);
    return token;
}
