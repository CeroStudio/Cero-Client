#ifndef LAUNCH_MINECRAFT_H
#define LAUNCH_MINECRAFT_H

extern int local_bridge_port;

typedef void (*launch_progress_cb)(const char* step, int percent, void* userdata);

typedef struct {
    void*       ui;
    const char* key;
    unsigned    gen;
    // Called when the game starts, then when it stops.
    void      (*on_game)(void* ui, const char* key, int running);
} LaunchUserdata;

// Without CeroClient, the game is the one of Mojang.
void launch_minecraft(const char* version, int with_cero,
                      launch_progress_cb cb, void* userdata);

int launch_instance(const char* instance_id,
                    launch_progress_cb cb, void* userdata);

#endif