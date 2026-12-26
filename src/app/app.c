#include "../../include/platform/platform_defines.h"

#ifndef _WIN32
  #include <sys/stat.h>
#endif

#include "../../include/app/app.h"
#include "../../include/app/app_state.h"
#include "../../include/ipc/bridge.h"
#include "../../include/platform/single_instance.h"
#include "../../include/config/config.h"
#include "../../include/app/assets_loader.h"
#include "../../include/discord/discord_rpc.h"
#include "../../include/discord/rpc_helpers.h"
#include "../../include/ui/tray.h"
#include "../../include/instances/instance.h"
#include "../../include/launch/launch_minecraft.h"
#include "../../include/platform/paths.h"
#include "../../include/core/logger.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#ifdef _WIN32
  #include <windows.h>
#else
  #include <pthread.h>
#endif

void launcher_parse_args(int argc, char** argv, LauncherOptions* opts) {
    opts->assets_path = "assets.dat";
    opts->launch_version = NULL;
    for (int i = 1; i < argc; i++) {
        if (strncmp(argv[i], "--customAssetsPath=", 19) == 0) {
            opts->assets_path = argv[i] + 19;
        } else if (strncmp(argv[i], "--launch=", 9) == 0 && argv[i][9] != '\0') {
            opts->launch_version = argv[i] + 9;
        }
    }
}

int launcher_init(const LauncherOptions* opts) {
    bridge_start();
    if (!opts->launch_version)
        single_instance_write_port(local_bridge_port);

    init_config();
    instances_init();

#ifndef _WIN32
    if (client_path[0] == '\0' || strcmp(client_path, "") == 0) {
        const char* home = getenv("HOME");
        if (home) {
            snprintf(client_path, MAX_PATH_SIZE, "%s/.ceroclient", home);
        } else {
            snprintf(client_path, MAX_PATH_SIZE, "./.ceroclient");
        }
        mkdir(client_path, 0755);
    }
#endif

    install_cleanup_handlers();

    log_msg("info", "Loading Assets into RAM from %s...\n", opts->assets_path);

    char exe_path[1024];
    get_exe_path(exe_path, sizeof(exe_path));

    if (!assets_load(opts->assets_path, exe_path)) {
        log_msg("error", "Failed to load %s\n", opts->assets_path);
        return 0;
    }

    log_msg("info", "Starting CeroClient ...\n");

    g_start_timestamp = (int64_t)time(NULL);

    return 1;
}

static void discord_rpc_start(void) {
    if (discord_rpc_init("1376179097113333881") == 0) {
        log_msg("info", "Discord RPC connected\n");
        rpc_set_launching();
    } else {
        log_msg("warn", "Discord not running or RPC failed\n");
    }
}

#ifdef _WIN32
static DWORD WINAPI discord_rpc_thread(LPVOID arg) {
    (void)arg;
    discord_rpc_start();
    return 0;
}
#else
static void* discord_rpc_thread(void* arg) {
    (void)arg;
    discord_rpc_start();
    return NULL;
}
#endif

void launcher_start_discord(void) {
    static int started = 0;
    if (started) return;
    started = 1;
#ifdef _WIN32
    CreateThread(NULL, 0, discord_rpc_thread, NULL, 0, NULL);
#else
    pthread_t tid;
    pthread_create(&tid, NULL, discord_rpc_thread, NULL);
    pthread_detach(tid);
#endif
}

void launcher_shutdown(void) {
    tray_shutdown();
    single_instance_release();
    discord_rpc_shutdown();
}