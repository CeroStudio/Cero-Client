#ifndef CERO_APP_H
#define CERO_APP_H

typedef struct {
    const char* assets_path;
    const char* launch_version;
} LauncherOptions;

void launcher_parse_args(int argc, char** argv, LauncherOptions* opts);

int launcher_init(const LauncherOptions* opts);

void launcher_start_discord(void);

void launcher_shutdown(void);

#endif
