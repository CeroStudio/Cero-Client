/* What the installer needs from Windows. The texts are in UTF-8. */
#ifndef CERO_SYSTEM_H
#define CERO_SYSTEM_H

#include <stddef.h>

typedef void (*CeroGive)(void* target, const void* data, size_t size);
/* Between 0 and 1. Another answer than 0 stops the download. */
typedef int (*CeroMoved)(void* target, double part);

/* These functions return 0, or an error of Windows. */
unsigned long cero_download(const char* address, const char* agent, CeroGive give, CeroMoved moved, void* target);
unsigned long cero_sha256(const void* data, size_t size, char hash[65]);
unsigned long cero_shortcut(const char* path, const char* program, const char* folder, const char* icon);

/* A folder that the player may have moved: "desktop" or "programs" (the Start menu). */
unsigned long cero_folder(const char* name, char* path, int size);

/* The entry of the installed applications, for this user. */
unsigned long cero_register(const char* folder, const char* icon, const char* uninstall);
unsigned long cero_registered(char* folder, int size);
unsigned long cero_unregister(void);

#endif
