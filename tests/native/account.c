/* Uses the storage of the account from the command line, for account.py. No server is asked. */
#include "launch/account_store.h"
#include "net/ms_auth.h"
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#ifdef _WIN32
  #include <windows.h>
  #define pause_ms(ms) Sleep(ms)
#else
  #include <unistd.h>
  #define pause_ms(ms) usleep((ms) * 1000)
#endif

static const char* path;
static int renewals = 0;

void log_msg(const char* level, const char* format, ...) {
    va_list args;
    va_start(args, format);
    fprintf(stderr, "%s: ", level);
    vfprintf(stderr, format, args);
    va_end(args);
}

int ms_auth_validate(const char* file) {
    cJSON* account = account_load(file);
    if (!account) return -1;
    const double age = (double)time(NULL) - cJSON_GetObjectItem(account, "saved_at")->valuedouble;
    cJSON_Delete(account);
    return age > 23 * 3600 ? -4 : 0;
}

int ms_auth_refresh(const char* file) {
    cJSON* account = account_load(file);
    if (!account) return -1;
    char uuid[64], name[64];
    snprintf(uuid, sizeof(uuid), "%s", cJSON_GetObjectItem(account, "uuid")->valuestring);
    snprintf(name, sizeof(name), "%s", cJSON_GetObjectItem(account, "name")->valuestring);
    cJSON_Delete(account);
    renewals++;
    pause_ms(300);
    account_renew(file, uuid, name, "new-token", "new-refresh");
    return 0;
}

static void* ask(void* unused) {
    free(account_token(path));
    return unused;
}

int main(int argc, char** argv) {
    path = argv[1];
    for (int i = 2; i < argc; i++) {
        pthread_t threads[8];
        if (strcmp(argv[i], "token") == 0) {
            char* token = account_token(path);
            printf("%s\n", token ? token : "-");
            free(token);
        } else if (strcmp(argv[i], "save") == 0) {
            printf("%d\n", account_save(path, "a", "Alice", "a-token", "a-refresh"));
        } else if (strcmp(argv[i], "sign-out") == 0) {
            account_remove(path, "u");
        } else if (strncmp(argv[i], "use:", 4) == 0) {
            printf("%d\n", account_use(path, argv[i] + 4));
        } else if (strncmp(argv[i], "remove:", 7) == 0) {
            account_remove(path, argv[i] + 7);
        } else if (strncmp(argv[i], "offline:", 8) == 0) {
            printf("%d\n", account_add_offline(path, argv[i] + 8));
        } else if (strncmp(argv[i], "uuid:", 5) == 0) {
            char uuid[33];
            account_offline_uuid(argv[i] + 5, uuid);
            printf("%s\n", uuid);
        } else if (strcmp(argv[i], "use-during") == 0) {
            pthread_create(&threads[0], NULL, ask, NULL);
            pause_ms(150);
            account_use(path, "a");
            pthread_join(threads[0], NULL);
        } else if (strcmp(argv[i], "together") == 0) {
            for (int t = 0; t < 8; t++) pthread_create(&threads[t], NULL, ask, NULL);
            for (int t = 0; t < 8; t++) pthread_join(threads[t], NULL);
            printf("%d\n", renewals);
        } else if (strcmp(argv[i], "sign-out-during") == 0) {
            pthread_create(&threads[0], NULL, ask, NULL);
            pause_ms(150);
            account_remove(path, "u");
            pthread_join(threads[0], NULL);
        }
    }
    return 0;
}
