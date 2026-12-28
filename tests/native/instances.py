#!/usr/bin/env python3
"""Tests the instances with the real launcher: list, creation, changes, and the game with every loader.

    python3 tests/native/instances.py [screens] [offline] [GamesA] [GamesB] [Play]

After build.py. Needs the Internet: the versions come from the real sites. The accounts are fake, and the files of
Minecraft are copied from tests/out/versions, which is not modified. The pictures go to tests/out/instances.
"""
import json
import os
import shutil
import sys
import threading
import time

import friends
import run
from friends import check, wait

OUT = os.path.join(run.ROOT, "tests", "out", "instances")
GAME = "1.21.1"
SOURCE = os.path.join(run.ROOT, "tests", "out", "versions", "homeB", ".ceroclient")


class Offline:
    url = "http://127.0.0.1:9"


class Launcher(friends.Player):
    def __init__(self, name, exe, online=True, files=None):
        friends.PLAYERS.setdefault(name, "5" * 12 + "4555" + "8" + "5" * 15)
        self.root = os.path.join(OUT, name, "home", ".ceroclient")
        super().__init__(name, Offline, exe, OUT, online, files)
        wait(lambda: self.click("tab:instances"))

    def picture(self, name):
        time.sleep(0.3)
        self.do("shot", os.path.join(OUT, name + ".png"))

    def log(self):
        """Of the launcher and of its games."""
        with open(os.path.join(OUT, self.name, "log.txt"), encoding="utf-8", errors="replace") as f:
            return f.read()

    def saved(self):
        try:
            with open(os.path.join(self.root, "instances", "instances.json"), encoding="utf-8") as f:
                return json.load(f)
        except OSError:
            return []

    def search(self, text):
        self.do("type", "instance-search", text)
        for _ in range(2):
            self.click("instance-snapshots") # shows the list again

    def create(self, name, loader):
        """Returns the new instance."""
        before = {one["id"] for one in self.saved()}
        self.click("instance-create")
        ready = self.shows(f"game:{GAME}/name", GAME, 20)
        self.search(GAME)
        self.click("loader:" + loader)
        self.click("game:" + GAME)
        self.do("type", "instance-new-name", name)
        if loader != "vanilla":
            ready = wait(lambda: self.do("value", "build:auto/name") != "", 20) and ready
        check(ready and self.click("instance-new-create"), f"{name}: created")
        return next((one for one in self.saved() if one["id"] not in before), None)


def screens(exe):
    one = Launcher("Screens", exe)
    check(one.shows("instances-empty", ""), "empty at first")
    one.picture("empty")

    one.click("instance-create")
    check(one.shows("game:26.4.1/name", "26.4.1", 20), "versions of the game")
    check(one.shows("game:1.0/name", "1.0"), "even the oldest release")
    check(one.do("value", "game:b1.7.3/name") == "", "no beta at first")
    one.picture("new")
    one.click("instance-snapshots")
    check(one.shows("game:b1.7.3/name", "b1.7.3"), "then with everything")
    one.click("instance-snapshots")
    one.search("nothing like that")
    check(one.shows("games-empty", "Aucune version trouvée"), "search without result")
    one.search("26.4")

    # Each version of the game has its own NeoForge.
    one.click("game:26.4")
    one.click("loader:neoforge")
    check(one.shows("build:26.4.0.34-beta/name", "26.4.0.34-beta", 20), "NeoForge for 26.4")
    check(one.do("value", "build:26.4.1.7-beta/name") == "", "without those of 26.4.1")
    one.picture("new-neoforge")
    one.click("loader:quilt")
    check(wait(lambda: one.do("value", "build:auto/name") != "", 20), "Quilt")
    one.search("1.0")
    check(one.click("game:1.0"), "an old game")
    one.click("loader:fabric")
    check(one.shows("instance-new-error", "Fabric n'est pas disponible pour Minecraft 1.0.", 20), "without Fabric")
    check(not one.click("instance-new-create"), "nothing to create")
    one.picture("new-error")
    one.click("loader:vanilla")
    check(one.click("instance-new-create"), "but alone it can be")
    first = one.saved()[0]
    check(first["name"] == "Minecraft 1.0" and first["loader"] == "vanilla", "with a name by default")
    check(one.shows(f"instance:{first['id']}/last", "Jamais lancée"), "in the list")

    forge = one.create("  Aventure en forêt 🌲  ", "forge")
    check(forge["name"] == "Aventure en forêt 🌲" and forge["loader"] == "forge" and forge["mcVersion"] == GAME, "Forge, clean name")
    long = one.create("é" * 60, "fabric")
    check(long["name"].encode("utf-8").decode() and 0 < len(long["name"]) <= 60, "long name")

    key = f"instance:{forge['id']}"
    check(one.click(key + "/edit"), "edit")
    check(one.shows("instance-ram-value", "Par défaut"), "memory by default")
    check(not one.click("instance-ram"), "nothing to move")
    one.click("instance-ram-default")
    check(one.shows("instance-ram-value", "4 Go"), "own memory")
    check(one.click("instance-ram") and one.do("value", "instance-ram") != "4096", "the slider moves")
    one.do("type", "instance-edit-name", "  ")
    one.click("instance-edit-save")
    check(one.shows("instance-edit-error", "Donne un nom à l'instance."), "a name is needed")
    one.do("type", "instance-edit-name", "Forêt")
    one.picture("edit")
    ram = int(one.do("value", "instance-ram"))
    one.do("submit", "instance-edit-name")
    saved = next(o for o in one.saved() if o["id"] == forge["id"])
    check(saved["name"] == "Forêt" and saved["ramMb"] == ram and ram % 512 == 0, "changes kept")
    check(one.shows(key + "/name", "Forêt"), "and shown")
    one.picture("list")

    folder = os.path.join(one.root, "instances", forge["id"])
    check(one.click(key + "/remove"), "delete")
    check(one.shows("dialog-text", "Supprimer « Forêt » de la liste ? Les fichiers (mondes, mods) restent sur le disque."), "after a question")
    one.click("dialog-confirm")
    check(one.shows(key + "/name", "") and len(one.saved()) == 2 and os.path.isdir(folder), "gone, the files are kept")

    one.click("tab:settings")
    one.click("section:interface")
    one.click("choose-language")
    one.click("language:en-us")
    one.click("tab:instances")
    check(one.shows(f"instance:{first['id']}/last", "Never played"), "in English")
    one.quit()


def offline(exe):
    many = [{"id": f"17000000000{i:03}", "name": f"Instance {i}", "mcVersion": "1.20.1", "loader": ("vanilla", "fabric", "forge", "neoforge", "quilt")[i % 5],
             "loaderVersion": "", "ramMb": 0, "createdAt": 1700000000 + i, "lastPlayed": 1700000000 if i == 7 else 0,
             **({"playSeconds": 45000} if i == 7 else {})} for i in range(500)]
    one = Launcher("Offline", exe, False, {"instances/instances.json": json.dumps(many)})
    check(one.shows("instance:17000000000499/name", "Instance 499"), "500 instances")
    check(one.shows("instance:17000000000007/last", "Dernière partie : 14/11/2023") or "2023" in one.do("value", "instance:17000000000007/last"), "date")
    check(one.shows("instance:17000000000007/time", "Temps de jeu : 12 h 30 min") and one.shows("instance:17000000000499/time", "Temps de jeu : 0 min"), "time played")
    one.picture("many")
    one.click("instance-create")
    check(one.shows("games-empty", "Impossible de charger les versions.", 20), "no connection: the player is told")
    check(not one.click("instance-new-create"), "nothing to create")
    one.click("instance-new-cancel")
    check(one.click("instance:17000000000007/play"), "launch without connection")
    check(wait(lambda: one.do("value", "instance:17000000000007/last") == "Version introuvable.", 40), "the error is shown")
    check(not one.click("instance:17000000000007/stop") and one.click("instance:17000000000007/play"), "it can be tried again")
    one.picture("failed")
    one.quit()


def seed(folder):
    """Files of Minecraft already downloaded by the tests of the agent."""
    def copy(path):
        target = os.path.join(folder, path)
        os.makedirs(os.path.dirname(target), exist_ok=True)
        shutil.copy2(os.path.join(SOURCE, path), target)

    version = f"versions/{GAME}/{GAME}"
    copy(version + ".json")
    copy(version + ".jar")
    with open(os.path.join(SOURCE, version + ".json")) as f:
        data = json.load(f)
    copy(f"assets/indexes/{data['assetIndex']['id']}.json")
    with open(os.path.join(SOURCE, f"assets/indexes/{data['assetIndex']['id']}.json")) as f:
        objects = {one["hash"] for one in json.load(f)["objects"].values()}
    for path in [f"assets/objects/{h[:2]}/{h}" for h in objects] + \
                [one["downloads"]["artifact"]["path"] for one in data["libraries"] if "artifact" in one.get("downloads", {})]:
        path = path if path.startswith("assets/") else "libraries/" + path
        if os.path.exists(os.path.join(SOURCE, path)):
            copy(path)
    shutil.copytree(os.path.join(SOURCE, "runtime", "java21"), os.path.join(folder, "runtime", "java21"), symlinks=True)


def games(name, loaders):
    """Starts the game of each loader until its title screen, then closes it from the launcher."""
    def story(exe):
        one = Launcher(name, exe)
        shared = os.path.join(OUT, name, "shared")
        seed(shared)
        for loader in loaders:
            instance = one.create(loader, loader)
            if not instance:
                continue
            key = f"instance:{instance['id']}"
            folder = os.path.join(one.root, "instances", instance["id"])
            for part in os.listdir(shared):
                shutil.rmtree(os.path.join(folder, part), ignore_errors=True)
                os.rename(os.path.join(shared, part), os.path.join(folder, part))
            with open(os.path.join(folder, "options.txt"), "w") as f:
                f.write("onboardAccessibility:false\nnarrator:0\nmaxFps:30\nsoundCategory_master:0.0\n")
            begin = len(one.log())
            check(one.click(key + "/play"), f"{loader}: play")
            check(not one.click(key + "/play") and not one.click(key + "/remove"), f"{loader}: not twice")
            if loader == loaders[0]:
                one.picture(name + "-progress")
            # The date changes when the game starts, an error takes its place.
            wait(lambda: one.do("value", key + "/last") != "Jamais lancée", 240)
            started = wait(lambda: "textures/atlas/gui.png-atlas" in one.log()[begin:], 90)
            check(started, f"{loader}: the game reaches its title ({one.do('value', key + '/last')})")
            if not started:
                print(one.log()[begin:][-1500:])
            one.picture(f"{name}-{loader}")
            check(one.click(key + "/stop"), f"{loader}: close")
            check(wait(lambda: one.click(key + "/edit"), 20) and one.click("instance-edit-cancel"), f"{loader}: closed")
            check(one.do("value", key + "/last").startswith("Dernière partie"), f"{loader}: date of the last game")
            played = lambda: next(o for o in one.saved() if o["id"] == instance["id"]).get("playSeconds", 0)
            wait(lambda: played() > 0 and not one.do("value", key + "/time").endswith(" 0 min"), 20) # saved once the game is closed
            seconds = played()
            check(0 < seconds < 120 and "min" in one.do("value", key + "/time") and not one.do("value", key + "/time").endswith(" 0 min"),
                  f"{loader}: time played ({seconds} s)")
            time.sleep(1)
            for part in ("assets", "libraries", "versions", "runtime"):
                os.rename(os.path.join(folder, part), os.path.join(shared, part))
        one.quit()
        shutil.rmtree(shared, ignore_errors=True)
    return story


def play_page(exe):
    """The game from the first page, without CeroClient then with it."""
    one = Launcher("Play", exe, files={"playtime.json": json.dumps({"1.21.4": 7200, GAME: 11520})})
    seed(one.root)
    with open(os.path.join(one.root, "options.txt"), "w") as f:
        f.write("onboardAccessibility:false\nnarrator:0\nmaxFps:30\nsoundCategory_master:0.0\n")
    one.click("tab:play")
    one.click("choose-version")
    art = os.path.join(one.root, "versions-art")
    check(wait(lambda: os.path.isdir(art) and len([f for f in os.listdir(art) if not f.endswith(".tmp")]) == 16, 60), "art of the versions")
    for loader, program in (("vanilla", "Using vanilla main class"), ("cero", "Using CeroLoader")):
        one.click("choose-version") if loader == "cero" else None
        one.click("play-loader:" + loader)
        check(wait(lambda: one.click("family:1.21"), 20) or loader == "cero", f"{loader}: card")
        check(wait(lambda: one.click("release:" + GAME), 20), f"{loader}: version")
        one.picture("play-" + loader)
        check("3 h 12 min · 5 h" in one.do("value", "version-time"), f"{loader}: time played ({one.do('value', 'version-time')})")
        begin = len(one.log())
        check(one.click("play"), f"{loader}: play")
        check(wait(lambda: "textures/atlas/gui.png-atlas" in one.log()[begin:], 240), f"{loader}: the game reaches its title")
        log = one.log()[begin:]
        check(program in log and ("remap" in log or "[Cero" in log) == (loader == "cero"), f"{loader}: the right program")
        check(wait(lambda: one.click("stop"), 20) and wait(lambda: one.click("choose-version"), 30), f"{loader}: closed")
        one.click("versions-close")
        with open(os.path.join(one.root, "playtime.json")) as f:
            check(11520 < json.load(f)[GAME] < 11520 + 300, f"{loader}: the game was counted")
        one.picture("play-time")
        time.sleep(1)
    one.quit()


def main():
    shutil.rmtree(OUT, ignore_errors=True)
    os.makedirs(OUT)
    exe = os.path.join(OUT, "player")
    run.build(os.path.join(run.ROOT, "bin", "linux", "client", "libhusk.so"), exe, "player.cpp")
    # The launcher downloads it at its first start.
    shutil.copy2("/etc/ssl/certs/ca-certificates.crt", os.path.join(OUT, "cacert.pem"))
    stories = {"screens": screens, "offline": offline, "GamesA": games("GamesA", ["fabric", "quilt", "vanilla"]),
               "GamesB": games("GamesB", ["neoforge", "forge"]), "Play": play_page}
    stories = {name: story for name, story in stories.items() if name in sys.argv[1:] or not sys.argv[1:]}

    def play(name, story):
        try:
            story(exe)
        except Exception as error:
            check(False, f"{name}: {error!r}")

    threads = [threading.Thread(target=play, args=story) for story in stories.items()]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    print(f"{friends.failures} failure(s)")
    sys.exit(1 if friends.failures else 0)


if __name__ == "__main__":
    main()
