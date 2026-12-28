#include "../../include/ui/tray.h"
#include "../../include/core/logger.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifndef __APPLE__
static TrayItem* copy_items(const TrayItem* items, size_t count) {
    TrayItem* copy = calloc(count ? count : 1, sizeof(*copy));
    for (size_t i = 0; copy && i < count; i++) {
        copy[i].id = items[i].id ? strdup(items[i].id) : NULL;
        copy[i].label = items[i].label ? strdup(items[i].label) : NULL;
        copy[i].depth = items[i].depth;
    }
    return copy;
}

static void free_items(TrayItem* items, size_t count) {
    for (size_t i = 0; items && i < count; i++) {
        free((void*)items[i].id);
        free((void*)items[i].label);
    }
    free(items);
}
#endif

#ifdef _WIN32

#include <shellapi.h>

#define WM_TRAY_ICON  (WM_APP + 1)

static NOTIFYICONDATAA g_nid = {0};
static tray_show_cb    g_on_show = NULL;
static tray_action_cb  g_on_action = NULL;
static int             g_added = 0;

static SRWLOCK   g_lock = SRWLOCK_INIT;
static TrayItem* g_items = NULL;
static size_t    g_count = 0;

void tray_set_menu(const TrayItem* items, size_t count) {
    TrayItem* copy = copy_items(items, count);
    if (!copy) return;
    AcquireSRWLockExclusive(&g_lock);
    TrayItem* old = g_items;
    size_t old_count = g_count;
    g_items = copy;
    g_count = count;
    ReleaseSRWLockExclusive(&g_lock);
    free_items(old, old_count);
}

// In a menu, "&" underlines the next letter.
static void append_line(HMENU menu, UINT flags, UINT_PTR id, const char* label) {
    char text[256];
    size_t n = 0;
    for (const char* c = label; *c && n < sizeof(text) - 2; c++) {
        if (*c == '&') text[n++] = '&';
        text[n++] = *c;
    }
    text[n] = '\0';
    wchar_t wide[256];
    if (MultiByteToWideChar(CP_UTF8, 0, text, -1, wide, 256) > 0) AppendMenuW(menu, flags, id, wide);
}

// Reads the lines of this depth, from *next. The number of a line is its place + 1.
static HMENU build_menu(const TrayItem* items, size_t count, size_t* next, int depth) {
    HMENU menu = CreatePopupMenu();
    while (*next < count && items[*next].depth >= depth) {
        const size_t line = (*next)++;
        if (!items[line].label) AppendMenuW(menu, MF_SEPARATOR, 0, NULL);
        else if (*next < count && items[*next].depth > depth)
            append_line(menu, MF_POPUP, (UINT_PTR)build_menu(items, count, next, depth + 1), items[line].label);
        else append_line(menu, MF_STRING, line + 1, items[line].label);
    }
    return menu;
}

static void open_menu(HWND hwnd) {
    // The menu can be replaced while this one is open.
    AcquireSRWLockShared(&g_lock);
    const size_t count = g_count;
    TrayItem* items = copy_items(g_items, count);
    ReleaseSRWLockShared(&g_lock);
    if (!items) return;
    size_t next = 0;
    HMENU menu = build_menu(items, count, &next, 0);
    POINT pt;
    GetCursorPos(&pt);
    SetForegroundWindow(hwnd);
    const int line = TrackPopupMenu(menu, TPM_RIGHTBUTTON | TPM_RETURNCMD | TPM_NONOTIFY, pt.x, pt.y, 0, hwnd, NULL);
    PostMessageA(hwnd, WM_NULL, 0, 0);
    DestroyMenu(menu); // and its submenus
    if (line > 0 && (size_t)line <= count && items[line - 1].id && g_on_action) g_on_action(items[line - 1].id);
    free_items(items, count);
}

int tray_init(HWND main_hwnd, const char* icon_path,
              tray_show_cb on_show, tray_action_cb on_action) {
    log_msg("info", "[TRAY] Initializing (Windows)...\n");
    log_msg("info", "[TRAY] HWND: %p\n", (void*)main_hwnd);
    log_msg("info", "[TRAY] Icon path: %s\n", icon_path ? icon_path : "(null)");

    g_on_show = on_show;
    g_on_action = on_action;

    HICON hIcon = NULL;
    if (icon_path) {
        hIcon = (HICON)LoadImageA(NULL, icon_path, IMAGE_ICON,
            GetSystemMetrics(SM_CXSMICON), GetSystemMetrics(SM_CYSMICON),
            LR_LOADFROMFILE);
        log_msg("info", "[TRAY] LoadImage result: %p\n", (void*)hIcon);
    }
    if (!hIcon) { // the one of CeroClient.exe: see src/icon.rc
        hIcon = (HICON)LoadImageA(GetModuleHandleA(NULL), MAKEINTRESOURCEA(1), IMAGE_ICON,
            GetSystemMetrics(SM_CXSMICON), GetSystemMetrics(SM_CYSMICON), LR_SHARED);
    }
    if (!hIcon) {
        hIcon = LoadIcon(NULL, IDI_APPLICATION);
        log_msg("info", "[TRAY] Fallback to IDI_APPLICATION: %p\n", (void*)hIcon);
    }

    g_nid.cbSize           = sizeof(g_nid);
    g_nid.hWnd             = main_hwnd;
    g_nid.uID              = 1;
    g_nid.uFlags           = NIF_ICON | NIF_MESSAGE | NIF_TIP;
    g_nid.uCallbackMessage = WM_TRAY_ICON;
    g_nid.hIcon            = hIcon;
    strncpy(g_nid.szTip, "CeroClient", sizeof(g_nid.szTip) - 1);

    log_msg("info", "[TRAY] Calling Shell_NotifyIconA(NIM_ADD)...\n");
    if (!Shell_NotifyIconA(NIM_ADD, &g_nid)) {
        DWORD err = GetLastError();
        log_msg("error", "[TRAY] Shell_NotifyIconA failed! Error: %lu\n", err);
        return -1;
    }
    g_added = 1;
    log_msg("success", "[TRAY] Shell_NotifyIconA succeeded\n");

    log_msg("success", "[TRAY] Initialized successfully\n");
    return 0;
}

void tray_shutdown(void) {
    log_msg("info", "[TRAY] Shutting down...\n");
    if (g_added) {
        log_msg("info", "[TRAY] Removing icon (NIM_DELETE)\n");
        Shell_NotifyIconA(NIM_DELETE, &g_nid);
        g_added = 0;
    }
    log_msg("info", "[TRAY] Shutdown complete\n");
}

int tray_handle_message(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp, LRESULT* out) {
    (void)wp;
    if (msg == WM_TRAY_ICON) {
        if (lp == WM_LBUTTONUP || lp == WM_LBUTTONDBLCLK) {
            log_msg("info", "[TRAY] Left click/double-click on icon\n");
            if (g_on_show) g_on_show();
            else log_msg("error", "[TRAY] g_on_show is NULL!\n");
        } else if (lp == WM_RBUTTONUP) {
            open_menu(hwnd);
        } else {
            log_msg("info", "[TRAY] WM_TRAY_ICON lp=0x%lx (ignored)\n", (unsigned long)lp);
        }
        *out = 0; return 1;
    }
    return 0;
}

#elif defined(__APPLE__)

void tray_set_menu(const TrayItem* items, size_t count) { (void)items; (void)count; }
void tray_shutdown(void) {}

#else

#if !defined(HAVE_AYATANA) && !defined(HAVE_APPINDICATOR)

int tray_init(void* main_window, const char* icon_path,
              tray_show_cb on_show, tray_action_cb on_action) {
    (void)main_window; (void)icon_path; (void)on_show; (void)on_action;
    log_msg("warn", "[TRAY] Disabled (no AYATANA or APPINDICATOR)\n");
    return -1;
}

void tray_set_menu(const TrayItem* items, size_t count) { (void)items; (void)count; }

void tray_shutdown(void) {
    log_msg("info", "[TRAY] Shutdown (no-op, disabled)\n");
}

#else

#include <gtk/gtk.h>
#include <unistd.h>

#if defined(HAVE_AYATANA)
  #include <libayatana-appindicator/app-indicator.h>
  #define INDICATOR_TYPE "Ayatana"
#elif defined(HAVE_APPINDICATOR)
  #include <libappindicator/app-indicator.h>
  #define INDICATOR_TYPE "AppIndicator"
#endif

static AppIndicator* g_indicator = NULL;
static tray_action_cb g_on_action = NULL;

typedef struct {
    TrayItem* items;
    size_t count;
} Menu;

static void on_line_clicked(GtkMenuItem* item, gpointer data) {
    (void)data;
    const char* id = g_object_get_data(G_OBJECT(item), "id");
    if (id && g_on_action) g_on_action(id);
}

// Reads the lines of this depth, from *next.
static GtkWidget* build_menu(const Menu* menu, size_t* next, int depth) {
    GtkWidget* shell = gtk_menu_new();
    while (*next < menu->count && menu->items[*next].depth >= depth) {
        const TrayItem* line = &menu->items[(*next)++];
        GtkWidget* item = line->label ? gtk_menu_item_new_with_label(line->label) : gtk_separator_menu_item_new();
        if (*next < menu->count && menu->items[*next].depth > depth) {
            gtk_menu_item_set_submenu(GTK_MENU_ITEM(item), build_menu(menu, next, depth + 1));
        } else if (line->label) {
            g_object_set_data_full(G_OBJECT(item), "id", g_strdup(line->id), g_free);
            g_signal_connect(item, "activate", G_CALLBACK(on_line_clicked), NULL);
        }
        gtk_menu_shell_append(GTK_MENU_SHELL(shell), item);
    }
    return shell;
}

// On the thread of GTK.
static gboolean show_menu(gpointer data) {
    Menu* menu = data;
    if (g_indicator) {
        size_t next = 0;
        GtkWidget* shell = build_menu(menu, &next, 0);
        gtk_widget_show_all(shell);
        app_indicator_set_menu(g_indicator, GTK_MENU(shell));
    }
    free_items(menu->items, menu->count);
    free(menu);
    return G_SOURCE_REMOVE;
}

void tray_set_menu(const TrayItem* items, size_t count) {
    Menu* menu = calloc(1, sizeof(*menu));
    if (!menu) return;
    menu->items = copy_items(items, count);
    menu->count = menu->items ? count : 0;
    g_idle_add(show_menu, menu);
}

int tray_init(void* main_window, const char* icon_path,
              tray_show_cb on_show, tray_action_cb on_action) {
    (void)main_window;
    (void)on_show; // here a click always opens the menu
    g_on_action = on_action;

    log_msg("info", "[TRAY] Initializing (Linux/%s)...\n", INDICATOR_TYPE);
    log_msg("info", "[TRAY] Icon path: %s\n", icon_path ? icon_path : "(null)");

    const char* icon_name = "ceroclient";
    char local_icon[512] = {0};
    int found = 0;

    if (icon_path && *icon_path) {
        const char* ext = strrchr(icon_path, '.');
        if (ext && (strcmp(ext, ".png") == 0 || strcmp(ext, ".svg") == 0)) {
            icon_name = icon_path;
            found = 1;
            log_msg("info", "[TRAY] Using param icon: %s\n", icon_path);
        }
    }

    if (!found) {
        const char* home = getenv("HOME");
        if (home) {
            snprintf(local_icon, sizeof(local_icon),
                     "%s/.local/share/icons/hicolor/256x256/apps/ceroclient.png", home);
            if (access(local_icon, F_OK) == 0) {
                icon_name = local_icon;
                found = 1;
                log_msg("info", "[TRAY] Found icon: %s\n", local_icon);
            }
        }
    }

    if (!found) {
        char exe_path[512] = {0};
        ssize_t len = readlink("/proc/self/exe", exe_path, sizeof(exe_path) - 1);
        if (len > 0) {
            exe_path[len] = '\0';
            char* last_slash = strrchr(exe_path, '/');
            if (last_slash) {
                *last_slash = '\0';
                snprintf(local_icon, sizeof(local_icon), "%s/icon.png", exe_path);
                if (access(local_icon, F_OK) == 0) {
                    icon_name = local_icon;
                    found = 1;
                    log_msg("info", "[TRAY] Found icon: %s\n", local_icon);
                }
            }
        }
    }

    if (!found) {
        icon_name = "applications-other";
        log_msg("warn", "[TRAY] No icon found, using default\n");
    }

    log_msg("info", "[TRAY] Final icon: %s\n", icon_name);

    log_msg("info", "[TRAY] Creating AppIndicator...\n");
    g_indicator = app_indicator_new("ceroclient",
                                    icon_name,
                                    APP_INDICATOR_CATEGORY_APPLICATION_STATUS);
    if (!g_indicator) {
        log_msg("error", "[TRAY] app_indicator_new returned NULL!\n");
        return -1;
    }
    log_msg("success", "[TRAY] AppIndicator created: %p\n", (void*)g_indicator);

    app_indicator_set_status(g_indicator, APP_INDICATOR_STATUS_ACTIVE);
    app_indicator_set_title(g_indicator, "CeroClient");
    app_indicator_set_icon_full(g_indicator, icon_name, "CeroClient");

    log_msg("success", "[TRAY] Initialized successfully\n");
    return 0;
}

void tray_shutdown(void) {
    log_msg("info", "[TRAY] Shutting down...\n");
    if (g_indicator) {
        log_msg("info", "[TRAY] Setting status to PASSIVE\n");
        app_indicator_set_status(g_indicator, APP_INDICATOR_STATUS_PASSIVE);
        g_object_unref(G_OBJECT(g_indicator));
        g_indicator = NULL;
    }
    log_msg("info", "[TRAY] Shutdown complete\n");
}

#endif
#endif
