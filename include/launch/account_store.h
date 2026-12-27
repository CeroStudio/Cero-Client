#ifndef CERO_LAUNCH_ACCOUNT_STORE_H
#define CERO_LAUNCH_ACCOUNT_STORE_H

#include "../vendor/cJSON.h"

/*
 * account.json holds the name and the uuid. The tokens go where the system protects them:
 *   "store": "keyring"  keyring of the session (Linux, BSD)
 *   "store": "dpapi"    encrypted for the Windows user, in "secret"
 *   no "store"          "mc_token" and "ms_refresh" in the file, that only its owner can read
 */

/* Changes when the player signs out. A renewal started before must not bring the account back. */
unsigned account_generation(void);

/* Name, uuid, saved_at, mc_token and ms_refresh, or NULL. An old file is protected on the way. */
cJSON* account_load(const char* path);

/* Returns 0, or -1 if nothing was written. */
int account_save(const char* path, unsigned generation, const char* uuid, const char* name,
                 const char* mc_token, const char* ms_refresh);

/* Forgets the account at once in this file, then account_forget_secret removes the tokens of the keyring. */
void account_remove(const char* path);
void account_forget_secret(void);

/* A token that works, renewed if needed, or NULL. To free. */
char* account_token(const char* path);

#endif
