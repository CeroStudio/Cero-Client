#!/usr/bin/env python3
"""Tests the native interface (Husk) on Linux, after build.py.

    python3 tests/native/run.py [--x11]

The window opens in a virtual screen (kwin_wayland), with a fake account and a fake server.
The pictures of the screens go to tests/out/native.
"""
import glob
import json
import os
import shlex
import shutil
import subprocess
import sys
import threading
import time
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, "tests", "out", "native")
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import server


def flags(*args):
    return shlex.split(subprocess.check_output(["pkg-config", *args], text=True))


def build(lib, exe, source="screens.cpp", *options):
    # Not the objects of sources that no longer exist.
    sources = glob.glob(os.path.join(ROOT, "src", "**", "*.c*"), recursive=True)
    objects = [os.path.join(ROOT, "obj", os.path.splitext(os.path.relpath(s, os.path.join(ROOT, "src")))[0] + ".o")
               for s in sources if s != os.path.join(ROOT, "src", "main.c")]
    subprocess.run(["c++", "-std=c++17", "-O2", "-o", exe, os.path.join(ROOT, "tests", "native", source), *objects,
                    *flags("--libs", "gio-2.0", "libcurl"), "-ldl", *options], check=True)
    shutil.copy2(lib, os.path.dirname(exe))


def skins():
    """The default skins of the game, if a test of the agent already downloaded it."""
    jars = glob.glob(os.path.join(ROOT, "tests", "out", "versions", "*", ".ceroclient", "versions", "1.21.*", "1.21.*.jar"))
    if not jars:
        sys.exit("No Minecraft 1.21 in tests/out/versions: run tests/launch/run.py first")
    found = []
    with zipfile.ZipFile(jars[0]) as jar:
        for i, name in enumerate(["steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny"]):
            variant = "slim" if name in ("alex", "efe", "makena", "noor") else "wide"
            png = jar.read(f"assets/minecraft/textures/entity/player/{variant}/{name}.png")
            found.append({"id": i + 1, "name": name + ".png", "png": png, "favorite": i == 1, "worn": i == 4,
                          "variant": "slim" if variant == "slim" else "classic"})
    return found


def main():
    x11 = "--x11" in sys.argv
    shutil.rmtree(OUT, ignore_errors=True)
    home = os.path.join(OUT, "home")
    runtime = os.path.join(OUT, "run")
    os.makedirs(os.path.join(home, ".ceroclient"))
    os.makedirs(runtime, mode=0o700)
    exe = os.path.join(OUT, "screens")
    build(os.path.join(ROOT, "bin", "linux", "client", "libhusk.so"), exe, "screens.cpp", "-Wl,--wrap=bridge_send_to_game")

    data = skins()
    # What the launcher keeps of the list of Mojang, which it cannot reach here.
    with open(os.path.join(home, ".ceroclient", "version_manifest.json"), "w") as f:
        names = ["26.4.1", "26.1.2", *(f"1.21.{i}" for i in range(11, 0, -1)), "1.21", "1.20.6", "1.19.4", "1.18.2", "1.17.1", "1.16.5", "1.15.2",
                 "1.14.4", "1.13.2", "1.12.2", "1.11.2", "1.10.2", "1.9.4", "1.8.9", "1.7.10", "1.6.4"]
        json.dump({"latest": {"release": names[0]}, "versions": [{"id": name, "type": "release"} for name in names]}, f)
    for name in ("26.4.1", "1.21.4", "1.8.9"):
        os.makedirs(os.path.join(home, ".ceroclient", "versions", name))
        open(os.path.join(home, ".ceroclient", "versions", name, name + ".jar"), "w").close()
    with open(os.path.join(home, ".ceroclient", "account.json"), "w") as f:
        json.dump({"name": "Testeur", "uuid": "0" * 32, "mc_token": server.TOKEN, "ms_refresh": "none",
                   "saved_at": time.time()}, f)
    with open(os.path.join(home, ".ceroclient", "settings.json"), "w") as f:
        json.dump({"lang": "fr"}, f)
    with open(os.path.join(home, ".ceroclient", "skin.png"), "wb") as f:
        f.write(data[4]["png"])

    api = server.start(data)
    threading.Thread(target=api.serve_forever, daemon=True).start()
    proxy = f"http://127.0.0.1:{api.server_port}"
    env = {**os.environ, "HOME": home, "XDG_RUNTIME_DIR": runtime, "http_proxy": proxy, "https_proxy": proxy, "no_proxy": "", "CERO_API": proxy, "CERO_MOJANG": proxy, "CERO_TEXTURES": proxy, "CERO_LABY": proxy}
    for name in ("WAYLAND_DISPLAY", "DISPLAY"):
        env.pop(name, None)
    assets = os.path.join(ROOT, "bin", "assets", "assets.dat")
    result = os.path.join(OUT, "result")
    command = f"{shlex.join([exe, assets, OUT])} > {shlex.quote(OUT)}/log.txt 2>&1; echo $? > {shlex.quote(result)}"
    script = os.path.join(OUT, "start.sh")
    with open(script, "w") as f:
        # Xwayland is the only one left with --x11.
        f.write("#!/bin/sh\n" + ("unset WAYLAND_DISPLAY\n" if x11 else "") + command + "\n")
    os.chmod(script, 0o755)
    subprocess.run(["dbus-run-session", "kwin_wayland", "--virtual", "--no-lockscreen", *(["--xwayland"] if x11 else []), "--width", "1920", "--height", "1080",
                    "--exit-with-session", script], env=env, timeout=90, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    with open(os.path.join(OUT, "log.txt"), encoding="utf-8", errors="replace") as f:
        lines = f.read().splitlines()
    print("\n".join(line for line in lines if not any(word in line for word in ("[TRAY]", "Assets", "not found"))))
    code = int(open(result).read()) if os.path.exists(result) else 1
    asked = api.RequestHandlerClass.requests
    uploads = [one for one in asked if one.startswith("POST /api/library/skins?")]
    for what, ok in (("the token stays with our server and Mojang", not server.Handler.leaked),
                     ("laby.net is only asked by the tab, and again after an error", sum("/api/v3/" in one for one in asked) == 2),
                     ("an old skin of the library is not sent again", uploads == ["POST /api/library/skins?variant=classic"]),
                     ("the cape changes at Mojang", {"PUT /minecraft/profile/capes/active", "DELETE /minecraft/profile/capes/active"} <= set(asked)),
                     ("Mojang is not asked too often", asked.count("GET /minecraft/profile") == 1)):
        print("ok    " if ok else "FAILED", what)
        code = code or int(not ok)
    sys.exit(code)


if __name__ == "__main__":
    main()
