#!/usr/bin/env python3
"""Tests the macOS installer on the CI: python3 tests/installer/macos.py

After build.py. It installs CeroClient FOR THE CURRENT USER from a fake release server with what was just built,
waits for the launcher, then uninstalls: only for a computer without CeroClient. The pictures go to tests/out/macos.
"""
import hashlib
import io
import os
import shutil
import subprocess
import sys
import threading
import time
import zipfile
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, "tests", "out", "macos")
WORK = os.path.join(ROOT, "tests", "out", "macos-work")
BUILT = os.path.join(ROOT, "bin", "macos")
FILES = os.path.expanduser("~/.ceroclient")
APPLICATION = os.path.expanduser("~/Applications/CeroClient.app")
PORT = 28654
ADDRESS = f"http://127.0.0.1:{PORT}"
INSTALLER = "CeroClient Installer"
# Middle of the buttons in the window.
Y, LEFT, MIDDLE, RIGHT = 279, 150, 210, 260
failures = 0


def check(ok, what):
    """The messages in "::" are shown in the page of the run."""
    global failures
    failures += not ok
    print(f"::notice title=macOS installer::ok: {what}" if ok else f"::error title=macOS installer::FAILED: {what}", flush=True)
    return ok


def picture(name):
    subprocess.run(["screencapture", "-x", os.path.join(OUT, name + ".png")])


def wait(what, seconds=30):
    end = time.time() + seconds
    while time.time() < end:
        found = what()
        if found:
            return found
        time.sleep(0.5)


def window(name):
    result = subprocess.run([MAC, "window", name], capture_output=True, text=True)
    return [int(n) for n in result.stdout.split()]


def click(x):
    place = window(INSTALLER)
    if place:
        subprocess.run([MAC, "click", str(place[0] + x), str(place[1] + Y)])
    time.sleep(1)


def running(path):
    return subprocess.run(["pgrep", "-f", path], capture_output=True).returncode == 0


def publish():
    """A release with the files of bin/, and a bootstrapper that looks for it here."""
    target = os.path.join(WORK, "target")
    shutil.copytree(os.path.join(ROOT, "bootstrapper", "target"), target, symlinks=True)
    subprocess.run(["cargo", "build", "--release"], cwd=os.path.join(ROOT, "bootstrapper"), check=True,
                   env={**os.environ, "CERO_RELEASES": ADDRESS, "CARGO_TARGET_DIR": target})
    library = os.path.join(BUILT, "client", "libhusk.dylib")
    archives = {
        "CeroClient-bootstrapper-macos-arm64.zip": [os.path.join(target, "release", "ceroclient-bootstrapper"), library],
        "CeroClient-macos-arm64.zip": [os.path.join(BUILT, "client", "CeroClient"), library, os.path.join(ROOT, "bin", "assets", "assets.dat")]}
    site = os.path.join(WORK, "site")
    os.makedirs(site)
    with open(os.path.join(site, "checksums.txt"), "w") as checksums:
        for name, files in archives.items():
            data = io.BytesIO()
            with zipfile.ZipFile(data, "w", zipfile.ZIP_DEFLATED) as archive:
                for file in files:
                    archive.writestr(os.path.basename(file), open(file, "rb").read())
            open(os.path.join(site, name), "wb").write(data.getvalue())
            checksums.write(f"{hashlib.sha256(data.getvalue()).hexdigest()}  {name}\n")

    class Handler(SimpleHTTPRequestHandler):
        def __init__(self, *arguments):
            super().__init__(*arguments, directory=site)

        def log_message(self, *_):
            pass

    threading.Thread(target=ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever, daemon=True).start()


def scenario(application):
    subprocess.run(["open", application], check=True)
    opened = check(wait(lambda: window(INSTALLER)), "the installer opens from the disk image")
    time.sleep(1)
    picture("1-installer")
    if not opened:
        return
    click(MIDDLE)
    picture("2-clicked")
    if not check(wait(lambda: os.path.isdir(APPLICATION)), "a click installs ~/Applications/CeroClient.app"):
        return
    check(os.access(os.path.join(FILES, "ceroclient-bootstrapper"), os.X_OK), "the bootstrapper is installed")
    launcher = os.path.join(FILES, "CeroClient")
    started = check(wait(lambda: running(launcher), 60), "the application starts the bootstrapper, which installs and starts the launcher")
    check(started and wait(lambda: window("CeroClient")), "the launcher has its window")
    time.sleep(4)
    picture("3-launcher")
    check(running(launcher), "and it is still running")
    check(wait(lambda: not window(INSTALLER), 5) is not None, "the installer is closed")
    subprocess.run(["pkill", "-f", launcher])
    time.sleep(1)

    open(os.path.join(FILES, "account-of-the-test.json"), "w").write("x")
    subprocess.run(["open", application], check=True)
    wait(lambda: window(INSTALLER))
    time.sleep(1)
    picture("4-installed")
    click(LEFT)
    picture("5-remove")
    click(RIGHT)
    time.sleep(1)
    picture("6-removed")
    check(not os.path.exists(APPLICATION) and not os.path.exists(launcher), "uninstalled")
    check(os.path.exists(os.path.join(FILES, "account-of-the-test.json")), "the data of the player is kept")
    click(MIDDLE)
    check(wait(lambda: not window(INSTALLER), 5) is not None, "and the window closes")


def main():
    global MAC
    if not os.environ.get("CI") or os.path.exists(os.path.join(FILES, "account.json")) or os.path.exists(APPLICATION):
        sys.exit("This test installs and removes CeroClient: only for the CI.")
    for folder in (OUT, WORK):
        shutil.rmtree(folder, ignore_errors=True)
        os.makedirs(folder)
    MAC = os.path.join(WORK, "mac")
    subprocess.run(["swiftc", "-o", MAC, os.path.join(ROOT, "tests", "installer", "mac.swift")], check=True)
    publish()
    unix = os.path.join(ROOT, "installer", "unix")
    subprocess.run([sys.executable, os.path.join(unix, "macos", "build_dmg.py"), f"-d:releases={ADDRESS}"], check=True)
    disk = os.path.join(WORK, "disk")
    subprocess.run(["hdiutil", "attach", "-quiet", "-nobrowse", "-mountpoint", disk, os.path.join(unix, "cero-installer.dmg")], check=True)
    try:
        scenario(os.path.join(disk, INSTALLER + ".app"))
    finally:
        subprocess.run(["pkill", "-f", "cero-installer"])
        subprocess.run(["hdiutil", "detach", "-quiet", "-force", disk])
        shutil.rmtree(WORK, ignore_errors=True)
    print(failures, "failure(s)")
    sys.exit(failures > 0)


if __name__ == "__main__":
    main()
