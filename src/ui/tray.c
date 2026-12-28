#include "../../include/ui/tray.h"
#include "../../include/core/logger.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifdef _WIN32
#include <shellapi.h>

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

#endif // elsewhere: tray_dbus.c
