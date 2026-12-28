#ifndef TRAY_H
#define TRAY_H

#include <stddef.h>

// The line of a menu. Without label: a separator. The lines that follow with a bigger depth are its submenu.
typedef struct {
    const char* id;
    const char* label; // UTF-8
    int depth;
} TrayItem;

// Receives the id of the line. Called from the thread of the icon.
typedef void (*tray_action_cb)(const char* id);
typedef void (*tray_show_cb)(void);

// Replaces the menu, from any thread. The texts are copied.
void tray_set_menu(const TrayItem* items, size_t count);
void tray_shutdown(void);

#ifdef _WIN32
#include <windows.h>

int tray_init(HWND main_hwnd, const char* icon_path, tray_show_cb on_show, tray_action_cb on_action);
int tray_handle_message(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp, LRESULT* out);
#else
// The icon has its own thread, and comes and goes with the part of the desktop that shows it.
void tray_start(tray_show_cb on_show, tray_action_cb on_action);
int tray_is_shown(void);
#endif

#endif
