import os
import sys
import subprocess
import shutil
from pathlib import Path
from logger import step, ok, info, fail_

def _platform_label():
    if sys.platform == "win32":
        return "windows"
    if sys.platform == "darwin":
        return "macos"
    return "linux/bsd"

def run():
    step(f"Building local launcher ({_platform_label()})")

    env = os.environ.copy()

    src_dir = Path("src")
    sources = sorted([str(p) for p in src_dir.rglob("*") if p.suffix in [".c", ".cpp"]])

    if sys.platform == "win32":
        sources = [s.replace("\\", "/") for s in sources]

    if not sources:
        fail_("No C/C++ sources found in src/")
    ok(f"{len(sources)} sources detected")

    objs = []
    for s in sources:
        obj = s.replace("src/", "obj/").replace(".cpp", ".o").replace(".c", ".o")
        objs.append(obj)
    objs_str = " ".join(objs)

    if sys.platform == "win32":
        win_defs = "-D_WIN32 -DWIN32_LEAN_AND_MEAN -D_WINSOCKAPI_ -D_WIN32_WINNT=0x0601 -DNTDDI_VERSION=0x06010000"

        inc_flags = "-Iinclude"

        if os.path.exists("/usr/lib/libngtcp2_crypto_libressl.a") or os.path.exists("C:/msys64/mingw64/lib/libngtcp2_crypto_libressl.a"):
            curl_static_deps = "-Wl,--start-group -l:libcurl.a -l:libssh2.a -l:libnghttp2.a -l:libnghttp3.a -l:libngtcp2.a -l:libngtcp2_crypto_libressl.a -l:libssl.a -l:libcrypto.a -l:libz.a -l:libzstd.a -l:libbrotlidec.a -l:libbrotlicommon.a -l:libpsl.a -Wl,--end-group"
        else:
            curl_static_deps = "-lcurl -lssl -lcrypto -lssh2 -lnghttp2 -lnghttp3 -lz -lzstd -lbrotlidec -lbrotlicommon -lpsl -lws2_32 -lwldap32 -lcrypt32 -lnormaliz -lsecur32 -liphlpapi"

        win_libs = (
            f"-lws2_32 -lwldap32 -lcrypt32 -lnormaliz -lsecur32 -liphlpapi "
            f"-lole32 -lshlwapi -lversion -ladvapi32 -luser32 "
            f"-lshell32 -lgdi32 -lcomdlg32 -static-libgcc -static-libstdc++ "
            f"-Wl,-Bstatic -lwinpthread -Wl,-Bdynamic "
            f"-ldwmapi -lwininet -lbcrypt -Wl,--defsym=fstat64=_fstat64 -s -Wl,-subsystem,windows"
        )

        TAB = "\t"
        makefile_content = f"""CC       = gcc
CXX      = g++
CFLAGS   = -O2 -std=c11 -MMD -MP {inc_flags} {win_defs} -Wno-unused-function
CXXFLAGS = -O2 -std=c++17 -MMD -MP {inc_flags} {win_defs} -Wno-unused-function
LDFLAGS  = {curl_static_deps} {win_libs}

TARGET   = CeroClient.exe
OBJS     = {objs_str} obj/icon.o

 $(TARGET): $(OBJS)
{TAB}$(CXX) -o $(TARGET) $(OBJS) $(LDFLAGS)

obj/icon.o: src/icon.rc assets/favicon.ico
{TAB}@mkdir -p $(dir $@)
{TAB}windres -Iassets $< $@

obj/%.o: src/%.c
{TAB}@mkdir -p $(dir $@)
{TAB}$(CC) $(CFLAGS) -c $< -o $@

obj/%.o: src/%.cpp
{TAB}@mkdir -p $(dir $@)
{TAB}$(CXX) $(CXXFLAGS) -c $< -o $@

-include $(OBJS:.o=.d)
"""
    elif sys.platform == "darwin":
        brew_prefix = "/opt/homebrew" if os.path.exists("/opt/homebrew") else "/usr/local"

        inc_flags = f"-Iinclude -I{brew_prefix}/include"
        lib_flags = f"-L{brew_prefix}/lib -lcurl"

        TAB = "\t"
        makefile_content = f"""CC       = clang
CXX      = clang++
CFLAGS   = -O2 -std=c11 -MMD -MP {inc_flags} -Wno-unused-function
CXXFLAGS = -O2 -std=c++17 -MMD -MP {inc_flags} -Wno-unused-function
LDFLAGS  = {lib_flags}

TARGET   = CeroClient
OBJS     = {objs_str}

 $(TARGET): $(OBJS)
{TAB}$(CXX) -o $(TARGET) $(OBJS) $(LDFLAGS)

obj/%.o: src/%.c
{TAB}@mkdir -p $(dir $@)
{TAB}$(CC) $(CFLAGS) -c $< -o $@

obj/%.o: src/%.cpp
{TAB}@mkdir -p $(dir $@)
{TAB}$(CXX) $(CXXFLAGS) -c $< -o $@

-include $(OBJS:.o=.d)
"""
    else:
        pkg_config_path_export = ""
        if "freebsd" in sys.platform:
            bsd_paths = "/usr/local/lib/pkgconfig:/usr/local/libdata/pkgconfig"
            env["PKG_CONFIG_PATH"] = bsd_paths + ":" + env.get("PKG_CONFIG_PATH", "")
            pkg_config_path_export = f"export PKG_CONFIG_PATH={bsd_paths} && "

        tray_cflags = ""
        tray_ldflags = ""
        tray_define = ""

        if subprocess.run(["pkg-config", "--exists", "ayatana-appindicator3-0.1"], env=env).returncode == 0:
            tray_cflags = subprocess.check_output(["pkg-config", "--cflags", "ayatana-appindicator3-0.1"], env=env).decode().strip()
            tray_ldflags = subprocess.check_output(["pkg-config", "--libs", "ayatana-appindicator3-0.1"], env=env).decode().strip()
            tray_define = "-DHAVE_AYATANA"
            info("Tray: Ayatana AppIndicator detected")
        elif subprocess.run(["pkg-config", "--exists", "appindicator3-0.1"], env=env).returncode == 0:
            tray_cflags = subprocess.check_output(["pkg-config", "--cflags", "appindicator3-0.1"], env=env).decode().strip()
            tray_ldflags = subprocess.check_output(["pkg-config", "--libs", "appindicator3-0.1"], env=env).decode().strip()
            tray_define = "-DHAVE_APPINDICATOR"
            info("Tray: AppIndicator detected")
        else:
            info("Tray: NOT detected - disabled")

        # The native interface is loaded while the launcher runs.
        dl_flag = "-ldl" if sys.platform.startswith("linux") else ""

        TAB = "\t"
        makefile_content = f"""CC       = cc
CXX      = c++
CFLAGS   = -O2 -MMD -MP -Iinclude {tray_define} {tray_cflags} $(shell {pkg_config_path_export}pkg-config --cflags libcurl)
CXXFLAGS = -O2 -std=c++17 -MMD -MP -Iinclude $(shell {pkg_config_path_export}pkg-config --cflags gtk+-3.0 libcurl)
LDFLAGS  = $(shell {pkg_config_path_export}pkg-config --libs gtk+-3.0 libcurl) {tray_ldflags} -pthread {dl_flag}

TARGET   = CeroClient
OBJS     = {objs_str}

 $(TARGET): $(OBJS)
{TAB}$(CXX) -o $(TARGET) $(OBJS) $(LDFLAGS)

obj/%.o: src/%.c
{TAB}@mkdir -p $(dir $@)
{TAB}$(CC) $(CFLAGS) -c $< -o $@

obj/%.o: src/%.cpp
{TAB}@mkdir -p $(dir $@)
{TAB}$(CXX) $(CXXFLAGS) -c $< -o $@

-include $(OBJS:.o=.d)
"""

    with open("Makefile", "w") as f:
        f.write(makefile_content.strip() + "\n")
    ok("Makefile generated")

    info("Compiling launcher...")
    if sys.platform == "win32":
        make_cmd = "mingw32-make"
    elif "freebsd" in sys.platform:
        make_cmd = "gmake"
    else:
        make_cmd = "make"

    result = subprocess.run([make_cmd, f"-j{os.cpu_count() or 1}"], env=env)

    if result.returncode != 0:
        fail_("Build failed")

    if os.path.exists("Makefile"):
        os.remove("Makefile")

    if sys.platform == "win32":
        bundle_windows_dlls()


def imported_dlls(binary):
    # objdump translates its output.
    output = subprocess.run(["objdump", "-p", str(binary)], check=True, capture_output=True,
                            text=True, errors="replace", env={**os.environ, "LC_ALL": "C"}).stdout
    return [line.split(":", 1)[1].strip() for line in output.splitlines()
            if line.strip().startswith("DLL Name:")]


def required_dlls(binary, toolchain, system):
    """The DLLs of the toolchain that the binary needs, directly or through
    another one, and those found neither there nor in Windows."""
    available = {p.name.lower(): p for p in Path(toolchain).glob("*.[dD][lL][lL]")}
    needed, missing, seen, queue = [], [], set(), [binary]
    while queue:
        for name in imported_dlls(queue.pop()):
            key = name.lower()
            if key in seen:
                continue
            seen.add(key)
            if key in available:
                needed.append(available[key])
                queue.append(available[key])
            elif not key.startswith(("api-ms-win-", "ext-ms-")) and not (Path(system) / name).exists():
                missing.append(name)
    return needed, missing


def bundle_windows_dlls():
    step("Bundling required DLLs next to CeroClient.exe...")

    # DLLs must come from the toolchain that linked the binary: in CI, MSYS2
    # is not installed in C:/msys64. Their names are read from the binary, since
    # MSYS2 renames them from time to time.
    toolchain = Path(shutil.which("gcc")).parent
    system = Path(os.environ.get("SystemRoot", "C:/Windows")) / "System32"
    needed, missing = required_dlls("CeroClient.exe", toolchain, system)
    if not imported_dlls("CeroClient.exe"):
        fail_("The DLLs that CeroClient.exe needs could not be read")
    if missing:
        fail_(f"CeroClient.exe would not start, DLL(s) not found: {', '.join(missing)}")

    for dll in needed:
        shutil.copy2(dll, dll.name)

    ok(f"{len(needed)} DLL(s) copied beside CeroClient.exe: {', '.join(d.name for d in needed)}")
