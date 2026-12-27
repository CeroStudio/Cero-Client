#!/usr/bin/env python3
"""Tests the settings with the real launcher, and what they do when the game starts.

    python3 tests/native/settings.py [screens] [game]

After build.py. The account is fake, and the files of Minecraft are copied from tests/out/versions, which is not
modified. The pictures go to tests/out/settings.
"""
import json
import os
import re
import shutil
import subprocess
import sys
import threading
import time

import friends
import instances
import run
from friends import check, wait

OUT = instances.OUT = os.path.join(run.ROOT, "tests", "out", "settings")


def saved(one):
    with open(os.path.join(one.root, "settings.json"), encoding="utf-8") as f:
        return json.load(f)


def screens(exe):
    one = instances.Launcher("Screens", exe, False)
    one.click("tab:settings")
    check(one.shows("ram-value", "2 Go"), "memory by default")
    one.picture("game")
    check(one.click("ram") and saved(one)["ram"] % 512 == 0, "the slider saves the memory")
    ram = saved(one)["ram"]
    check(ram > 2048 and one.do("value", "ram") == str(ram) and one.do("value", "ram-value") != "2 Go", "and shows it")
    one.click("switch:reopenOnStop")
    check(saved(one)["reopenOnStop"] is False, "on by default: the first click turns it off")
    one.click("switch:hideOnLaunch")
    check(saved(one)["hideOnLaunch"] is True, "off by default")

    one.click("section:interface")
    check(not one.click("ram"), "one section at a time")
    check(one.click("accent:#10b981") and saved(one)["accentColor"] == "#10b981", "color")
    one.picture("green")
    check(not one.click("language:de-de") and one.click("choose-language"), "opens the languages")
    one.picture("languages")
    check(one.click("language-veil") and not one.click("language:de-de"), "a click elsewhere closes them")
    one.click("choose-language")
    one.click("language:de-de")
    check(one.shows("account-name", "Screens") and saved(one)["lang"] == "de-de", "language")
    one.click("section:game")
    one.picture("german")
    one.quit()

    # What is kept after a new start.
    kept = saved(one)
    shutil.rmtree(os.path.join(OUT, "Screens"))
    one = instances.Launcher("Screens", exe, False, {"settings.json": json.dumps(kept)})
    one.click("tab:settings")
    check(one.do("value", "ram") == str(ram), "memory kept")
    one.click("section:account")
    one.picture("account")
    check(one.click("settings-reset") and one.shows("dialog-title", "Einstellungen zurücksetzen?"), "language kept, asks before the reset")
    one.click("dialog-cancel")
    check(saved(one) == kept, "cancel changes nothing")
    one.click("settings-reset")
    one.click("dialog-confirm")
    check(wait(lambda: saved(one) == {}), "reset")
    one.click("section:game")
    check(one.shows("ram-value", "2 Go") or one.shows("ram-value", "2 GB", 1), "memory by default again")
    check(one.do("value", "account-name") == "Screens" and os.path.exists(os.path.join(one.root, "account.json")), "the account stays")
    one.picture("reset")
    one.click("section:about")
    one.picture("about")
    one.quit()

    # A file that somebody broke or filled with anything.
    for name, text in (("Broken", "{\"ram\": 40"), ("Strange", json.dumps({"ram": 99999999, "accentColor": "blue?", "lang": "xx", "reopenOnStop": "yes"}))):
        one = instances.Launcher(name, exe, False, {"settings.json": text})
        one.click("tab:settings")
        check(one.click("switch:hideOnLaunch") and saved(one)["hideOnLaunch"] is True, f"{name.lower()} file: still works")
        one.picture(name.lower())
        one.quit()


def game(exe):
    """The memory reaches the game, and the window hides then comes back."""
    one = instances.Launcher("Game", exe, True, {"settings.json": json.dumps({"ram": 1536, "hideOnLaunch": True})})
    instance = one.create("vanilla", "vanilla")
    folder = os.path.join(one.root, "instances", instance["id"])
    instances.seed(folder)
    key = f"instance:{instance['id']}"
    check(one.do("sees", "instances") == "yes", "window shown")
    one.click(key + "/play")
    check(wait(lambda: one.do("sees", "instances") == "no", 60), "hidden when the game starts")
    line = subprocess.run(["pgrep", "-af", folder], capture_output=True, text=True).stdout
    check(re.search(r"-Xmx1536[mM]", line), "the game gets the chosen memory")
    time.sleep(2)
    check(one.click(key + "/stop"), "game closed")
    check(wait(lambda: one.do("sees", "instances") == "yes", 20), "shown again, by default")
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

    stories = {"screens": screens, "game": game}
    threads = [threading.Thread(target=play, args=one) for one in stories.items() if one[0] in sys.argv[1:] or not sys.argv[1:]]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    print(f"{friends.failures} failure(s)")
    sys.exit(1 if friends.failures else 0)


if __name__ == "__main__":
    main()
