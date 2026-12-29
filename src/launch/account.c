#include "../../include/launch/account.h"
#include "../../include/launch/account_store.h"
#include "../../include/launch/mc_json.h"
#include "../../include/config/config.h"
#include "../../include/core/logger.h"
#include <stdio.h>
#include <stdlib.h>

int resolve_account(const LaunchCtx* ctx, const char* client_dir,
                    char* username, size_t username_sz,
                    char* uuid, size_t uuid_sz,
                    char* token, size_t token_sz) {
    launch_report(ctx, "launch.step.account", 5);

    char account_path[MAX_PATH_SIZE];
    snprintf(account_path, sizeof(account_path),
             "%s/account.json", client_dir);

    /* Nothing is asked to Microsoft for an offline account. */
    char* content = read_file(account_path);
    cJSON* file = content ? cJSON_Parse(content) : NULL;
    free(content);
    const char* offline = cJSON_IsTrue(cJSON_GetObjectItemCaseSensitive(file, "offline"))
        ? cJSON_GetStringValue(cJSON_GetObjectItemCaseSensitive(file, "name")) : NULL;
    if (offline && account_valid_name(offline)) {
        char id[33];
        account_offline_uuid(offline, id);
        snprintf(username, username_sz, "%s", offline);
        snprintf(uuid, uuid_sz, "%s", id);
        snprintf(token, token_sz, "%s", OFFLINE_TOKEN);
        cJSON_Delete(file);
        return 1;
    }
    cJSON_Delete(file);

    launch_report(ctx, "launch.step.token", 8);
    char* found = account_token(account_path);
    cJSON* account = found ? account_load(account_path) : NULL;
    if (!account) {
        free(found);
        launch_report(ctx, "launch.error.account", -1);
        log_msg("error", "Account invalid / refresh failed\n");
        return 0;
    }

    const char* name = cJSON_GetStringValue(cJSON_GetObjectItemCaseSensitive(account, "name"));
    const char* id = cJSON_GetStringValue(cJSON_GetObjectItemCaseSensitive(account, "uuid"));
    snprintf(username, username_sz, "%s", name ? name : "Player");
    snprintf(uuid, uuid_sz, "%s", id ? id : "00000000-0000-0000-0000-000000000000");
    snprintf(token, token_sz, "%s", found);
    cJSON_Delete(account);
    free(found);

    return 1;
}
