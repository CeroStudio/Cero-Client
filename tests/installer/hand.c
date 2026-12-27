/* The hands and the eyes of windows.py: hand.exe COMMAND [ARGUMENTS]. The window is the one of the installer. */
#define COBJMACROS
#define UNICODE
#define _UNICODE
#include <windows.h>
#include <initguid.h>
#include <shlobj.h>
#include <shellapi.h>
#include <stdio.h>
#include <wchar.h>

static int picture(HWND window, const wchar_t* path) {
    RECT area;
    GetClientRect(window, &area);
    HDC from = GetDC(window), to = CreateCompatibleDC(from);
    HBITMAP bitmap = CreateCompatibleBitmap(from, area.right, area.bottom);
    SelectObject(to, bitmap);
    BitBlt(to, 0, 0, area.right, area.bottom, from, 0, 0, SRCCOPY);
    BITMAPINFOHEADER info = {sizeof(info), area.right, area.bottom, 1, 32, BI_RGB};
    const DWORD size = (DWORD)(area.right * area.bottom * 4);
    const BITMAPFILEHEADER file = {0x4D42, sizeof(file) + sizeof(info) + size, 0, 0, sizeof(file) + sizeof(info)};
    char* pixels = malloc(size);
    GetDIBits(to, bitmap, 0, (UINT)area.bottom, pixels, (BITMAPINFO*)&info, DIB_RGB_COLORS);
    FILE* out = _wfopen(path, L"wb");
    if (!out) return 1;
    fwrite(&file, sizeof(file), 1, out);
    fwrite(&info, sizeof(info), 1, out);
    fwrite(pixels, size, 1, out);
    return fclose(out);
}

static int shortcut(const wchar_t* path) {
    IShellLinkW* link;
    IPersistFile* file;
    wchar_t target[1024] = L"", folder[1024] = L"";
    CoInitialize(NULL);
    if (FAILED(CoCreateInstance(&CLSID_ShellLink, NULL, CLSCTX_INPROC_SERVER, &IID_IShellLinkW, (void**)&link))) return 1;
    IShellLinkW_QueryInterface(link, &IID_IPersistFile, (void**)&file);
    if (FAILED(IPersistFile_Load(file, path, STGM_READ))) return 1;
    IShellLinkW_GetPath(link, target, 1024, NULL, 0);
    IShellLinkW_GetWorkingDirectory(link, folder, 1024);
    char text[4096];
    WideCharToMultiByte(CP_UTF8, 0, target, -1, text, sizeof(text), NULL, NULL);
    puts(text);
    WideCharToMultiByte(CP_UTF8, 0, folder, -1, text, sizeof(text), NULL, NULL);
    puts(text);
    return 0;
}

static int registry(const wchar_t* name) {
    wchar_t value[1024];
    char text[4096];
    DWORD size = sizeof(value);
    if (RegGetValueW(HKEY_CURRENT_USER, L"Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\CeroClient", name, RRF_RT_REG_SZ, NULL, value, &size)) return 1;
    WideCharToMultiByte(CP_UTF8, 0, value, -1, text, sizeof(text), NULL, NULL);
    return puts(text) < 0;
}

static int folder(int id) {
    wchar_t path[MAX_PATH];
    char text[1024];
    if (FAILED(SHGetFolderPathW(NULL, id, NULL, 0, path))) return 1;
    WideCharToMultiByte(CP_UTF8, 0, path, -1, text, sizeof(text), NULL, NULL);
    return puts(text) < 0;
}

int wmain(int count, wchar_t** args) {
    const wchar_t* command = count > 1 ? args[1] : L"";
    if (!wcscmp(command, L"shortcut")) return shortcut(args[2]);
    if (!wcscmp(command, L"registry")) return registry(args[2]);
    if (!wcscmp(command, L"open")) return (INT_PTR)ShellExecuteW(NULL, NULL, args[2], NULL, NULL, SW_SHOW) > 32 ? 0 : 1;
    if (!wcscmp(command, L"desktop")) return folder(CSIDL_DESKTOPDIRECTORY);
    if (!wcscmp(command, L"programs")) return folder(CSIDL_PROGRAMS);

    HWND window = FindWindowW(NULL, L"CeroClient");
    if (!wcscmp(command, L"visible")) return window && IsWindowVisible(window) ? 0 : 1;
    if (!window) return 1;
    if (!wcscmp(command, L"picture")) return picture(window, args[2]);
    if (!wcscmp(command, L"click")) {
        RECT area;
        GetClientRect(window, &area);
        POINT place = {_wtoi(args[2]) * area.right / 420, _wtoi(args[3]) * area.bottom / 320};
        ClientToScreen(window, &place);
        SetForegroundWindow(window);
        SetCursorPos(place.x, place.y);
        Sleep(150);
        mouse_event(MOUSEEVENTF_LEFTDOWN, 0, 0, 0, 0);
        Sleep(50);
        mouse_event(MOUSEEVENTF_LEFTUP, 0, 0, 0, 0);
        return 0;
    }
    return 2;
}
