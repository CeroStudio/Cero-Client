/* Replaces src/launch/account.c in the test launcher: offline player, no real account involved. */
#include "launch/account.h"
#include <stdio.h>
#include <stdlib.h>

int resolve_account(const LaunchCtx* ctx, const char* client_dir,
                    char* username, size_t username_sz,
                    char* uuid, size_t uuid_sz,
                    char* token, size_t token_sz) {
    const char* name = getenv("CERO_TEST_NAME");
    (void)ctx; (void)client_dir;
    snprintf(username, username_sz, "%s", name ? name : "CeroTest");
    snprintf(uuid, uuid_sz, "%s", "00000000000000000000000000000000");
    snprintf(token, token_sz, "%s", "0");
    return 1;
}
