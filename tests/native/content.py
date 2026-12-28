#!/usr/bin/env python3
"""Tests the mods, packs and shaders of the instances with the real launcher.

    python3 tests/native/content.py [mods] [curseforge] [offline] [game]

After build.py. Uses the real Modrinth. CurseForge needs a secret key: a small local server answers in its place.
The accounts are fake. The pictures go to tests/out/content.
"""
import hashlib
import http.server
import json
import os
import shutil
import sys
import threading
import urllib.parse
import urllib.request

import friends
import instances
import run
from friends import check, wait

OUT = os.path.join(run.ROOT, "tests", "out", "content")
GAME = "1.21.1"
SODIUM = "https://cdn.modrinth.com/data/AANobbMI/versions/u1OEbNKx/sodium-fabric-0.6.13%2Bmc1.21.1.jar"
MODMENU = "https://cdn.modrinth.com/data/mOgUt4GM/versions/6lgOkclV/modmenu-11.0.5.jar"
MODMENU_SHA1 = "2321d890a25b5985eba576d7cd8fe9a9c136e33d"
ONES = [{"id": f"1700000000000{i}", "name": loader.title(), "mcVersion": GAME, "loader": loader, "loaderVersion": "", "ramMb": 1536 if i else 0,
         "createdAt": 1700000000, "lastPlayed": 0} for i, loader in enumerate(("vanilla", "fabric", "forge"))]
VANILLA, FABRIC, FORGE = (one["id"] for one in ONES)


LOCK = threading.Lock()


class Launcher(instances.Launcher):
    def __init__(self, name, exe, online=True, url="http://127.0.0.1:9"):
        with LOCK:
            instances.Offline.url = url
            super().__init__(name, exe, online, {"instances/instances.json": json.dumps(ONES)})

    def folder(self, id, kind="mods"):
        return os.path.join(self.root, "instances", id, kind)

    def files(self, id, kind="mods"):
        folder = self.folder(id, kind)
        return sorted(f for f in os.listdir(folder) if f[0] != ".") if os.path.isdir(folder) else []

    def key(self, list, title, seconds=20):
        """The row with this title."""
        found = []

        def look():
            found[:] = [f"{list}:{i}" for i in range(40) if self.do("value", f"{list}:{i}/title") == title]
            return found
        wait(look, seconds)
        return found[0] if found else list + ":none"

    def find(self, text, title):
        """From the files of the instance."""
        self.do("type", "content-search", text)
        self.click("content-browse")
        return self.key("project", title)


def mods(exe):
    one = Launcher("mods", exe)
    os.makedirs(one.folder(FABRIC))
    with urllib.request.urlopen(SODIUM) as reply, open(os.path.join(one.folder(FABRIC), "my sodium.jar"), "wb") as f:
        f.write(reply.read())
    with open(os.path.join(one.folder(FABRIC), "unknown.jar"), "wb") as f:
        f.write(b"not a mod of the site")

    check(one.click(f"instance:{FABRIC}/content"), "open")
    sodium = one.key("file", "Sodium")
    check(sodium != "file:none", "a file added by hand is recognized")
    check(one.key("file", "unknown.jar") != "file:none", "an unknown one is listed too")
    check(wait(lambda: one.click(sodium + "/update"), 20), "its update is found, and installed")
    check(wait(lambda: len(one.files(FABRIC)) == 2 and "my sodium.jar" not in one.files(FABRIC), 30), "the new file takes the place of the old one")
    check(not one.click(one.key("file", "Sodium") + "/update"), "up to date")

    modmenu = one.find("mod menu", "Mod Menu")
    one.picture("search")
    check(not one.click("content-site:curseforge"), "no CurseForge without the server")
    check(one.click(modmenu + "/add"), "install")
    check(wait(lambda: len(one.files(FABRIC)) >= 4, 40), "with the mods it needs")
    check(wait(lambda: one.do("value", "content-message").startswith("Installé, avec"), 10), "the player is told")
    check(not one.click(modmenu + "/add"), "not twice")
    check(not [f for f in one.files(FABRIC) if f.endswith(".part")] and not [f for f in os.listdir(one.folder(FABRIC)) if f[0] == "."], "no unfinished file")
    one.click("content-browse")
    row = one.key("file", "Mod Menu")
    one.picture("files")
    name = next(f for f in one.files(FABRIC) if f.startswith("modmenu"))
    with open(os.path.join(one.folder(FABRIC), name), "rb") as f:
        check(name != "modmenu-11.0.5.jar" or hashlib.sha1(f.read()).hexdigest() == MODMENU_SHA1, "the right file")
    check(one.click(row + "/enabled") and name + ".disabled" in one.files(FABRIC), "turned off")
    check(one.click(row + "/enabled") and name in one.files(FABRIC), "and on")

    api = one.key("file", "Fabric API")
    one.click(api + "/remove")
    check("ces mods en ont besoin : " in one.do("value", "dialog-text") and "Mod Menu" in one.do("value", "dialog-text"), "a needed mod: the question says by which")
    one.picture("remove")
    one.click("dialog-cancel")
    one.click(one.key("file", "unknown.jar") + "/remove")
    check(one.do("value", "dialog-text") == "« unknown.jar » sera supprimé de cette instance.", "or not")
    one.click("dialog-confirm")
    check("unknown.jar" not in one.files(FABRIC) and name in one.files(FABRIC), "deleted alone")

    # A file of the player is never replaced.
    one.click("content-back")
    os.makedirs(one.folder(FORGE))
    one.click(f"instance:{FORGE}/content")
    jei = one.find("jei", "Just Enough Items (JEI)")
    one.click(jei + "/add")
    check(wait(lambda: one.files(FORGE), 30), "a mod for Forge")
    jar = one.files(FORGE)[0]
    check("forge" in jar.lower() and "neoforge" not in jar.lower(), "of the right loader: " + jar)
    check(wait(lambda: one.do("value", "content-message") != "" or not one.click(jei + "/add"), 5), "added")
    os.remove(os.path.join(one.root, "instances", FORGE, "cero-content.json"))
    with open(os.path.join(one.folder(FORGE), jar), "w") as f:
        f.write("mine")
    one.click("content-back")
    one.click(f"instance:{FORGE}/content")
    one.key("file", jar)
    one.click(one.find("jei", "Just Enough Items (JEI)") + "/add")
    check(one.shows("content-message", f"Un autre fichier porte déjà le nom {jar}.", 30), "the file of the player stays")
    with open(os.path.join(one.folder(FORGE), jar)) as f:
        check(f.read() == "mine", "untouched")

    one.click("content-back")
    one.click(f"instance:{VANILLA}/content")
    check(not one.click("content-kind:mod") and not one.click("content-kind:shader"), "without a loader, no mods")
    one.click("content-browse")
    check(wait(lambda: one.do("value", "project:0/title") != "", 20), "but packs")
    one.do("scroll", "content-found")
    check(one.click("content-more") and wait(lambda: one.do("value", "project:20/title") != "", 20), "more of them")
    one.do("top", "content-found")
    one.click("project:0/add")
    check(wait(lambda: any(f.endswith(".zip") for f in one.files(VANILLA, "resourcepacks")), 60), "a pack")
    one.picture("packs")
    one.do("type", "content-search", "qzxqzxqzx nothing")
    one.click("content-browse")
    one.click("content-browse")
    check(one.shows("content-empty", "Aucun résultat pour cette version", 20), "nothing found")
    one.quit()


class CurseForge(http.server.BaseHTTPRequestHandler):
    """Answers like the real one, with one mod whose file is on Modrinth, and one that refuses other launchers."""
    def do_GET(self):
        address = urllib.parse.urlparse(self.path)
        asked = urllib.parse.parse_qs(address.query)
        hashes = [{"value": MODMENU_SHA1, "algo": 1}, {"value": "0" * 32, "algo": 2}]
        file = {"id": 77, "displayName": "11.0.5", "fileDate": "2026-09-24T19:00:03Z", "releaseType": 1, "fileName": "modmenu.jar", "hashes": hashes, "dependencies": []}
        path = address.path.replace("/api/curseforge/", "")
        found = [{"id": i, "name": name, "summary": "For the test", "downloadCount": 1234567, "authors": [{"name": "Someone"}], "logo": None}
                 for i, name in ((5, "Free mod"), (6, "Closed mod"))]
        answers = {"status": {"ok": True}, "mods/search": {"data": found, "pagination": {"totalCount": 2}},
                   "mods/5": {"data": found[0]}, "mods/6": {"data": found[1]},
                   "mods/5/files": {"data": [dict(file, modId=5, downloadUrl=MODMENU)]}, "mods/6/files": {"data": [dict(file, id=78, modId=6, downloadUrl=None)]}}
        good = path in answers and ("Bearer " in self.headers.get("Authorization", "")) and \
            (path != "mods/search" or (asked["classId"], asked["gameVersion"], asked["modLoaderType"]) == (["6"], [GAME], ["4"]))
        body = json.dumps(answers.get(path, {})).encode()
        self.send_response(200 if good else 404)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


def curseforge(exe):
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), CurseForge)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    one = Launcher("curseforge", exe, url=f"http://localhost:{server.server_port}")
    one.click(f"instance:{FABRIC}/content")
    one.click("content-browse")
    check(wait(lambda: one.click("content-site:curseforge"), 10), "CurseForge is offered")
    free = one.key("project", "Free mod")
    check(one.do("value", free + "/details") == "Someone · 1,2M téléchargements", "with its numbers")
    one.click(one.key("project", "Closed mod") + "/add")
    check(one.shows("content-message", "L'auteur de « Closed mod » n'autorise le téléchargement que sur le site de CurseForge.", 20), "an author can refuse")
    one.picture("curseforge")
    one.click(free + "/add")
    check(wait(lambda: one.files(FABRIC) == ["modmenu.jar"], 30), "install")
    one.click("content-browse")
    check(one.key("file", "Free mod") != "file:none", "and it is in the list")
    one.quit()


def offline(exe):
    one = Launcher("offline", exe, False)
    os.makedirs(one.folder(FABRIC))
    with open(os.path.join(one.folder(FABRIC), "a.jar"), "w") as f:
        f.write("a")
    one.click(f"instance:{FABRIC}/content")
    row = one.key("file", "a.jar")
    check(one.click(row + "/enabled") and one.files(FABRIC) == ["a.jar.disabled"], "the files without connection")
    one.click("content-browse")
    check(one.shows("content-empty", "Impossible de joindre le site.", 20), "the player is told")
    one.quit()


def game(exe):
    """The mods really start with the game."""
    one = Launcher("game", exe)
    instances.seed(os.path.join(one.root, "instances", FABRIC))
    with open(os.path.join(one.root, "instances", FABRIC, "options.txt"), "w") as f:
        f.write("onboardAccessibility:false\nnarrator:0\nmaxFps:30\nsoundCategory_master:0.0\n")
    one.click(f"instance:{FABRIC}/content")
    one.click(one.find("mod menu", "Mod Menu") + "/add")
    check(wait(lambda: len(one.files(FABRIC)) >= 2 and "Installé, avec" in one.do("value", "content-message"), 40), "installed")
    one.click("content-back")
    one.click(f"instance:{FABRIC}/play")
    check(wait(lambda: "textures/atlas/gui.png-atlas" in one.log(), 200), "the game reaches its title")
    check("- modmenu " in one.log() and "- fabric-api " in one.log(), "with the mods")
    one.click(f"instance:{FABRIC}/content")
    one.click(one.key("file", "Mod Menu") + "/enabled")
    check(one.shows("content-message", "Fermez d'abord le jeu de cette instance."), "nothing changes while it runs")
    one.click("content-back")
    one.picture("game")
    one.click(f"instance:{FABRIC}/stop")
    wait(lambda: not one.click(f"instance:{FABRIC}/stop"), 20)
    one.quit()


def main():
    instances.OUT = OUT
    stories = {"mods": mods, "curseforge": curseforge, "offline": offline, "game": game}
    chosen = [name for name in stories if name in sys.argv[1:] or not sys.argv[1:]]
    shutil.rmtree(OUT, ignore_errors=True)
    os.makedirs(OUT)
    exe = os.path.join(OUT, "player")
    run.build(os.path.join(run.ROOT, "bin", "linux", "client", "libhusk.so"), exe, "player.cpp")
    shutil.copy2("/etc/ssl/certs/ca-certificates.crt", os.path.join(OUT, "cacert.pem"))

    def play(name):
        try:
            stories[name](exe)
        except Exception as error:
            check(False, f"{name}: {error!r}")

    threads = [threading.Thread(target=play, args=(name,)) for name in chosen]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    print(f"{friends.failures} failure(s)")
    sys.exit(1 if friends.failures else 0)


if __name__ == "__main__":
    main()
