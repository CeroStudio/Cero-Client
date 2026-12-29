#!/usr/bin/env python3
"""Tests several accounts with the real launcher: python3 tests/native/accounts.py [change] [login] [game]

After build.py. The accounts are fake, and no server can be reached. How they are stored is in account.py.
The pictures go to tests/out/accounts.
"""
import hashlib
import json
import os
import shutil
import subprocess
import sys
import threading
import time
import uuid

import friends
import instances
import run
from friends import check, wait

OUT = instances.OUT = os.path.join(run.ROOT, "tests", "out", "accounts")
ALICE, BRUNO = friends.PLAYERS["Alice"], friends.PLAYERS["Bruno"]
STEVE = uuid.UUID(bytes=hashlib.md5(b"OfflinePlayer:Steve_1").digest(), version=3).hex
LOCK = threading.Lock()


def account(name, age=0):
    return {"name": name, "uuid": friends.PLAYERS[name], "mc_token": "token-" + name, "ms_refresh": "none", "saved_at": time.time() - age}


def start(name, exe, first, *others, files=None):
    with LOCK:
        return instances.Launcher(name, exe, False, {"account.json": json.dumps({**first, "others": list(others)}), **(files or {})})


def saved(one):
    try:
        with open(os.path.join(one.root, "account.json"), encoding="utf-8") as f:
            return json.load(f)
    except OSError:
        return {}


def settings(one):
    one.click("tab:settings")
    one.click("section:account")


def change(exe):
    with open(os.path.join(run.ROOT, "assets", "ui", "img", "cape-ceroclient.png"), "rb") as f:
        one = start("change", exe, account("Alice"), account("Bruno"), files={"cape.png": f.read()})
    cape = os.path.join(one.root, "cape.png")
    one.click("tab:play")
    one.picture("cape")
    check(os.path.exists(cape), "the last known cape, without the servers")
    check(one.shows("player", "Alice") and one.click("player-button"), "the name opens the accounts")
    check(one.do("value", "account-name") == "Alice" and one.do("value", f"account:{BRUNO}/name") == "Bruno", "one in use, one kept")
    one.picture("accounts")
    check(one.click(f"account:{BRUNO}/use") and one.shows("player", "Bruno"), "changes")
    check(not os.path.exists(cape), "without the cape of the other one")
    check(one.shows("account-name", "Bruno") and one.shows(f"account:{ALICE}/name", "Alice") and saved(one)["name"] == "Bruno", "and keeps the other one")
    one.click("account-add-offline")
    for name in ("", "no", "a b c"):
        one.do("type", "offline-name", name)
        one.click("offline-add")
        check(one.do("value", "offline-message") == "Pseudo invalide.", f"bad name: {name!r}")
    one.do("type", "offline-name", " Steve_1 ")
    one.picture("offline")
    check(one.click("offline-add") and one.shows("player", "Steve_1") and saved(one)["uuid"] == STEVE, "offline account")
    check(not one.click("tab:skins") and not one.click("tab:message") and one.click("tab:instances"), "without skins nor messages")
    settings(one)
    one.picture("accounts-offline")
    one.click("section:about")
    one.picture("about")
    one.click("tab:play")
    check(one.do("value", "friends-hint") == "Les amis demandent un compte Microsoft." and not one.click("add-friend"), "nor friends, and the reason")
    one.picture("play-offline")
    settings(one)
    one.click(f"account:{ALICE}/remove")
    check(one.do("value", "dialog-text").startswith("« Alice »"), "asks before removing")
    one.click("dialog-confirm")
    check(one.shows(f"account:{ALICE}/name", "") and one.do("value", "player") == "Steve_1", "removed, the one in use stays")
    one.click("logout")
    one.click("dialog-confirm")
    check(one.shows("player", "Bruno") and one.click("tab:skins"), "signing out goes back to the Microsoft account")
    settings(one)
    one.click("logout")
    check(one.do("value", "dialog-title") == "Se déconnecter de ce compte ?", "the last one")
    one.click("dialog-confirm")
    check(wait(lambda: not one.click("tab:play")) and not one.click("login-offline") and saved(one) == {}, "nothing is left")
    one.quit()


def login(exe):
    """The servers of Microsoft do not answer, and the session is too old."""
    one = start("login", exe, account("Alice", 30 * 3600), account("Bruno"))
    check(wait(lambda: one.shows("player", "", 1) and not one.click("tab:play"), 20), "it has to sign in again")
    check(one.do("value", f"login-account:{BRUNO}/name") == "Bruno", "the other account is there")
    one.picture("login")
    check(one.click("login-offline"), "or plays without them")
    one.do("type", "offline-name", "Steve_1")
    one.do("submit", "offline-name")
    check(one.shows("player", "Steve_1") and one.click("tab:play"), "in the launcher")
    one.quit()
    kept = saved(one)
    shutil.rmtree(os.path.join(OUT, "login"))
    one = start("login", exe, {key: value for key, value in kept.items() if key != "others"}, *kept["others"])
    time.sleep(1)
    check(one.do("value", "player") == "Steve_1" and one.click("tab:play"), "still there at the next start")
    one.quit()


def game(exe):
    """Without any network."""
    instance = {"id": "17000000000000", "name": "Offline", "mcVersion": instances.GAME, "loader": "vanilla", "loaderVersion": "", "ramMb": 1536,
                "createdAt": 1700000000, "lastPlayed": 0}
    offline = {"name": "Steve_1", "uuid": STEVE, "offline": True}
    one = start("game", exe, offline, account("Alice", 30 * 3600), files={"instances/instances.json": json.dumps([instance])})
    folder = os.path.join(one.root, "instances", instance["id"])
    instances.seed(folder)
    # What a launcher that already played keeps.
    shutil.copy2(os.path.join(instances.SOURCE, "version_manifest.json"), one.root)
    key = "instance:" + instance["id"]
    check(one.click(key + "/play"), "starts")
    line = lambda: subprocess.run(["pgrep", "-af", folder], capture_output=True, text=True).stdout
    check(wait(lambda: "--username Steve_1" in line(), 60), "the name")
    check(f"--uuid {STEVE}" in line() and "--accessToken 0 " in line() and "--userType legacy" in line() and "token-" not in line(), "without the token of the other account")
    check(wait(lambda: "Setting user: Steve_1" in one.log() and "Sound engine started" in one.log(), 60), "the game opens")
    time.sleep(1)
    one.click("tab:instances")
    check(one.click(key + "/stop"), "game closed")
    wait(lambda: not line(), 20)
    one.quit()
    shutil.rmtree(folder)


def main():
    shutil.rmtree(OUT, ignore_errors=True)
    os.makedirs(OUT)
    exe = os.path.join(OUT, "player")
    run.build(os.path.join(run.ROOT, "bin", "linux", "client", "libhusk.so"), exe, "player.cpp")
    shutil.copy2("/etc/ssl/certs/ca-certificates.crt", os.path.join(OUT, "cacert.pem"))

    def play(name, story):
        try:
            story(exe)
        except Exception as error:
            check(False, f"{name}: {error!r}")

    stories = {"change": change, "login": login, "game": game}
    threads = [threading.Thread(target=play, args=one) for one in stories.items() if one[0] in sys.argv[1:] or not sys.argv[1:]]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    print(f"{friends.failures} failure(s)")
    sys.exit(1 if friends.failures else 0)


if __name__ == "__main__":
    main()
