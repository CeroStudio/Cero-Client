#include "bridge_internal.h"
#include "../../../include/ipc/bridge.h"
#include "../../../include/core/logger.h"
#include <string.h>

#ifndef MSG_NOSIGNAL
#define MSG_NOSIGNAL 0
#endif

static int send_all(int fd, const char* data, size_t len) {
    while (len > 0) {
#ifdef _WIN32
        int sent = send(fd, data, (int)len, 0);
#else
        ssize_t sent = send(fd, data, len, MSG_NOSIGNAL);
#endif
        if (sent <= 0) return 0;
        data += sent;
        len -= (size_t)sent;
    }
    return 1;
}

void bridge_send_to_game(const char* message) {
    if (message == NULL) return;

    /* Two messages never mix, and the socket cannot be closed in the middle. */
    bridge_game_lock();
    if (g_game_fd >= 0 && g_game_trusted &&
        !(send_all(g_game_fd, message, strlen(message)) && send_all(g_game_fd, "\n", 1))) {
        log_msg("warn", "[Bridge] Sending to the game failed\n");
        /* A part of the line may be gone: this connection is lost. */
#ifdef _WIN32
        shutdown(g_game_fd, SD_BOTH);
#else
        shutdown(g_game_fd, SHUT_RDWR);
#endif
    }
    bridge_game_unlock();
}
