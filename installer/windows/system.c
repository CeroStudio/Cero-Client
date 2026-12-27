#define COBJMACROS
#define UNICODE
#define _UNICODE
#undef _WIN32_WINNT
#define _WIN32_WINNT 0x0A00

#include <windows.h>
#include <bcrypt.h>
#include <initguid.h>
#include <knownfolders.h>
#include <shlobj.h>
#include <winhttp.h>

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <wchar.h>

#include "system.h"

#define ENTRY L"Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\CeroClient"
#define LONGEST 2048

static int wide(const char* text, wchar_t* out) {
    out[0] = 0;
    return MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, text, -1, out, LONGEST) > 0;
}

static unsigned long failure(void) {
    const DWORD error = GetLastError();
    return error ? error : ERROR_GEN_FAILURE;
}

/* --- Download --- */

static unsigned long receive(HINTERNET request, CeroGive give, CeroMoved moved, void* target) {
    DWORD status = 0, size = sizeof(status);
    if (!WinHttpSendRequest(request, WINHTTP_NO_ADDITIONAL_HEADERS, 0, WINHTTP_NO_REQUEST_DATA, 0, 0, 0) ||
        !WinHttpReceiveResponse(request, NULL) ||
        !WinHttpQueryHeaders(request, WINHTTP_QUERY_STATUS_CODE | WINHTTP_QUERY_FLAG_NUMBER, NULL, &status, &size, NULL)) return failure();
    if (status != 200) return status;

    wchar_t written[32] = L"";
    size = sizeof(written);
    if (!WinHttpQueryHeaders(request, WINHTTP_QUERY_CONTENT_LENGTH, NULL, written, &size, NULL)) written[0] = 0;
    const unsigned long long total = wcstoull(written, NULL, 10);
    unsigned long long done = 0;
    char buffer[32 * 1024];
    for (;;) {
        DWORD count = 0;
        if (!WinHttpReadData(request, buffer, sizeof(buffer), &count)) return failure();
        if (count == 0) break;
        give(target, buffer, count);
        done += count;
        if (moved(target, total ? (double)done / (double)total : 0)) return ERROR_CANCELLED;
    }
    return total && done != total ? ERROR_WINHTTP_CONNECTION_ERROR : 0;
}

unsigned long cero_download(const char* address, const char* agent, CeroGive give, CeroMoved moved, void* target) {
    wchar_t url[LONGEST], name[LONGEST], host[256];
    if (!wide(address, url) || !wide(agent, name)) return failure();
    URL_COMPONENTS parts = {0};
    parts.dwStructSize = sizeof(parts);
    parts.lpszHostName = host;
    parts.dwHostNameLength = ARRAYSIZE(host);
    parts.dwUrlPathLength = (DWORD)-1;
    if (!WinHttpCrackUrl(url, 0, 0, &parts)) return failure();

    /* With the proxy of the system. */
    HINTERNET session = WinHttpOpen(name, WINHTTP_ACCESS_TYPE_AUTOMATIC_PROXY, WINHTTP_NO_PROXY_NAME, WINHTTP_NO_PROXY_BYPASS, 0);
    if (!session) return failure();
    WinHttpSetTimeouts(session, 20000, 20000, 20000, 20000);
    unsigned long error = 0;
    HINTERNET connection = WinHttpConnect(session, host, parts.nPort, 0), request = NULL;
    if (connection)
        request = WinHttpOpenRequest(connection, L"GET", parts.lpszUrlPath, NULL, WINHTTP_NO_REFERER, WINHTTP_DEFAULT_ACCEPT_TYPES,
                                     parts.nScheme == INTERNET_SCHEME_HTTPS ? WINHTTP_FLAG_SECURE : 0);
    error = request ? receive(request, give, moved, target) : failure();
    if (request) WinHttpCloseHandle(request);
    if (connection) WinHttpCloseHandle(connection);
    WinHttpCloseHandle(session);
    return error;
}

/* --- Files --- */

unsigned long cero_sha256(const void* data, size_t size, char hash[65]) {
    BCRYPT_ALG_HANDLE algorithm = NULL;
    BCRYPT_HASH_HANDLE state = NULL;
    UCHAR found[32];
    NTSTATUS status = BCryptOpenAlgorithmProvider(&algorithm, BCRYPT_SHA256_ALGORITHM, NULL, 0);
    if (status >= 0) status = BCryptCreateHash(algorithm, &state, NULL, 0, NULL, 0, 0);
    if (status >= 0) status = BCryptHashData(state, (PUCHAR)data, (ULONG)size, 0);
    if (status >= 0) status = BCryptFinishHash(state, found, sizeof(found), 0);
    if (state) BCryptDestroyHash(state);
    if (algorithm) BCryptCloseAlgorithmProvider(algorithm, 0);
    if (status < 0) return (unsigned long)status;
    for (int i = 0; i < 32; ++i) snprintf(hash + 2 * i, 3, "%02x", found[i]);
    return 0;
}

unsigned long cero_shortcut(const char* path, const char* program, const char* folder, const char* icon) {
    wchar_t file[LONGEST], target[LONGEST], place[LONGEST], picture[LONGEST];
    if (!wide(path, file) || !wide(program, target) || !wide(folder, place) || !wide(icon, picture)) return failure();
    const HRESULT started = CoInitializeEx(NULL, COINIT_APARTMENTTHREADED);
    IShellLinkW* link = NULL;
    IPersistFile* saved = NULL;
    HRESULT result = CoCreateInstance(&CLSID_ShellLink, NULL, CLSCTX_INPROC_SERVER, &IID_IShellLinkW, (void**)&link);
    if (SUCCEEDED(result)) result = IShellLinkW_SetPath(link, target);
    if (SUCCEEDED(result)) result = IShellLinkW_SetWorkingDirectory(link, place);
    if (SUCCEEDED(result)) result = IShellLinkW_SetIconLocation(link, picture, 0);
    if (SUCCEEDED(result)) result = IShellLinkW_QueryInterface(link, &IID_IPersistFile, (void**)&saved);
    if (SUCCEEDED(result)) result = IPersistFile_Save(saved, file, TRUE);
    if (saved) IPersistFile_Release(saved);
    if (link) IShellLinkW_Release(link);
    if (SUCCEEDED(started)) CoUninitialize();
    return SUCCEEDED(result) ? 0 : (unsigned long)result;
}

unsigned long cero_folder(const char* name, char* path, int size) {
    PWSTR found = NULL;
    const KNOWNFOLDERID* id = strcmp(name, "desktop") == 0 ? &FOLDERID_Desktop : &FOLDERID_Programs;
    const HRESULT result = SHGetKnownFolderPath(id, KF_FLAG_CREATE, NULL, &found);
    unsigned long error = SUCCEEDED(result) ? 0 : (unsigned long)result;
    if (!error && !WideCharToMultiByte(CP_UTF8, 0, found, -1, path, size, NULL, NULL)) error = failure();
    CoTaskMemFree(found);
    return error;
}

/* --- Installed applications --- */

unsigned long cero_register(const char* folder, const char* icon, const char* uninstall) {
    /* Without the values of older installers. */
    RegDeleteKeyW(HKEY_CURRENT_USER, ENTRY);
    HKEY key;
    LSTATUS error = RegCreateKeyExW(HKEY_CURRENT_USER, ENTRY, 0, NULL, 0, KEY_SET_VALUE, NULL, &key, NULL);
    if (error) return (unsigned long)error;
    const struct { const wchar_t* name; const char* value; } texts[] = {
        {L"DisplayName", "CeroClient"}, {L"Publisher", "CeroStudio"}, {L"DisplayIcon", icon},
        {L"InstallLocation", folder}, {L"UninstallString", uninstall}};
    for (size_t i = 0; i < ARRAYSIZE(texts) && !error; ++i) {
        wchar_t value[LONGEST];
        if (!wide(texts[i].value, value)) error = (LSTATUS)failure();
        else error = RegSetValueExW(key, texts[i].name, 0, REG_SZ, (const BYTE*)value, (DWORD)((wcslen(value) + 1) * sizeof(wchar_t)));
    }
    const DWORD yes = 1;
    if (!error) error = RegSetValueExW(key, L"NoModify", 0, REG_DWORD, (const BYTE*)&yes, sizeof(yes));
    if (!error) error = RegSetValueExW(key, L"NoRepair", 0, REG_DWORD, (const BYTE*)&yes, sizeof(yes));
    RegCloseKey(key);
    return (unsigned long)error;
}

unsigned long cero_registered(char* folder, int size) {
    wchar_t found[LONGEST];
    DWORD bytes = sizeof(found);
    const LSTATUS error = RegGetValueW(HKEY_CURRENT_USER, ENTRY, L"InstallLocation", RRF_RT_REG_SZ, NULL, found, &bytes);
    if (error) return (unsigned long)error;
    return WideCharToMultiByte(CP_UTF8, 0, found, -1, folder, size, NULL, NULL) ? 0 : failure();
}

unsigned long cero_unregister(void) {
    const LSTATUS error = RegDeleteKeyW(HKEY_CURRENT_USER, ENTRY);
    return error == ERROR_FILE_NOT_FOUND ? 0 : (unsigned long)error;
}
