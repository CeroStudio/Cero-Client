#ifndef CERO_PLATFORM_KEYRING_H
#define CERO_PLATFORM_KEYRING_H

/*
 * The keyring of the session on Linux and BSD (KWallet, GNOME Keyring...). It may not exist: every function
 * then returns 0 or NULL. They can wait for the player, who has to unlock it: never on the main thread.
 */
int   keyring_store(const char* secret);
char* keyring_load(void); /* to free */
void  keyring_clear(void);

#endif
