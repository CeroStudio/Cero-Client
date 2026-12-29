#!/usr/bin/env python3
"""Tests how the account is stored on Linux: python3 tests/native/account.py

With a fake keyring on a bus of its own: the real one and the real account are never used.
"""
import hashlib
import json
import os
import shlex
import stat
import subprocess
import sys
import tempfile
import time
import uuid

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
HERE = os.path.join(ROOT, "tests", "native")
failures = 0


def check(ok, what):
    global failures
    failures += not ok
    print("ok    " if ok else "FAILED", what)


def build(exe):
    objects = [exe + "-" + str(i) + ".o" for i in range(6)]
    glib = shlex.split(subprocess.check_output(["pkg-config", "--cflags", "--libs", "gio-2.0"], text=True))
    include = "-I" + os.path.join(ROOT, "include")
    for source, target in zip(("tests/native/account.c", "src/launch/account_store.c", "src/launch/mc_json.c", "src/vendor/cJSON.c", "src/crypto/md5.c"), objects):
        subprocess.run(["cc", "-D_GNU_SOURCE", include, "-c", os.path.join(ROOT, source), "-o", target], check=True)
    subprocess.run(["c++", "-std=c++17", include, "-c", os.path.join(ROOT, "src/platform/keyring.cpp"), "-o", objects[5], *glib], check=True)
    subprocess.run(["c++", *objects, "-o", exe, *glib, "-ldl", "-pthread"], check=True)


class Computer:
    def __init__(self, folder, exe, name):
        self.home = os.path.join(folder, name)
        os.makedirs(self.home)
        self.exe, self.path, self.keyring = exe, os.path.join(self.home, "account.json"), os.path.join(self.home, "keyring")

    def old_file(self, age=0):
        with open(self.path, "w") as f:
            json.dump({"uuid": "u", "name": "Old", "mc_token": "old-token", "ms_refresh": "old-refresh", "saved_at": int(time.time()) - age}, f)
        os.chmod(self.path, 0o644)

    def run(self, mode, *commands):
        command = [self.exe, self.path, *commands]
        if mode != "none":
            command = [sys.executable, os.path.join(HERE, "keyring.py"), self.keyring, mode, *command]
        # An empty folder of services: the bus must not start the keyring of the desktop.
        config = os.path.join(self.home, "bus.conf")
        with open(config, "w") as f:
            f.write(f'<busconfig><type>session</type><listen>unix:dir={self.home}</listen><policy context="default"><allow send_destination="*"/>'
                    '<allow eavesdrop="true"/><allow own="*"/></policy></busconfig>')
        env = {**os.environ, "HOME": self.home}
        done = subprocess.run(["dbus-run-session", "--config-file", config, "--", *command], env=env, capture_output=True, text=True, timeout=60)
        self.errors = done.stderr
        return done.stdout.split()

    def file(self):
        with open(self.path) as f:
            return f.read()

    def private(self):
        return stat.S_IMODE(os.stat(self.path).st_mode) == 0o600

    def kept(self):
        return json.load(open(self.keyring)) if os.path.exists(self.keyring) else None


def main():
    with tempfile.TemporaryDirectory(prefix="cero-account-") as folder:
        exe = os.path.join(folder, "account")
        build(exe)

        pc = Computer(folder, exe, "keyring")
        pc.old_file()
        check(pc.run("open", "token") == ["old-token"], "an old account still works")
        check("old-" not in pc.file() and json.loads(pc.file())["name"] == "Old", "its tokens left the file, not its name")
        check("old-refresh" in (pc.kept() or ""), "they are in the keyring")
        check(pc.private(), "only the player can read the file")
        check(pc.run("open", "token") == ["old-token"], "and it works at the next start")
        check(pc.run("locked", "token") == ["old-token"], "locked keyring: the player unlocks it")
        before = pc.file()
        check(pc.run("none", "token") == ["-"] and pc.file() == before, "keyring gone: no token, the file is not touched")
        check(pc.run("open", "token") == ["old-token"], "it comes back: the account too")
        pc.run("open", "sign-out")
        check(not os.path.exists(pc.path) and pc.kept() is None, "signing out leaves nothing")

        pc = Computer(folder, exe, "none")
        pc.old_file()
        check(pc.run("none", "token") == ["old-token"] and "old-token" in pc.file(), "without keyring, the account stays in the file")
        check(pc.private(), "that only the player can read")
        check(pc.run("locked", "token") == ["old-token"] and "old-token" in pc.file(), "a locked keyring is not used for a new account")
        check(pc.run("open", "token") == ["old-token"] and "old-token" not in pc.file(), "a keyring appears: the tokens go in it")

        pc = Computer(folder, exe, "silent")
        pc.old_file()
        start = time.time()
        check(pc.run("silent", "token") == ["old-token"] and time.time() - start < 15, f"a keyring that does not answer: {time.time() - start:.0f} s")

        pc = Computer(folder, exe, "renewal")
        pc.old_file(age=30 * 3600)
        check(pc.run("open", "together", "token") == ["1", "new-token"], "8 requests at once: one renewal")
        check("new-refresh" in pc.kept() and "new-" not in pc.file(), "the new tokens are in the keyring")

        pc = Computer(folder, exe, "leaving")
        pc.old_file(age=30 * 3600)
        check(pc.run("open", "sign-out-during", "token") == ["-"], "signing out during a renewal")
        check(not os.path.exists(pc.path) and pc.kept() is None, "does not bring the account back")
        check(pc.run("open", "sign-out", "save", "token") == ["0", "a-token"], "another account can sign in")

        # Several accounts.
        offline = uuid.UUID(bytes=hashlib.md5(b"OfflinePlayer:Steve_1").digest(), version=3).hex
        for mode in ("open", "none"):
            pc = Computer(folder, exe, "several-" + mode)
            check(pc.run(mode, "offline:Steve_1") == ["-1"] and not os.path.exists(pc.path), f"{mode}: no offline account without a Microsoft account")
            pc.old_file()
            check(pc.run(mode, "save", "token") == ["0", "a-token"], "a second account is used at once")
            names = lambda: (json.loads(pc.file()).get("name"), sorted(one["name"] for one in json.loads(pc.file()).get("others", [])))
            check(names() == ("Alice", ["Old"]), "the first one stays")
            check(("a-token" in pc.file()) == (mode == "none") and ("old-token" in pc.file()) == (mode == "none"), "the tokens of both are at the same place")
            check(pc.run(mode, "token", "use:u", "token") == ["a-token", "0", "old-token"], "each one has its token")
            check(pc.run(mode, "token", "use:nobody") == ["old-token", "-1"], "kept at the next start")
            check(pc.run(mode, "offline:Steve_1", "token") == ["0", "-"] and json.loads(pc.file())["uuid"] == offline, "an offline account has no token, and the uuid of the game")
            check(pc.run(mode, "offline:no", "offline:a b c", "offline:" + "x" * 17, "offline:é_é_é") == ["-1"] * 4, "bad names are refused")
            check(pc.run(mode, "use:a", "token", "remove:a", "token") == ["0", "a-token", "old-token"], "a removed account leaves its place to the other Microsoft account")
            check("a-refresh" not in pc.file() + (pc.kept() or ""), "nothing of it is left")
            check(pc.run(mode, "use:" + offline, "remove:u", "token") == ["0", "-"] and names() == (None, ["Steve_1"]), "without Microsoft account, the offline one waits")
            check("old-" not in pc.file() + (pc.kept() or ""), "no token left")
            check(pc.run(mode, "offline:Steve_2", "save", "use:" + offline) == ["-1", "0", "0"], "until the player signs in again")

        pc = Computer(folder, exe, "closed")
        pc.old_file()
        pc.run("open", "save", "offline:Steve_1")
        check(pc.run("none", "use:u", "token", "use:" + offline) == ["0", "-", "0"], "keyring gone: the account can still change")
        check(pc.run("open", "use:a", "token", "use:u", "token") == ["0", "a-token", "0", "old-token"], "it comes back: no token was lost or mixed")

        pc = Computer(folder, exe, "changing")
        pc.old_file(age=30 * 3600)
        pc.run("open", "save", "use:u")
        check(pc.run("open", "use-during", "token", "use:u", "token") == ["a-token", "0", "new-token"], "changing during a renewal: the new tokens go to the right account")

        check(not [name for name in os.listdir(pc.home) if name.endswith(".tmp")], "no file left behind")
    print(failures, "failure(s)")
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    main()
