#!/usr/bin/env python3
"""Tests the Windows installer: python3 tests/installer/windows.py

On the Windows runner of the CI, or on Linux with Wine, mingw-w64 and kwin_wayland. It is built with the address of a
fake release server, and the bootstrapper is replaced by a small program. The pictures go to tests/out/windows.
"""
import hashlib
import io
import os
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
HERE = os.path.join(ROOT, "tests", "installer")
OUT = os.path.join(ROOT, "tests", "out", "windows")
WORK = os.path.join(OUT, "work")
WINE = sys.platform != "win32"
PORT = 28654
PACKAGE = "CeroClient-bootstrapper-windows-x86_64.zip"
KEY = r"HKCU\Software\Microsoft\Windows\CurrentVersion\Uninstall\CeroClient"
INSTALLER, HAND = os.path.join(WORK, "cero-installer.exe"), os.path.join(WORK, "hand.exe")
Y, LEFT, MIDDLE, RIGHT, CLOSE = 279, 150, 210, 260, (394, 26)
failures = 0


def check(ok, what):
    global failures
    failures += not ok
    print("ok    " if ok else "FAILED", what, flush=True)
    if os.environ.get("CI"):
        print(f"::notice title=Windows installer::ok: {what}" if ok else f"::error title=Windows installer::FAILED: {what}", flush=True)
    return ok


def wait(ready, seconds=15):
    end = time.time() + seconds
    while time.time() < end:
        if ready():
            return True
        time.sleep(0.2)
    return False


class Server(BaseHTTPRequestHandler):
    files, slow, damaged = {}, False, False

    def log_message(self, *_):
        pass

    def do_GET(self):
        name = self.path.strip("/")
        if name.startswith("old/"):
            name = name[4:]
        else:
            # Like GitHub, which sends to another address.
            self.send_response(302)
            self.send_header("Location", "/old/" + name)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        data = Server.files.get(name)
        self.send_response(200 if data else 404)
        self.send_header("Content-Length", str(len(data or b"")))
        self.end_headers()
        if data and Server.damaged and name == PACKAGE:
            data = data[:-1] + bytes([data[-1] ^ 1])
        for i in range(0, len(data or b""), 200_000):
            try:
                self.wfile.write(data[i:i + 200_000])
            except OSError:
                return
            if Server.slow and name == PACKAGE:
                time.sleep(0.1)


def serve():
    server = ThreadingHTTPServer(("127.0.0.1", PORT), Server)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server


def publish(version):
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w", zipfile.ZIP_DEFLATED) as z:
        z.write(os.path.join(WORK, f"started{version}.exe"), "ceroclient-bootstrapper.exe")
        z.writestr("husk.dll", os.urandom(6_000_000))
    Server.files = {PACKAGE: data.getvalue(), "checksums.txt": f"{hashlib.sha256(data.getvalue()).hexdigest()}  {PACKAGE}\n".encode()}


def command(*args):
    return ["wine", *args] if WINE else list(args)


def hand(*args):
    done = subprocess.run(command(HAND, *map(str, args)), capture_output=True)
    return done.returncode == 0, done.stdout.decode("utf-8").splitlines()


def here(path):
    """A path of Windows, for Python."""
    return subprocess.check_output(["winepath", "-u", path], text=True, stderr=subprocess.DEVNULL).strip() if WINE else path


def there(path):
    return subprocess.check_output(["winepath", "-w", path], text=True, stderr=subprocess.DEVNULL).strip() if WINE else path


def variable(name):
    return subprocess.run(command("cmd", "/u", "/c", f"echo %{name}%"), capture_output=True).stdout.decode("utf-16-le").strip()


def registry(name):
    return "".join(hand("registry", name)[1])


def registered():
    return subprocess.run(command("reg", "query", KEY), capture_output=True).returncode == 0


def open_window(name, args=(INSTALLER,)):
    process = subprocess.Popen(command(*args), stdout=open(os.path.join(OUT, name + ".log"), "w"), stderr=subprocess.STDOUT, cwd=WORK)
    check(wait(lambda: hand("visible")[0], 30), f"{name}: the window opens")
    time.sleep(0.7)
    picture(name)
    return process


def picture(name):
    hand("picture", there(os.path.join(OUT, name + ".bmp")) if WINE else os.path.join(OUT, name + ".bmp"))


def closed(process):
    try:
        return process.wait(20)
    except subprocess.TimeoutExpired:
        process.kill()
        return "still running"


def scenario():
    local, roaming = variable("LOCALAPPDATA"), variable("APPDATA")
    folder, data = os.path.join(here(local), "CeroClient"), os.path.join(here(roaming), ".ceroclient")
    links = [os.path.join(here(hand(name)[1][0]), "CeroClient.lnk") for name in ("desktop", "programs")]
    old_menu = os.path.join(os.path.dirname(links[1]), "CeroClient")
    notes, stay = os.path.join(here(roaming), "started"), os.path.join(here(roaming), "stay")
    started = lambda: open(notes).read().split() if os.path.exists(notes) else []
    content = lambda place: sorted(os.listdir(place)) if os.path.isdir(place) else []
    expected = sorted(["ceroclient-bootstrapper.exe", "husk.dll", "icon.ico", "uninstall.exe", PACKAGE + ".sha256"])

    # The first time, closed before the end and then for good.
    publish(1)
    Server.slow = True
    process = open_window("welcome")
    hand("click", MIDDLE, Y)
    time.sleep(1)
    picture("download")
    hand("click", *CLOSE)
    check(closed(process) == 0 and not content(folder) and not started(), f"closed during the download: nothing installed {content(folder)}")
    Server.slow = False
    Server.damaged = True
    process = open_window("again")
    hand("click", MIDDLE, Y)
    time.sleep(2)
    picture("damaged")
    check(not [f for f in content(folder)], f"damaged file: nothing installed {content(folder)}")
    Server.damaged = False
    hand("click", RIGHT, Y)
    check(closed(process) == 0 and wait(lambda: started() == ["1"]), f"then installed, and the bootstrapper starts {started()}")
    check(content(folder) == expected, f"files: {content(folder)}")
    for link in links:
        lines = hand("shortcut", there(link))[1]
        check(lines == [local + r"\CeroClient\ceroclient-bootstrapper.exe", local + r"\CeroClient"], f"shortcut {lines}")
    hand("open", there(links[0]))
    check(wait(lambda: started() == ["1", "1"]), "which starts it")
    check(registry("DisplayName") == "CeroClient" and registry("InstallLocation") == local + r"\CeroClient"
          and registry("UninstallString") == f'"{local}\\CeroClient\\uninstall.exe" --uninstall', f"in the installed applications: {registry('UninstallString')}")

    # Again, while the bootstrapper runs.
    open(stay, "w").close()
    hand("open", there(links[1]))
    wait(lambda: len(started()) == 3)
    publish(2)
    process = open_window("installed")
    hand("click", RIGHT, Y)
    check(closed(process) == 0 and wait(lambda: started()[-1] == "2"), "reinstalled while the bootstrapper is running")
    os.remove(stay)
    time.sleep(1)

    # The uninstaller of the installed applications.
    os.makedirs(os.path.join(data, "instances", "world"), exist_ok=True)
    for name in ("account.json", "settings.json", "CeroClient.exe", "assets.dat", "husk.dll", "libcurl-4.dll",
                 "CeroClient-windows-x86_64.zip.sha256", "CeroClient_windows_dll.zip.sha256"):
        open(os.path.join(data, name), "w").write("x")
    process = open_window("remove", (local + r"\CeroClient\uninstall.exe", "--uninstall"))
    hand("click", RIGHT, Y)
    check(wait(lambda: not os.path.exists(folder)), f"uninstalled: {content(folder)}")
    time.sleep(0.5)
    picture("removed")
    check(content(data) == ["account.json", "instances", "settings.json"], f"without the data of the player: {content(data)}")
    check(not registered() and not any(map(os.path.exists, links)), "no more shortcuts, nor installed application")
    hand("click", MIDDLE, Y)
    check(wait(lambda: not hand("visible")[0]) and closed(process) == 0, "and the window closes")

    # What the previous installer left, in a folder of the player.
    games = os.path.join(here(local), "Games é")
    for place in (games, old_menu):
        os.makedirs(place)
    for name in ("ceroclient-bootstrapper.exe", "husk.dll", "uninstall.exe", "icon.ico", "save of the player.txt"):
        open(os.path.join(games, name), "w").write("x")
    for path in (links[0], os.path.join(old_menu, "CeroClient.lnk"), os.path.join(old_menu, "uninstaller.lnk")):
        open(path, "w").write("x")
    subprocess.run(command("reg", "add", KEY, "/v", "InstallLocation", "/d", local + r"\Games é", "/f"), capture_output=True)
    subprocess.run(command("reg", "add", KEY, "/v", "DisplayVersion", "/d", "3.2.17F", "/f"), capture_output=True)
    count = len(started())
    process = open_window("previous")
    hand("click", RIGHT, Y)
    check(closed(process) == 0 and wait(lambda: len(started()) == count + 1), "replaces the previous installer")
    check(content(games) == ["save of the player.txt"], f"without touching the files of the player: {content(games)}")
    check(content(folder) == expected and not os.path.exists(old_menu) and not registry("DisplayVersion"), "only one CeroClient left")
    process = open_window("last", (local + r"\CeroClient\uninstall.exe", "--uninstall"))
    hand("click", RIGHT, Y)
    check(wait(lambda: not registered() and not os.path.exists(folder)), "uninstalled again")
    time.sleep(0.5)
    hand("click", MIDDLE, Y)
    closed(process)


def build():
    gcc = "x86_64-w64-mingw32-gcc" if WINE else "gcc"
    shutil.rmtree(OUT, ignore_errors=True)
    os.makedirs(WORK)
    subprocess.run([gcc, "-O1", "-w", "-municode", "-o", HAND, os.path.join(HERE, "hand.c"), "-lole32", "-lshell32", "-lgdi32", "-luuid", "-ladvapi32"], check=True)
    for version in "12":
        subprocess.run([gcc, "-O1", "-w", "-mwindows", f'-DVERSION="{version}"', "-o", os.path.join(WORK, f"started{version}.exe"),
                        os.path.join(HERE, "started.c")], check=True)
    built = os.path.join(ROOT, "installer", "cero-installer.exe")
    kept = built + ".kept"
    if os.path.exists(built):
        os.replace(built, kept)
    try:
        subprocess.run([sys.executable, os.path.join(ROOT, "installer", "build_installer.py"), "windows", f"-d:releases=http://127.0.0.1:{PORT}"], check=True)
        shutil.move(built, INSTALLER)
    finally:
        if os.path.exists(kept):
            os.replace(kept, built)


def main():
    if "--inside" in sys.argv:
        serve()
        scenario()
        print(failures, "failure(s)")
        return
    if WINE:
        build()
        with tempfile.TemporaryDirectory(prefix="cero-screen-") as runtime:
            log, script = os.path.join(OUT, "log.txt"), os.path.join(runtime, "start.sh")
            # A name that is not in ASCII.
            env = {**os.environ, "XDG_RUNTIME_DIR": runtime, "WINEPREFIX": os.path.join(WORK, "wine"), "USER": "Zoé", "USERNAME": "Zoé",
                   "WINEDEBUG": "-all", "WINEDLLOVERRIDES": "winemenubuilder.exe=d;mscoree=d;mshtml=d"}
            for name in ("WAYLAND_DISPLAY", "DISPLAY"):
                env.pop(name, None)
            with open(script, "w") as f:
                f.write(f'#!/bin/sh\nunset WAYLAND_DISPLAY\nwineboot -i > /dev/null 2>&1\n"{sys.executable}" -B "{os.path.abspath(__file__)}" --inside > "{log}" 2>&1\nwineserver -k\n')
            os.chmod(script, 0o755)
            subprocess.run(["dbus-run-session", "kwin_wayland", "--virtual", "--no-lockscreen", "--xwayland", "--width", "1000", "--height", "800",
                            "--exit-with-session", script], env=env, timeout=300, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        text = open(log).read()
        print(text, end="")
        shutil.rmtree(WORK, ignore_errors=True)
        sys.exit(0 if text.endswith("\n0 failure(s)\n") else 1)
    if not os.environ.get("CI") or registered():
        sys.exit("This test installs and removes CeroClient: only for the CI.")
    build()
    serve()
    try:
        scenario()
    finally:
        print(failures, "failure(s)")
        shutil.rmtree(WORK, ignore_errors=True)
    sys.exit(failures > 0)


if __name__ == "__main__":
    main()
