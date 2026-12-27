#!/usr/bin/env python3
"""Tests the Linux installer: python3 tests/installer/run.py

Like the test of the bootstrapper, whose fake release server and virtual screen it uses. The bootstrapper is
replaced by a script. The pictures go to tests/out/installer.
"""
import hashlib
import importlib.util
import io
import os
import shutil
import subprocess
import sys
import tarfile
import tempfile
import time

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
spec = importlib.util.spec_from_file_location("common", os.path.join(ROOT, "tests", "bootstrapper", "run.py"))
common = importlib.util.module_from_spec(spec)
spec.loader.exec_module(common)
common.OUT = os.path.join(ROOT, "tests", "out", "installer")
check, picture, window = common.check, common.picture, common.window

SCRIPT = os.path.join(ROOT, "installer", "unix", "install.sh")
STAMP = common.OWN + ".sha256"
Y, MIDDLE, LEFT, RIGHT = 419, 400, 340, 450


class User:
    def __init__(self, folder, name, exe, language="fr_FR.UTF-8"):
        self.exe, self.language = exe, language
        self.home = os.path.join(folder, name)
        self.files = os.path.join(self.home, ".ceroclient")
        self.menu = os.path.join(self.home, ".local/share/applications/ceroclient.desktop")
        self.icon = os.path.join(self.home, ".local/share/icons/hicolor/256x256/apps/ceroclient.png")
        self.link = os.path.join(self.home, ".local/bin/ceroclient")
        os.makedirs(self.home)

    def open(self, name, screen=True):
        env = {**os.environ, "HOME": self.home, "DISPLAY": common.SCREEN, "LANG": self.language, "LC_ALL": self.language}
        for variable in ("WAYLAND_DISPLAY", "WAYLAND_SOCKET", "XDG_DATA_HOME", *([] if screen else ["DISPLAY"])):
            env.pop(variable, None)
        self.process = subprocess.Popen(self.exe if isinstance(self.exe, list) else [self.exe], env=env, stdout=open(os.path.join(common.OUT, name + ".log"), "w"), stderr=subprocess.STDOUT)
        time.sleep(1.2)
        picture(name)

    def end(self):
        try:
            code = self.process.wait(15)
        except subprocess.TimeoutExpired:
            self.process.kill()
            return "still running"
        time.sleep(0.3)
        return code

    def started(self):
        path = os.path.join(self.home, "started")
        return open(path).read().split() if os.path.exists(path) else []

    def content(self):
        return sorted(os.listdir(self.files)) if os.path.isdir(self.files) else []


def scenarios(folder, exe, releases, mouse):
    expected = sorted(["ceroclient-bootstrapper", "libhusk.so", STAMP])

    alice = User(folder, "alice with space", exe)
    alice.open("welcome")
    check(window() and not alice.content(), "the window waits before installing")
    releases.slow = True
    mouse.click(MIDDLE, Y)
    time.sleep(1.2)
    picture("download")
    check(alice.end() == 0 and alice.started() == ["1"], "installed, and the bootstrapper starts")
    releases.slow = False
    check(alice.content() == expected, f"files: {alice.content()}")
    check(os.access(os.path.join(alice.files, "ceroclient-bootstrapper"), os.X_OK), "the bootstrapper is executable")
    check(open(os.path.join(alice.files, STAMP)).read() in releases.files["checksums.txt"].decode(), "the bootstrapper will know its version")
    check(open(alice.icon, "rb").read(4) == b"\x89PNG" and os.path.realpath(alice.link).startswith(alice.files), "icon and command")
    valid = subprocess.run(["desktop-file-validate", alice.menu], capture_output=True, text=True)
    check(valid.returncode == 0 and not valid.stdout, "valid menu entry " + valid.stdout)
    subprocess.run(["gio", "launch", alice.menu], env={**os.environ, "HOME": alice.home, "DISPLAY": common.SCREEN}, capture_output=True)
    time.sleep(0.5)
    check(alice.started() == ["1", "1"], "which starts it")

    # Again, while the installed one is running.
    program = os.path.join(alice.files, "ceroclient-bootstrapper")
    shutil.copy2("/usr/bin/sleep", program)
    running = subprocess.Popen([program, "30"])
    releases.publish_own(2)
    alice.open("installed")
    mouse.click(RIGHT, Y)
    check(alice.end() == 0 and alice.started()[-1] == "2", "reinstalled while the bootstrapper is running")
    running.kill()
    running.wait()

    # Uninstall: first cancelled, then for good.
    for name in ("account.json", "settings.json", "CeroClient", "assets.dat", common.CLIENT + ".sha256"):
        open(os.path.join(alice.files, name), "w").write("x")
    os.makedirs(os.path.join(alice.files, "instances", "world"))
    alice.open("again")
    mouse.click(LEFT, Y)
    time.sleep(0.4)
    picture("remove")
    mouse.click(LEFT, Y)
    time.sleep(0.4)
    check("CeroClient" in alice.content(), "uninstall cancelled: nothing changes")
    mouse.click(LEFT, Y)
    time.sleep(0.4)
    mouse.click(RIGHT, Y)
    time.sleep(1)
    picture("removed")
    check(alice.content() == ["account.json", "instances", "settings.json"], f"uninstalled, without the data of the player: {alice.content()}")
    check(not any(os.path.lexists(p) for p in (alice.menu, alice.icon, alice.link)), "no more menu entry, icon or command")
    mouse.click(MIDDLE, Y)
    check(alice.end() == 0, "and the window closes")

    # Errors, then retry.
    releases.stop()
    bruno = User(folder, "bruno", exe, "en_US.UTF-8")
    bruno.open("english")
    mouse.click(MIDDLE, Y)
    time.sleep(1)
    picture("offline")
    check(bruno.process.poll() is None and not bruno.content(), "without Internet: the window explains")
    releases.start()
    releases.damaged = True
    mouse.click(RIGHT - 15, Y)
    time.sleep(1)
    picture("damaged")
    check(not [f for f in bruno.content() if f != ".ceroclient"], f"damaged file: nothing installed {bruno.content()}")
    releases.damaged = False
    os.makedirs(bruno.files, exist_ok=True)
    os.chmod(bruno.files, 0o500)
    mouse.click(RIGHT - 15, Y)
    time.sleep(1)
    picture("files")
    os.chmod(bruno.files, 0o700)
    mouse.click(RIGHT - 15, Y)
    check(bruno.end() == 0 and bruno.started() == ["2"] and bruno.content() == expected, "folder without right, then retry")

    # Closed during the download.
    releases.slow = True
    chloe = User(folder, "chloe", exe)
    chloe.open("closed")
    mouse.click(MIDDLE, Y)
    time.sleep(0.5)
    mouse.click(*common.CLOSE)
    check(chloe.end() == 0 and not chloe.content() and not chloe.started(), f"closed during the download: nothing installed {chloe.content()}")
    releases.slow = False

    # The one-line command.
    with tarfile.open(fileobj=(data := io.BytesIO()), mode="w:gz") as tar:
        tar.add(exe, "./cero-installer")
    name = "CeroClient-installer-linux-x86_64.tar.gz"
    releases.files[name] = data.getvalue()
    releases.files["checksums.txt"] += f"{hashlib.sha256(data.getvalue()).hexdigest()}  {name}\n".encode()
    dario = User(folder, "dario", ["sh", "-c", f'cat "{SCRIPT}" | CERO_RELEASES=http://127.0.0.1:{common.PORT} sh'])
    dario.open("command")
    check(window(), "the command opens the installer")
    mouse.click(MIDDLE, Y)
    check(dario.end() == 0 and dario.started() == ["2"] and dario.content() == expected, "which installs")

    chloe.open("noscreen", screen=False)
    check(chloe.end() == 1, "without screen: says it")


class Releases(common.Releases):
    def publish(self, version):
        self.publish_own(version)

    def publish_own(self, version):
        self.bootstrapper = f'#!/bin/sh\necho {version} >> "$HOME/started"\n'
        self.husk = os.urandom(6_000_000)
        super().publish(version)


def main():
    exe = os.path.join(ROOT, "installer", "unix", "cero-installer")
    test = exe + "-test"
    if "--inside" not in sys.argv:
        shutil.rmtree(common.OUT, ignore_errors=True)
        os.makedirs(common.OUT)
        kept = exe + "-kept"
        if os.path.exists(exe):
            os.replace(exe, kept)
        try:
            subprocess.run([sys.executable, os.path.join(ROOT, "installer", "unix", "build_installer.py"),
                            f"-d:releases=http://127.0.0.1:{common.PORT}"], check=True)
            os.replace(exe, test)
        finally:
            if os.path.exists(kept):
                os.replace(kept, exe)
        try:
            with tempfile.TemporaryDirectory(prefix="cero-screen-") as runtime:
                script, log = os.path.join(runtime, "start.sh"), os.path.join(common.OUT, "log.txt")
                with open(script, "w") as f:
                    f.write(f'#!/bin/sh\n"{sys.executable}" "{os.path.abspath(__file__)}" --inside > "{log}" 2>&1\n')
                os.chmod(script, 0o755)
                env = {**os.environ, "XDG_RUNTIME_DIR": runtime}
                for name in ("WAYLAND_DISPLAY", "DISPLAY"):
                    env.pop(name, None)
                subprocess.run(["dbus-run-session", "kwin_wayland", "--virtual", "--no-lockscreen", "--width", "1000", "--height", "800",
                                "--exit-with-session", script], env=env, timeout=110, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        finally:
            os.remove(test)
        text = open(log).read()
        print(text, end="")
        sys.exit(0 if text.endswith("\n0 failure(s)\n") else 1)

    server = subprocess.Popen(["Xwayland", common.SCREEN, "-geometry", "800x600", "-noreset"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(1.5)
    try:
        with tempfile.TemporaryDirectory(prefix="cero-installer-") as folder:
            scenarios(folder, test, Releases(b""), common.Mouse())
    finally:
        server.kill()
    print(common.failures, "failure(s)")


if __name__ == "__main__":
    main()
