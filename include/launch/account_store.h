#ifndef CERO_LAUNCH_ACCOUNT_STORE_H
#define CERO_LAUNCH_ACCOUNT_STORE_H

#include "../vendor/cJSON.h"

/*
 * account.json holds the name and the uuid of the account in use, and the other ones in "others". An offline
 * account has "offline": true and no token. The tokens go where the system protects them:
 *   "store": "keyring"  keyring of the session (Linux, BSD)
 *   "store": "dpapi"    encrypted for the Windows user, in "secret"
 *   no "store"          "mc_token" and "ms_refresh" in the file, that only its owner can read
 *
 * All of this can wait for the keyring: never on the main thread.
 */

/* Name, uuid, saved_at, mc_token and ms_refresh of the account in use, or NULL without tokens. An old file is
 * protected on the way. */
cJSON* account_load(const char* path);

/* Adds an account, or signs in again, and uses it. Returns 0, or -1 if nothing was written. */
int account_save(const char* path, const char* uuid, const char* name, const char* mc_token, const char* ms_refresh);

/* New tokens. Nothing happens if the player removed the account in the meantime. */
int account_renew(const char* path, const char* uuid, const char* name, const char* mc_token, const char* ms_refresh);

/* 3 to 16 letters, digits or _. */
int  account_valid_name(const char* name);
void account_offline_uuid(const char* name, char out[33]);

/* Plays without the servers of Microsoft. Refused without a Microsoft account that owns the game. */
int account_add_offline(const char* path, const char* name);

/* Returns 0, or -1 if this account does not exist. */
int account_use(const char* path, const char* uuid);

/* Forgets the account and its tokens. A Microsoft account takes its place; without any, the player has to sign in. */
void account_remove(const char* path, const char* uuid);

/* A token that works, renewed if needed, or NULL. To free. */
char* account_token(const char* path);

#endif
