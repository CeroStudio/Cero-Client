#ifdef _WIN32
#define _CRT_RAND_S
#endif
#include "bridge_internal.h"
#include "../../../include/core/logger.h"
#include <stdio.h>
#include <stdlib.h>

/* Any program of the computer can reach the port. Only the games started from here inherit the key, and
 * the private messages are only for them. */
void bridge_make_key(void) {
    unsigned int parts[4];
#ifdef _WIN32
    for (int i = 0; i < 4; i++)
        if (rand_s(&parts[i]) != 0) return;
#else
    FILE* random = fopen("/dev/urandom", "rb");
    if (!random) return;
    size_t count = fread(parts, sizeof(parts[0]), 4, random);
    fclose(random);
    if (count != 4) return;
#endif
    char key[sizeof(g_bridge_key)];
    snprintf(key, sizeof(key), "%08x%08x%08x%08x", parts[0], parts[1], parts[2], parts[3]);
#ifdef _WIN32
    if (!SetEnvironmentVariableA("CEROCLIENT_KEY", key)) return;
#else
    if (setenv("CEROCLIENT_KEY", key, 1) != 0) return;
#endif
    snprintf(g_bridge_key, sizeof(g_bridge_key), "%s", key);
}
