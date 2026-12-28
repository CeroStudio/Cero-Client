#include "../../include/discord/discord_rpc.h"
#include "../../include/core/logger.h"
#include "../../include/config/settings.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>

#ifdef _WIN32
  #include <windows.h>
  static HANDLE g_pipe = INVALID_HANDLE_VALUE;
  static SRWLOCK g_rpc_lock = SRWLOCK_INIT;
  #define RPC_LOCK()   AcquireSRWLockExclusive(&g_rpc_lock)
  #define RPC_UNLOCK() ReleaseSRWLockExclusive(&g_rpc_lock)
  #define RPC_VALID() (g_pipe != INVALID_HANDLE_VALUE)
#else
  #include <unistd.h>
  #include <pthread.h>
  #include <sys/socket.h>
  #include <sys/un.h>
  static int g_sock = -1;
  static pthread_mutex_t g_rpc_lock = PTHREAD_MUTEX_INITIALIZER;
  #define RPC_LOCK()   pthread_mutex_lock(&g_rpc_lock)
  #define RPC_UNLOCK() pthread_mutex_unlock(&g_rpc_lock)
  #define RPC_VALID() (g_sock >= 0)
#endif

static char g_client_id[64] = {0};
static int  g_pid = 0;

static int rpc_write_raw(const void* data, size_t len) {
#ifdef _WIN32
    DWORD written;
    return WriteFile(g_pipe, data, (DWORD)len, &written, NULL) ? 0 : -1;
#else
    /* Without a signal that would stop the launcher when Discord closes. */
  #ifdef MSG_NOSIGNAL
    return (send(g_sock, data, len, MSG_NOSIGNAL) == (ssize_t)len) ? 0 : -1;
  #else
    return (write(g_sock, data, len) == (ssize_t)len) ? 0 : -1;
  #endif
#endif
}

static int rpc_send(uint32_t opcode, const char* payload) {
    uint32_t len = (uint32_t)strlen(payload);
    uint32_t header[2] = { opcode, len };
    if (rpc_write_raw(header, sizeof(header)) < 0) return -1;
    if (rpc_write_raw(payload, len) < 0) return -1;
    return 0;
}

static int rpc_read_response(void) {
#ifdef _WIN32
    DWORD waited = 0;
    DWORD available = 0;
    while (waited < 3000) {
        if (!PeekNamedPipe(g_pipe, NULL, 0, NULL, &available, NULL)) {
            log_msg("error", "[RPC] PeekNamedPipe failed\n");
            return -1;
        }
        if (available >= 8) break;
        Sleep(50);
        waited += 50;
    }
    if (available < 8) {
        log_msg("warn", "[RPC] Read timeout (Discord not responding)\n");
        return -1;
    }

    uint32_t header[2] = {0};
    DWORD read = 0;
    if (!ReadFile(g_pipe, header, sizeof(header), &read, NULL) || read != 8) return -1;

    if (header[1] > 0 && header[1] < 4096) {
        char buf[4096];
        DWORD total = 0;
        while (total < header[1]) {
            DWORD r = 0;
            if (!ReadFile(g_pipe, buf + total, header[1] - total, &r, NULL) || r == 0) return -1;
            total += r;
        }
        buf[header[1]] = 0;
        log_msg("debug", "[RPC] Response: %s\n", buf);
    }
#else
#endif
    return 0;
}

#ifdef _WIN32
static int get_pid(void) { return (int)GetCurrentProcessId(); }
#else
static int get_pid(void) { return (int)getpid(); }
#endif

static void disconnect(void) {
#ifdef _WIN32
    if (g_pipe != INVALID_HANDLE_VALUE) CloseHandle(g_pipe);
    g_pipe = INVALID_HANDLE_VALUE;
#else
    if (g_sock >= 0) close(g_sock);
    g_sock = -1;
#endif
}

static int connect_discord(void) {
#ifdef _WIN32
    for (int i = 0; i < 10; i++) {
        char name[64];
        snprintf(name, sizeof(name), "\\\\?\\pipe\\discord-ipc-%d", i);
        g_pipe = CreateFileA(name, GENERIC_READ | GENERIC_WRITE, 0, NULL,
                             OPEN_EXISTING, 0, NULL);
        if (g_pipe != INVALID_HANDLE_VALUE) {
            log_msg("info", "[RPC] Pipe opened: %s\n", name);
            break;
        }
    }

    if (g_pipe == INVALID_HANDLE_VALUE) {
        log_msg("warn", "[RPC] No Discord pipe found\n");
        return -1;
    }
#else
    const char* tmp = getenv("XDG_RUNTIME_DIR");
    if (!tmp) tmp = getenv("TMPDIR");
    if (!tmp) tmp = "/tmp";

    for (int i = 0; i < 10; i++) {
        struct sockaddr_un addr = {0};
        addr.sun_family = AF_UNIX;
        snprintf(addr.sun_path, sizeof(addr.sun_path),
                 "%s/discord-ipc-%d", tmp, i);

        g_sock = socket(AF_UNIX, SOCK_STREAM, 0);
        if (g_sock < 0) continue;

        if (connect(g_sock, (struct sockaddr*)&addr, sizeof(addr)) == 0) {
            log_msg("info", "[RPC] Socket connected: %s\n", addr.sun_path);
          #ifdef SO_NOSIGPIPE
            int on = 1;
            setsockopt(g_sock, SOL_SOCKET, SO_NOSIGPIPE, &on, sizeof(on));
          #endif
            break;
        }
        close(g_sock);
        g_sock = -1;
    }
    if (g_sock < 0) {
        log_msg("warn", "[RPC] No Discord socket found\n");
        return -1;
    }
#endif

    char hs[256];
    snprintf(hs, sizeof(hs),
             "{\"v\":1,\"client_id\":\"%s\"}", g_client_id);
    if (rpc_send(0, hs) < 0) {
        log_msg("error", "[RPC] Handshake send failed\n");
        disconnect();
        return -1;
    }
    if (rpc_read_response() < 0) {
        log_msg("error", "[RPC] Handshake response failed\n");
        disconnect();
        return -1;
    }
    log_msg("success", "[RPC] Handshake OK\n");
    return 0;
}

static void json_escape(char* dst, size_t dsz, const char* src) {
    size_t j = 0;
    for (size_t i = 0; src && src[i] && j < dsz - 2; i++) {
        if (src[i] == '"' || src[i] == '\\') {
            if (j < dsz - 3) dst[j++] = '\\';
        }
        dst[j++] = src[i];
    }
    dst[j] = 0;
}

/* What the player does, kept to show it when Discord starts or when the settings change. */
typedef struct {
    int     known;
    char    state[128], details[128];
    char    large_image[256], large_text[128], small_image[256], small_text[128];
    int64_t start;
} Activity;
static Activity g_activity;

static void keep(char* out, size_t size, const char* text) { snprintf(out, size, "%s", text ? text : ""); }

static size_t add_text(char* out, size_t size, size_t at, const char* key, const char* text) {
    if (!text[0]) return at;
    char escaped[512];
    json_escape(escaped, sizeof(escaped), text);
    return at + (size_t)snprintf(out + at, size - at, "\"%s\":\"%s\",", key, escaped);
}

/* The last comma of a JSON object becomes its end. */
static size_t close_object(char* out, size_t at) {
    if (out[at - 1] == ',') at--;
    out[at++] = '}';
    out[at] = '\0';
    return at;
}

static void send_activity(void) {
    if (!RPC_VALID() || !g_activity.known) return;
    char json[4096];
    size_t at = (size_t)snprintf(json, sizeof(json), "{");
    if (setting_enabled("discordDetails", 1)) {
        at = add_text(json, sizeof(json), at, "state", g_activity.state);
        at = add_text(json, sizeof(json), at, "details", g_activity.details);
    }
    if (g_activity.start > 0 && setting_enabled("discordTime", 1))
        at += (size_t)snprintf(json + at, sizeof(json) - at, "\"timestamps\":{\"start\":%lld},", (long long)g_activity.start);
    at += (size_t)snprintf(json + at, sizeof(json) - at, "\"assets\":{");
    at = add_text(json, sizeof(json), at, "large_image", g_activity.large_image);
    at = add_text(json, sizeof(json), at, "large_text", g_activity.large_text);
    if (setting_enabled("discordPlayer", 1) && g_activity.small_image[0]) {
        at = add_text(json, sizeof(json), at, "small_image", g_activity.small_image);
        at = add_text(json, sizeof(json), at, "small_text", g_activity.small_text);
    }
    at = close_object(json, at);
    close_object(json, at);

    char payload[4352];
    snprintf(payload, sizeof(payload), "{\"cmd\":\"SET_ACTIVITY\",\"args\":{\"pid\":%d,\"activity\":%s},\"nonce\":\"1\"}", g_pid, json);
    if (rpc_send(1, payload) == 0) {
        rpc_read_response();
        log_msg("info", "[RPC] Activity updated\n");
    } else {
        log_msg("warn", "[RPC] Discord is closed\n");
        disconnect();
    }
}

static void clear_activity(void) {
    if (!RPC_VALID()) return;
    char payload[128];
    snprintf(payload, sizeof(payload), "{\"cmd\":\"SET_ACTIVITY\",\"args\":{\"pid\":%d},\"nonce\":\"1\"}", g_pid);
    if (rpc_send(1, payload) == 0) {
        rpc_read_response();
        log_msg("info", "[RPC] Activity cleared\n");
    } else {
        disconnect();
    }
}

void discord_rpc_init(const char* client_id) {
    RPC_LOCK();
    snprintf(g_client_id, sizeof(g_client_id), "%s", client_id);
    g_pid = get_pid();
    RPC_UNLOCK();
}

void discord_rpc_refresh(void) {
    RPC_LOCK();
    if (!g_client_id[0]) {
        /* not used in this program */
    } else if (!setting_enabled("discord", 1)) {
        clear_activity();
        disconnect();
    } else {
        if (!RPC_VALID()) connect_discord();
        send_activity();
    }
    RPC_UNLOCK();
}

void discord_rpc_update(const char* state, const char* details,
                        const char* large_image, const char* large_text,
                        const char* small_image, const char* small_text,
                        int64_t start_timestamp) {
    RPC_LOCK();
    g_activity.known = 1;
    keep(g_activity.state, sizeof(g_activity.state), state);
    keep(g_activity.details, sizeof(g_activity.details), details);
    keep(g_activity.large_image, sizeof(g_activity.large_image), large_image);
    keep(g_activity.large_text, sizeof(g_activity.large_text), large_text);
    keep(g_activity.small_image, sizeof(g_activity.small_image), small_image);
    keep(g_activity.small_text, sizeof(g_activity.small_text), small_text);
    g_activity.start = start_timestamp;
    send_activity();
    RPC_UNLOCK();
}

void discord_rpc_clear(void) {
    RPC_LOCK();
    g_activity.known = 0;
    clear_activity();
    RPC_UNLOCK();
}

void discord_rpc_shutdown(void) {
    RPC_LOCK();
    disconnect();
    RPC_UNLOCK();
}
