#!/usr/bin/env python3
"""Tests the bootstrapper on Linux: python3 tests/bootstrapper/run.py

It is built with the address of a fake release server, and its window opens in a virtual screen. The launcher
is replaced by a script. The pictures go to tests/out/bootstrapper. Needs kwin_wayland,
Xwayland, import, and a finished build of Husk (python3 build.py).
"""
import ctypes
import glob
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
OUT = os.path.join(ROOT, "tests", "out", "bootstrapper")
PORT = 28654
SCREEN = ":94"
HUSK = os.path.join(ROOT, "bin", "linux", "client", "libhusk.so")
CLIENT, OWN = "CeroClient-linux-x86_64.zip", "CeroClient-bootstrapper-linux-x86_64.zip"
# Middle of the buttons, for a window of 420x320 in the middle of 800x600.
Y, LEFT, RIGHT, CLOSE = 419, 325, 478, (584, 166)
failures = 0


def check(ok, what):
    global failures
    failures += not ok
    print("ok    " if ok else "FAILED", what, flush=True)


def archive(files):
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w", zipfile.ZIP_DEFLATED) as z:
        for name, content in files.items():
            z.writestr(name, content)
    return data.getvalue()


class Releases:
    """What GitHub gives, and how."""

    def __init__(self, bootstrapper):
        self.bootstrapper = bootstrapper
        self.husk = open(HUSK, "rb").read()
        self.slow = self.damaged = False
        self.delay = 0
        self.asked = []
        self.http = None
        self.publish(1)
        self.start()

    def publish(self, version, launcher=None):
        launcher = launcher or f'#!/bin/sh\necho {version} >> "$HOME/started"\n'
        self.files = {CLIENT: archive({"CeroClient": launcher, "libhusk.so": self.husk, "assets.dat": f"assets {version} " + os.urandom(400_000).hex()}),
                      OWN: archive({"ceroclient-bootstrapper": self.bootstrapper, "libhusk.so": self.husk})}
        self.files["checksums.txt"] = "".join(f"{hashlib.sha256(d).hexdigest()}  {n}\n" for n, d in self.files.items()).encode()

    def start(self):
        releases = self

        class Handler(BaseHTTPRequestHandler):
            def do_HEAD(self):
                self.do_GET(False)

            def do_GET(self, body=True):
                name = self.path[1:]
                data = releases.files[name]
                if body:
                    releases.asked.append(name)
                if name == "checksums.txt":
                    time.sleep(releases.delay)
                elif releases.damaged:
                    data = data[:-1] + b"?"
                self.send_response(200)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                step = 262144 if releases.slow else len(data)
                try:
                    for i in range(0, len(data) if body else 0, step):
                        self.wfile.write(data[i:i + step])
                        time.sleep(0.1 if releases.slow else 0)
                except OSError:
                    pass

            def log_message(self, *_):
                pass

        ThreadingHTTPServer.allow_reuse_address = True
        self.http = ThreadingHTTPServer(("127.0.0.1", PORT), Handler)
        threading.Thread(target=self.http.serve_forever, daemon=True).start()

    def stop(self):
        self.http.shutdown()
        self.http.server_close()


class Mouse:
    def __init__(self):
        self.x11, self.test = ctypes.CDLL("libX11.so.6"), ctypes.CDLL("libXtst.so.6")
        self.x11.XOpenDisplay.restype = ctypes.c_void_p
        self.display = ctypes.c_void_p(self.x11.XOpenDisplay(SCREEN.encode()))

    def click(self, x, y):
        self.test.XTestFakeMotionEvent(self.display, -1, x, y, 0)
        self.x11.XFlush(self.display)
        time.sleep(0.2)
        for down in (1, 0):
            self.test.XTestFakeButtonEvent(self.display, 1, down, 0)
            self.x11.XFlush(self.display)
            time.sleep(0.05)


def picture(name):
    path = os.path.join(OUT, name + ".png")
    subprocess.run(["import", "-window", "root", "-display", SCREEN, path], check=True, stderr=subprocess.DEVNULL)
    return path


def window():
    """Is there something on the virtual screen?"""
    colors = subprocess.check_output(["identify", "-format", "%k", picture("last")])
    return int(colors) > 1


class Player:
    def __init__(self, folder, name, exe, language="fr-fr", husk=True):
        self.home = os.path.join(folder, name)
        self.bin = os.path.join(self.home, ".ceroclient")
        self.tools = os.path.join(self.home, "tools")
        os.makedirs(self.bin)
        os.makedirs(self.tools)
        self.exe = shutil.copy2(exe, self.bin)
        if husk:
            shutil.copy2(HUSK, self.bin)
        with open(os.path.join(self.bin, "settings.json"), "w") as f:
            f.write('{"lang": "%s"}' % language)

    def start(self, screen=True, env=None):
        env = {**os.environ, "HOME": self.home, "PATH": self.tools + ":" + os.environ["PATH"], "DISPLAY": SCREEN, **(env or {})}
        for name in ("WAYLAND_DISPLAY", "WAYLAND_SOCKET", *([] if screen else ["DISPLAY"])):
            env.pop(name, None)
        self.process = subprocess.Popen([self.exe], env=env, stdin=subprocess.DEVNULL, stdout=open(os.path.join(self.home, "log"), "a"),
                                        stderr=subprocess.STDOUT)
        return self

    def end(self):
        try:
            code = self.process.wait(20)
        except subprocess.TimeoutExpired:
            self.process.kill()
            return "still running"
        time.sleep(0.2)
        return code

    def started(self):
        path = os.path.join(self.home, "started")
        return open(path).read().split() if os.path.exists(path) else []

    def assets(self):
        return open(os.path.join(self.bin, "assets.dat")).read(8)

    def leftovers(self):
        return [os.path.basename(p) for end in ("*.part", "*.new", "*.cero-old", "*.zip") for p in glob.glob(os.path.join(self.bin, end))]


def scenarios(folder, exe, releases, mouse):
    # First installation.
    releases.slow = True
    alice = Player(folder, "alice", exe).start()
    time.sleep(1.2)
    picture("download")
    check(window(), "first start: the window shows the download")
    check(alice.end() == 0 and alice.started() == ["1"], "then the launcher starts")
    check(not alice.leftovers() and not window(), f"nothing left behind {alice.leftovers()}")
    releases.slow = False

    releases.asked.clear()
    begin = time.time()
    alice.start().end()
    check(alice.started() == ["1", "1"] and time.time() - begin < 1.2, f"up to date: starts at once ({time.time() - begin - 0.2:.2f} s)")
    check(releases.asked == ["checksums.txt"], "without downloading anything")

    releases.delay = 3
    alice.start()
    time.sleep(2.4)
    picture("check")
    check(window(), "slow server: the window says that it searches")
    check(alice.end() == 0 and len(alice.started()) == 3, "and the launcher starts")
    releases.delay = 0

    # An update while the previous launcher still runs.
    shutil.copy2("/usr/bin/sleep", os.path.join(alice.bin, "CeroClient"))
    running = subprocess.Popen([os.path.join(alice.bin, "CeroClient"), "30"])
    releases.publish(2)
    check(alice.start().end() == 0 and alice.started()[-1] == "2" and alice.assets() == "assets 2", "update while the launcher is running")
    running.kill()
    running.wait()

    os.remove(os.path.join(alice.bin, "CeroClient"))
    check(alice.start().end() == 0 and alice.started()[-1] == "2", "launcher deleted: installed again")

    # The previous bootstrapper kept the archive.
    os.remove(os.path.join(alice.bin, CLIENT + ".sha256"))
    open(os.path.join(alice.bin, CLIENT), "wb").write(releases.files[CLIENT])
    releases.asked.clear()
    alice.start().end()
    check(releases.asked == ["checksums.txt"] and not alice.leftovers(), "archive of an older version: recognized, then deleted")

    # Damaged file.
    releases.publish(3)
    releases.damaged = True
    alice.start()
    time.sleep(1.5)
    picture("damaged")
    count = len(alice.started())
    mouse.click(LEFT, Y)
    check(alice.end() == 0 and alice.started()[count:] == ["2"] and alice.assets() == "assets 2", "damaged file: the previous version can start")
    releases.damaged = False

    # Closed during the download.
    releases.slow = True
    alice.start()
    time.sleep(1)
    count = len(alice.started())
    mouse.click(*CLOSE)
    check(alice.end() == 0 and len(alice.started()) == count, "window closed: nothing starts")
    check(alice.assets() == "assets 2" and not alice.leftovers(), "and nothing changed")
    releases.slow = False

    # Folder that cannot be written.
    os.chmod(alice.bin, 0o500)
    alice.start()
    time.sleep(1.5)
    picture("files")
    os.chmod(alice.bin, 0o700)
    mouse.click(RIGHT, Y)
    check(alice.end() == 0 and alice.started()[-1] == "3", "folder without right, then retry")

    # Without Internet.
    releases.stop()
    begin = time.time()
    check(alice.start().end() == 0 and alice.started()[-1] == "3" and time.time() - begin < 2, "without Internet, the launcher starts")
    bruno = Player(folder, "bruno", exe, "en-us").start()
    time.sleep(1.5)
    picture("offline")
    check(window() and not bruno.started(), "first start without Internet: the window explains")
    releases.start()
    mouse.click(RIGHT - 40, Y)
    check(bruno.end() == 0 and bruno.started() == ["3"], "Internet comes back: retry installs")

    chloe = Player(folder, "chloe", exe)
    check(chloe.start(screen=False).end() == 0 and chloe.started() == ["3"], "computer without screen: installs all the same")

    # Without its window, the bootstrapper still repairs everything.
    emile = Player(folder, "emile", exe, husk=False)
    library = os.path.join(emile.bin, "libhusk.so")
    check(emile.start().end() == 0 and emile.started() == ["3"] and os.path.getsize(library) == os.path.getsize(HUSK), "libhusk missing: installed")
    open(library, "wb").write(b"damaged")
    releases.publish(3)
    check(emile.start().end() == 0 and emile.started() == ["3", "3"] and os.path.getsize(library) == os.path.getsize(HUSK), "libhusk damaged: repaired by the update")

    # A library is missing. pkexec is replaced by a script that notes the command and gives the library.
    work = os.path.join(folder, "library")
    given = os.path.join(work, "given")
    os.makedirs(given)
    open(os.path.join(work, "lib.c"), "w").write("int xdo(void) { return 0; }")
    open(os.path.join(work, "main.c"), "w").write(
        'int xdo(void); int system(const char*); int main(void) { return xdo() + system("echo library >> \\"$HOME/started\\""); }')
    library = os.path.join(work, "libxdo.so.3")
    subprocess.run(["cc", "-shared", "-Wl,-soname,libxdo.so.3", "-o", library, os.path.join(work, "lib.c")], check=True)
    subprocess.run(["cc", "-o", os.path.join(work, "main"), os.path.join(work, "main.c"), library, "-Wl,-rpath," + given], check=True)
    releases.publish(4, open(os.path.join(work, "main"), "rb").read())
    dario = Player(folder, "dario", exe)
    pkexec = os.path.join(dario.tools, "pkexec")
    open(pkexec, "w").write(f'#!/bin/sh\necho "$@" > "$HOME/command"\ncp {library} {given}/\n')
    os.chmod(pkexec, 0o755)
    dario.start()
    time.sleep(2)
    picture("library")
    mouse.click(RIGHT - 20, Y)
    check(dario.end() == 0 and dario.started() == ["library"], "missing library: installed from the window")
    command = open(os.path.join(dario.home, "command")).read().strip() if os.path.exists(os.path.join(dario.home, "command")) else ""
    check("xdo" in command, f"with: {command}")

    # Nothing to choose a file. The programs of the system are hidden, except what the test needs.
    releases.publish(5)
    fanny = Player(folder, "fanny", exe)
    empty = os.path.join(fanny.home, "share")
    os.makedirs(empty)
    pkexec = os.path.join(fanny.tools, "pkexec")
    open(pkexec, "w").write('#!/bin/sh\necho "$@" > "$HOME/command"\n')
    os.chmod(pkexec, 0o755)
    for name in ("sh", "ldd", "bash", "cat", "apt-get", "pacman", "dnf", "zypper", "emerge"):
        if shutil.which(name):
            os.symlink(shutil.which(name), os.path.join(fanny.tools, name))
    alone = {"PATH": fanny.tools, "XDG_DATA_DIRS": empty}
    fanny.start(env=alone)
    time.sleep(2)
    picture("picker")
    mouse.click(RIGHT - 20, Y)
    check(fanny.end() == 0 and fanny.started() == ["5"], "no file picker: installed from the window")
    command = open(os.path.join(fanny.home, "command")).read().strip() if os.path.exists(os.path.join(fanny.home, "command")) else ""
    check("xdg-desktop-portal" in command, f"with: {command}")
    fanny.start(env=alone)
    time.sleep(2)
    mouse.click(LEFT, Y)
    check(fanny.end() == 0 and fanny.started() == ["5", "5"], "or started without it")
    check(fanny.start(env=alone).end() == 0 and len(fanny.started()) == 3, "and never asked again")


def main():
    if "--inside" not in sys.argv:
        shutil.rmtree(OUT, ignore_errors=True)
        os.makedirs(OUT)
        env = {**os.environ, "CERO_RELEASES": f"http://127.0.0.1:{PORT}", "CARGO_TARGET_DIR": os.path.join(ROOT, "bootstrapper", "target", "test")}
        subprocess.run(["cargo", "build", "--release", "--quiet"], cwd=os.path.join(ROOT, "bootstrapper"), env=env, check=True)
        with tempfile.TemporaryDirectory(prefix="cero-screen-") as runtime:
            script, log = os.path.join(runtime, "start.sh"), os.path.join(OUT, "log.txt")
            with open(script, "w") as f:
                f.write(f'#!/bin/sh\n"{sys.executable}" "{os.path.abspath(__file__)}" --inside > "{log}" 2>&1\n')
            os.chmod(script, 0o755)
            env = {**os.environ, "XDG_RUNTIME_DIR": runtime}
            for name in ("WAYLAND_DISPLAY", "DISPLAY"):
                env.pop(name, None)
            subprocess.run(["dbus-run-session", "kwin_wayland", "--virtual", "--no-lockscreen", "--width", "1000", "--height", "800",
                            "--exit-with-session", script], env=env, timeout=110, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        text = open(log).read()
        print(text, end="")
        sys.exit(0 if text.endswith("\n0 failure(s)\n") else 1)

    # A screen of its own in the virtual one: the clicks of the test go there.
    server = subprocess.Popen(["Xwayland", SCREEN, "-geometry", "800x600", "-noreset"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(1.5)
    try:
        exe = os.path.join(ROOT, "bootstrapper", "target", "test", "release", "ceroclient-bootstrapper")
        with tempfile.TemporaryDirectory(prefix="cero-bootstrapper-") as folder:
            scenarios(folder, exe, Releases(open(exe, "rb").read()), Mouse())
    finally:
        server.kill()
    print(failures, "failure(s)")


if __name__ == "__main__":
    main()
