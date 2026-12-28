#include "../../include/launch/process_step.h"
#include "../../include/launch/game_registry.h"
#include "../../include/launch/launch_lock.h"
#include "../../include/utils/process.h"
#include "../../include/discord/rpc_helpers.h"
#include "../../include/discord/discord_rpc.h"
#include "../../include/core/logger.h"
#include <stdio.h>

void run_game_process(const LaunchCtx* ctx, LaunchUserdata* ud,
                      const char* java_exe, const char** argv, const char* game_dir,
                      const char* version, const char* username, int is_fabric) {
    launch_report(ctx, "launch.step.start", 100);
    log_msg("info", "Launching Minecraft %s as %s%s\n",
            version, username, is_fabric ? " (Fabric)" : "");

    const char* key = (ud && ud->key && ud->key[0]) ? ud->key : "play";
    unsigned    gen = ud ? ud->gen : 0;

    process_handle_t proc = PROCESS_HANDLE_INVALID;
    /* Some mods write in the current folder instead of the one of the game. */
    if (process_spawn_in(java_exe, argv, game_dir, &proc) != 0) {
        launch_prep_unlock();
        launch_report(ctx, "launch.error.start", -1);
        log_msg("error", "Could not start the game process\n");
        return;
    }

    launch_prep_unlock();

    if (gen) game_registry_attach(key, gen, proc);

    if (ud && ud->on_game) ud->on_game(ud->ui, key, 1);
    discord_rpc_refresh(); /* Discord may have started after the launcher */

    int rc = process_wait(proc);

    if (gen) game_registry_finish(key, gen);
    process_close(proc);

    if (ud && ud->on_game) ud->on_game(ud->ui, key, 0);

    if (game_registry_running_count() == 0) rpc_set_idle();

    if (rc != 0) log_msg("error", "Game exited with code %d\n", rc);
    else         log_msg("success", "Game exited cleanly\n");
}