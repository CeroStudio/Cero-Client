#ifndef TRAY_H
#define TRAY_H

typedef void (*tray_show_cb)(void);
typedef void (*tray_quit_cb)(void);

// UTF-8 texts of the menu, before tray_init.
void tray_set_labels(const char* show, const char* quit);

#ifdef _WIN32
#include <windows.h>

int  tray_init(HWND main_hwnd, const char* icon_path,
               tray_show_cb on_show, tray_quit_cb on_quit);
void tray_shutdown(void);

int  tray_handle_message(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp, LRESULT* out);

#else

int  tray_init(void* main_window, const char* icon_path,
               tray_show_cb on_show, tray_quit_cb on_quit);
void tray_shutdown(void);

#endif

#endif
