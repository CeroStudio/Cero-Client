#!/usr/bin/env python3
"""Tests the settings with the real launcher, and what they do when the game starts.

    python3 tests/native/settings.py [screens] [storage] [network] [discord] [game]

After build.py. The account is fake, and the files of Minecraft are copied from tests/out/versions, which is not
modified. The pictures go to tests/out/settings.
"""
import json
import http.server
import os
import re
import shutil
import socket
import struct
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
    one.do("scroll", "settings-scroll")
    one.click("switch:reopenOnStop")
    check(saved(one)["reopenOnStop"] is False, "on by default: the first click turns it off")
    one.click("switch:hideOnLaunch")
    check(saved(one)["hideOnLaunch"] is True, "off by default")

    check(one.click("switch:gameFullscreen"), "window of the game")
    check(saved(one)["gameFullscreen"] is True, "full screen")
    one.picture("game-window")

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
        one.do("scroll", "settings-scroll")
        check(one.click("switch:hideOnLaunch") and saved(one)["hideOnLaunch"] is True, f"{name.lower()} file: still works")
        one.picture(name.lower())
        one.quit()


def storage(exe):
    """What can be downloaded again is deleted, never the files of the player."""
    files = {path: "x" * 3 * 1024 * 1024 for path in ("versions/1.8.9/1.8.9.jar", "libraries/a/a.jar", "assets/objects/aa/aa", "logs/old.log",
                                                      "saves/World/level.dat", "instances/mine/mods/a.jar", "screenshots/a.png")}
    one = instances.Launcher("Storage", exe, False, {**files, "logs/latest.log": "now"})
    left = lambda path: os.path.exists(os.path.join(one.root, path))
    # Somewhere else on the disk: only the link can go.
    outside = os.path.join(OUT, "outside")
    os.makedirs(outside)
    open(os.path.join(outside, "kept"), "w").close()
    os.symlink(outside, os.path.join(one.root, "versions", "link"))
    one.click("tab:settings")
    one.click("section:storage")
    check(one.shows("disk:games/size", "6 Mo") and one.shows("disk:worlds/size", "3 Mo") and one.shows("disk:java/size", "0 Mo"), "sizes")
    check(one.do("value", "disk-free").endswith("libres"), "free space")
    one.picture("storage")
    check(not one.click("disk:worlds/clear") and not one.click("disk:instances/clear"), "no button to delete the worlds")
    check(not one.click("disk:java/clear"), "nothing to delete")
    one.click("disk:games/clear")
    check(one.shows("dialog-title", "Supprimer ces fichiers ?"), "asks first")
    one.picture("storage-ask")
    one.click("dialog-cancel")
    check(left("versions/1.8.9/1.8.9.jar"), "cancel changes nothing")
    one.click("disk:games/clear")
    one.click("dialog-confirm")
    check(one.shows("disk:games/size", "0 Mo") and not left("versions/1.8.9") and not left("libraries/a"), "versions deleted")
    check(os.path.exists(os.path.join(outside, "kept")), "not what a link shows")
    one.click("disk:temporary/clear")
    one.click("dialog-confirm")
    check(wait(lambda: not left("logs/old.log")) and left("logs/latest.log"), "old logs deleted, not the one in use")
    check(all(left(path) for path in ("saves/World/level.dat", "instances/mine/mods/a.jar", "screenshots/a.png", "assets/objects/aa/aa", "account.json")), "the rest stays")
    one.click("disk:worlds/open")
    opened = os.path.join(OUT, "Storage", "opened.txt")
    check(wait(lambda: os.path.exists(opened) and open(opened).read().strip().endswith("/saves")), "opens the folder")
    one.quit()


def network(exe):
    class Site(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            self.send_response(200)
            self.send_header("Content-Length", str(1024 * 1024))
            self.end_headers()
            self.wfile.write(bytes(1024 * 1024))

        def log_message(self, *args):
            pass

    site = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Site)
    threading.Thread(target=site.serve_forever, daemon=True).start()
    one = instances.Launcher("Network", exe, True)
    fetch = lambda: float(one.do("fetch", f"http://127.0.0.1:{site.server_port}/a", os.path.join(OUT, "Network", "file")))
    one.click("tab:settings")
    one.click("section:network")
    check(one.shows("download-limit-value", "Illimité") and one.shows("download-count-value", "32"), "no limit at first")
    free = fetch()
    check(free < 1, f"4 MB in {free:.2f} s")
    check(one.click("download-limit") and saved(one)["downloadLimit"] > 0, "the slider saves the limit")
    check(one.do("value", "download-limit-value") == f"{saved(one)['downloadLimit']} Mo/s", "and shows it")
    one.click("download-count")
    check(0 < saved(one)["downloadCount"] < 32, "and the number of downloads")
    one.picture("network")
    one.quit()
    one = instances.Launcher("Slow", exe, True, {"settings.json": json.dumps({"downloadLimit": 1})})
    slow = fetch()
    check(3.5 < slow < 5, f"4 MB at 1 MB/s in {slow:.2f} s, all the downloads together")
    one.quit()
    site.shutdown()


class Discord:
    """What the application of Discord receives."""
    def __init__(self, folder):
        self.last, self.connected = None, False
        self.server = socket.socket(socket.AF_UNIX)
        self.server.bind(os.path.relpath(os.path.join(folder, "run", "discord-ipc-0")))
        self.server.listen()
        threading.Thread(target=self.listen, daemon=True).start()

    def listen(self):
        while True:
            try:
                self.client, _ = self.server.accept()
            except OSError:
                return
            stream = self.client.makefile("rb")
            while len(head := stream.read(8)) == 8:
                kind, size = struct.unpack("<II", head)
                message = json.loads(stream.read(size))
                self.connected = True
                if kind == 1:
                    self.last = message["args"].get("activity")
            self.connected, self.last = False, None

    def close(self):
        self.client.shutdown(socket.SHUT_RDWR)


def discord(exe):
    one = instances.Launcher("Discord", exe, False)
    app = Discord(os.path.join(OUT, "Discord"))
    one.click("tab:settings")
    one.click("section:discord")
    one.click("switch:discord")
    check(saved(one)["discord"] is False and not one.click("switch:discordTime"), "off: nothing else to choose")
    time.sleep(0.5)
    check(not app.connected, "off: Discord is not even called")
    one.click("switch:discord")
    check(wait(lambda: app.last and "details" in app.last and "timestamps" in app.last), "on: shown, even if Discord started later")
    one.picture("discord")

    port, key = one.do("bridge").split()
    game = socket.create_connection(("127.0.0.1", int(port)))
    game.sendall(f"KEY;{key}\nHELLO;1.8.9;1.8.9;Discord\n".encode())
    check(wait(lambda: "small_image" in app.last["assets"] and "1.8.9" in app.last["details"]), "version and player")
    one.click("switch:discordPlayer")
    check(wait(lambda: "small_image" not in app.last["assets"] and "small_text" not in app.last["assets"]), "without the player")
    one.click("switch:discordTime")
    check(wait(lambda: "timestamps" not in app.last), "without the time")
    one.click("switch:discordDetails")
    check(wait(lambda: "details" not in app.last and app.last["assets"]["large_text"] == "CeroClient"), "without the details")
    game.sendall(b"DISCORD;In game;Multiplayer\n")
    time.sleep(0.5)
    check("state" not in app.last, "nor those of the game")
    app.close()
    time.sleep(0.3)
    game.sendall(b"DISCORD;In game;Multiplayer\nDISCORD;In game;Singleplayer\n")
    time.sleep(0.5)
    check(one.do("value", "account-name") == "Discord", "Discord closes: the launcher stays")
    one.click("switch:discordTime")
    check(wait(lambda: app.last and "timestamps" in app.last), "and finds it again")
    one.click("switch:discord")
    check(wait(lambda: not app.connected), "off again")
    game.close()
    one.quit()


def game(exe):
    """The memory reaches the game, and the window hides then comes back."""
    one = instances.Launcher("Game", exe, True, {"logs/old.log": "x" * 2000000, "settings.json": json.dumps({"ram": 1536, "hideOnLaunch": True, "gameWidth": 1000, "gameHeight": 620,
                                                                              "javaOptions": "-Dcero.one=1  \"-Dcero.two=a b\""})})
    instance = one.create("vanilla", "vanilla")
    folder = os.path.join(one.root, "instances", instance["id"])
    instances.seed(folder)
    key = f"instance:{instance['id']}"
    check(one.do("sees", "instances") == "yes", "window shown")
    one.click(key + "/play")
    check(wait(lambda: one.do("sees", "instances") == "no", 60), "hidden when the game starts")
    line = subprocess.run(["pgrep", "-af", folder], capture_output=True, text=True).stdout
    check(re.search(r"-Xmx1536[mM]", line), "the game gets the chosen memory")
    check("--width 1000 --height 620" in line and "--fullscreen" not in line, "and the size of its window")
    check("-Dcero.one=1 -Dcero.two=a b -cp" in line, "and the Java options")
    titles = lambda: subprocess.run(["pgrep", "-f", folder], capture_output=True, text=True).stdout.split()
    check(wait(lambda: "Backend library" in one.log(), 60) and titles(), "it starts with them")
    one.click("tab:settings")
    one.click("section:storage")
    one.click("disk:temporary/clear")
    one.click("dialog-confirm")
    check(one.shows("disk:temporary/size", "Fermez d'abord Minecraft") and os.path.exists(os.path.join(one.root, "logs", "old.log")), "nothing is deleted during a game")
    one.click("tab:instances")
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

    stories = {"screens": screens, "storage": storage, "network": network, "discord": discord, "game": game}
    threads = [threading.Thread(target=play, args=one) for one in stories.items() if one[0] in sys.argv[1:] or not sys.argv[1:]]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    print(f"{friends.failures} failure(s)")
    sys.exit(1 if friends.failures else 0)


if __name__ == "__main__":
    main()
