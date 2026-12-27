/* Replaces the bootstrapper in windows.py: notes that it started, and stays open if %APPDATA%\stay exists. */
#include <windows.h>
#include <stdio.h>
#include <wchar.h>

#ifndef VERSION
#define VERSION "1"
#endif

int WINAPI WinMain(HINSTANCE instance, HINSTANCE previous, LPSTR line, int show) {
    wchar_t path[1024], stay[1024];
    ExpandEnvironmentStringsW(L"%APPDATA%\\started", path, 1024);
    ExpandEnvironmentStringsW(L"%APPDATA%\\stay", stay, 1024);
    FILE* file = _wfopen(path, L"a");
    if (!file) return 1;
    fputs(VERSION "\n", file);
    fclose(file);
    for (int i = 0; i < 200 && GetFileAttributesW(stay) != INVALID_FILE_ATTRIBUTES; ++i) Sleep(100);
    return 0;
}
