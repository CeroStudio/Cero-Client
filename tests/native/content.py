#!/usr/bin/env python3
"""Tests the mods, packs and shaders of the instances with the real launcher.

    python3 tests/native/content.py [mods] [curseforge] [offline] [packs] [share] [game]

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
import time
import urllib.parse
import urllib.request
import zipfile

import friends
import instances
import run
from friends import check, wait

OUT = os.path.join(run.ROOT, "tests", "out", "content")
GAME = "1.21.1"
PACK = "https://cdn.modrinth.com/data/1KVo5zza/versions/7neQaFiX/Fabulously.Optimized-v6.3.4.mrpack"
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
    check(one.click(modmenu), "a click on the mod")
    check(one.do("value", "details-title") == "Mod Menu" and one.do("value", "details-author").count(" · ") == 1, "shows what is known at once")
    check(wait(lambda: "Licence : " in one.do("value", "details-more") and "Mis à jour le " in one.do("value", "details-more"), 20), "then the rest")
    time.sleep(2)
    one.picture("details")
    check(one.click("details-page") and wait(lambda: open(os.path.join(OUT, "mods", "opened.txt")).read().endswith("https://modrinth.com/project/mOgUt4GM\n") if os.path.exists(os.path.join(OUT, "mods", "opened.txt")) else False), "opens its page")
    check(one.click("details-close") and not one.click("details-page"), "closes")
    check(one.click(modmenu + "/add"), "install")
    check(wait(lambda: len(one.files(FABRIC)) >= 4, 40), "with the mods it needs")
    check(wait(lambda: one.do("value", "content-message").startswith("Installé, avec"), 10), "the player is told")
    check(not one.click(modmenu + "/add"), "not twice")
    check(not [f for f in one.files(FABRIC) if f.endswith(".part")] and not [f for f in os.listdir(one.folder(FABRIC)) if f[0] == "."], "no unfinished file")
    one.click("content-browse")
    row = one.key("file", "Mod Menu")
    one.click(row)
    check(wait(lambda: "Prospector" in one.do("value", "details-author"), 20) and not one.click("details-install"), "the same for an installed mod")
    one.picture("details-installed")
    one.click("details-close")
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
    def do_POST(self):
        self.asked = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        self.do_GET()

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
        if self.command == "POST":
            answers = {"mods": {"data": [dict(mod, classId=6) for mod in found if mod["id"] in self.asked.get("modIds", [])]},
                       "mods/files": {"data": [one for one in (answers["mods/5/files"]["data"] + answers["mods/6/files"]["data"]) if one["id"] in self.asked.get("fileIds", [])]}}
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


def zipped(path, files):
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as pack:
        for name, content in files.items():
            pack.writestr(name, content if isinstance(content, (str, bytes)) else json.dumps(content))
    return path


def mrpack(files=(), path="mods/modmenu.jar", url=MODMENU, sha1=MODMENU_SHA1):
    one = {"path": path, "hashes": {"sha1": sha1}, "downloads": [url], "fileSize": 975846}
    return {"modrinth.index.json": {"formatVersion": 1, "game": "minecraft", "versionId": "1", "name": "Mon pack", "files": [one, *files],
                                    "dependencies": {"minecraft": GAME, "fabric-loader": "0.16.12"}}}


def packs(exe):
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), CurseForge)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    one = Launcher("packs", exe, url=f"http://localhost:{server.server_port}")
    folder = os.path.join(OUT, "packs")
    known = {o["id"] for o in ONES}

    def made():
        return [o for o in one.saved() if o["id"] not in known]

    def send(files):
        one.click("pack-cancel")
        one.do("import", zipped(os.path.join(folder, "pack.zip"), files))

    def clean():
        """No folder without its instance."""
        return set(os.listdir(os.path.join(one.root, "instances"))) <= {"instances.json", *(o["id"] for o in one.saved())}

    one.click("modpacks")
    check(wait(lambda: one.do("value", "project:0/title") != "", 20), "modpacks of Modrinth")
    one.picture("modpacks")

    # What a pack must not do. Nothing stays.
    server_only = {"path": "mods/server.jar", "hashes": {"sha1": "0" * 40}, "downloads": ["https://cdn.modrinth.com/none"], "env": {"client": "unsupported"}}
    bad = {"outside": mrpack(path="../../account.json"), "absolute": mrpack(path="/tmp/cero-test"), "drive": mrpack(path="C:/x.jar"),
           "program of the launcher": mrpack(path="Runtime/java21/bin/java"), "other site": mrpack(url="http://127.0.0.1:1/x.jar"),
           "without hash": mrpack(sha1=""), "nothing": {"a.txt": "a"}}
    for name, files in bad.items():
        send(files)
        check(one.shows("pack-error", "Ce fichier n'est pas un modpack valide.", 10) and not made() and wait(clean), "refused: " + name)
        one.click("pack-cancel")
    send(mrpack(sha1="1" * 40))
    check(one.shows("pack-error", "Le téléchargement a échoué.", 60) and not made() and wait(clean), "refused: another content")
    one.click("pack-cancel")

    send({**mrpack([server_only]), "overrides/config/a.txt": "server", "client-overrides/config/a.txt": "client", "overrides/config/é ü.txt": "x",
          "overrides/../../../evil.txt": "evil", "overrides/runtime/java": "evil", "other/b.txt": "b"})
    check(wait(made, 40), "import a file")
    new = made()[0]
    check((new["name"], new["mcVersion"], new["loader"], new["loaderVersion"]) == ("Mon pack", GAME, "fabric", "0.16.12"), "its version and its loader")
    at = os.path.join(one.root, "instances", new["id"])
    found = sorted(os.path.relpath(os.path.join(d, f), at) for d, _, files in os.walk(at) for f in files)
    check(found == ["config/a.txt", "config/é ü.txt", "mods/modmenu.jar"], f"only its files: {found}")
    with open(os.path.join(at, "config", "a.txt")) as f:
        check(f.read() == "client", "those of the player win")
    check(not any("evil" in f for _, _, files in os.walk(folder) for f in files) and clean(), "nothing outside")
    check(wait(lambda: one.click(f"instance:{new['id']}/content"), 5) and one.key("file", "Mod Menu") != "file:none", "the mods are recognized")
    one.click("content-back")
    known.add(new["id"])

    send({"manifest.json": {"manifestType": "minecraftModpack", "manifestVersion": 1, "name": "Curse", "overrides": "overrides",
                            "minecraft": {"version": GAME, "modLoaders": [{"id": "neoforge-21.1.90", "primary": True}]},
                            "files": [{"projectID": 5, "fileID": 77, "required": True}, {"projectID": 6, "fileID": 78, "required": True}]},
          "overrides/options.txt": "fov:1"})
    check(wait(made, 40), "a pack of CurseForge")
    new = made()[0]
    check((new["loader"], new["loaderVersion"]) == ("neoforge", "21.1.90") and one.files(new["id"]) == ["modmenu.jar"], "with its files")
    check(wait(lambda: "CurseForge : Closed mod." in one.do("value", "dialog-text"), 5), "the player is told about the one that is refused")
    one.picture("pack-missing")
    one.click("dialog-cancel")
    one.click(f"instance:{new['id']}/content")
    check(one.key("file", "Free mod") != "file:none", "the others are known")
    one.click("content-back")

    # Stopped in the middle.
    before = len(one.saved())
    one.do("type", "content-search", "")
    one.click("modpacks")
    row = one.key("project", "Fabulously Optimized")
    check(one.click(row + "/add") and wait(lambda: one.click("pack-install"), 20), "a big one")
    check(one.click("pack-cancel") and wait(lambda: clean(), 60) and len(one.saved()) == before, "stopped: nothing stays")
    one.quit()


class Keys(CurseForge):
    """Also keeps the shared lists, like server/packs.go."""
    shared = {}
    KEY = "ABCDEFGH2345"

    def do_POST(self):
        if self.path != "/api/packs":
            return super().do_POST()
        Keys.shared[self.KEY] = self.rfile.read(int(self.headers["Content-Length"]))
        self.send(201, json.dumps({"key": self.KEY, "days": 30}).encode())

    def do_GET(self):
        if not self.path.startswith("/api/packs/"):
            return super().do_GET()
        found = Keys.shared.get(self.path[11:])
        self.send(200 if found else 404, found or b"{}")

    def send(self, status, body):
        self.send_response(status)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


def share(exe):
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Keys)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    one = Launcher("share", exe, url=f"http://localhost:{server.server_port}")
    at = os.path.join(one.root, "instances", FABRIC)

    def put(name, content):
        os.makedirs(os.path.dirname(os.path.join(at, name)), exist_ok=True)
        with open(os.path.join(at, name), "wb") as f:
            f.write(content)

    def tree(id):
        at = os.path.join(one.root, "instances", id)
        return sorted(os.path.relpath(os.path.join(d, f), at) for d, _, files in os.walk(at) for f in files if f != "cero-content.json")

    def made(count):
        ok = wait(lambda: len(one.saved()) == count, 60)
        known = {o["id"] for o in ONES} | {o["id"] for o in seen}
        new = next((o for o in one.saved() if o["id"] not in known), None)
        if new:
            seen.append(new)
        return new if ok else None

    seen = []
    one.click(f"instance:{FABRIC}/content")
    one.click("content-share")
    one.click("share-key")
    check(one.shows("share-error", "Il n'y a rien à partager dans cette instance.", 20), "nothing to share")
    one.click("share-cancel")

    with urllib.request.urlopen(SODIUM) as reply:
        put("mods/sodium é.jar.disabled", reply.read())
    with urllib.request.urlopen(MODMENU) as reply:
        put("mods/modmenu.jar", reply.read())
    put("mods/mine.jar", b"mine")
    put("resourcepacks/Folder/pack.mcmeta", b"{}")
    put("config/a/b.json", b"{}")
    put("saves/World/level.dat", b"private")
    put("options.txt", b"lastServer:private")
    put("servers.dat", b"private")

    one.click("content-share")
    one.picture("share")
    check(one.click("share-file"), "export")
    file = os.path.join(one.root, "exports", "Fabric.mrpack")
    check(wait(lambda: os.path.exists(file), 60), "a file")
    check(one.shows("content-message", "Exporté : Fabric.mrpack"), "the player is told")
    with zipfile.ZipFile(file) as pack:
        index = json.loads(pack.read("modrinth.index.json"))
        inside = sorted(pack.namelist())
    check(inside == ["modrinth.index.json", "overrides/config/a/b.json", "overrides/mods/mine.jar", "overrides/resourcepacks/Folder/pack.mcmeta"], f"nothing private: {inside}")
    check(sorted(f["path"] for f in index["files"]) == ["mods/modmenu.jar", "mods/sodium é.jar.disabled"], "the others are only named")
    check(all(len(f["hashes"]["sha512"]) == 128 and f["fileSize"] > 0 for f in index["files"]) and index["dependencies"]["fabric-loader"], "as the format wants")
    one.do("import", file)
    new = made(4)
    check(new and tree(new["id"]) == ["config/a/b.json", "mods/mine.jar", "mods/modmenu.jar", "mods/sodium é.jar.disabled", "resourcepacks/Folder/pack.mcmeta"], "imported: the same files")

    # One that only CurseForge knows is not needed here: the list says where each file comes from.
    one.click(f"instance:{FABRIC}/content")
    one.click("content-share")
    one.click("share-key")
    check(one.shows("share-code", "ABCD-EFGH-2345", 30), "a key")
    check("mine.jar" in one.do("value", "share-unknown") and "Folder" in one.do("value", "share-unknown"), "the player knows what is missing")
    one.picture("share-key")
    check(one.click("share-copy"), "copied")
    one.click("share-cancel")
    sent = json.loads(Keys.shared[Keys.KEY])
    check(sorted(f["file"] for f in sent["files"]) == ["modmenu.jar", "sodium é.jar"] and sorted(sent["missing"]) == ["Folder", "mine.jar"], "only a list")
    sent["files"].append({"kind": "mods", "file": "x.jar", "sha1": MODMENU_SHA1, "site": "curseforge", "project": "5", "release": "77"})
    sent["files"] = [f for f in sent["files"] if f["file"] != "modmenu.jar"]
    Keys.shared[Keys.KEY] = json.dumps(sent).encode()

    one.click("content-back")
    one.click("modpacks")
    one.click("content-key")
    one.do("type", "key-value", "abc")
    one.click("key-install")
    check(one.do("value", "key-error") != "" and len(one.saved()) == 4, "not a key")
    one.picture("key")
    one.do("type", "key-value", "2222-2222-2222")
    one.click("key-install")
    check(one.shows("pack-error", "Cette clé n'existe pas ou ne fonctionne plus.", 20), "an unknown key")
    one.click("pack-cancel")
    one.click("content-key")
    one.do("type", "key-value", " abcd-efgh-2345 ")
    one.click("key-install")
    new = made(5)
    check(new and (new["name"], new["mcVersion"], new["loader"]) == ("Fabric", GAME, "fabric"), "installed with the key")
    check(new and tree(new["id"]) == ["mods/modmenu.jar", "mods/sodium é.jar.disabled"], "with the files of both sites")
    check(wait(lambda: "mine.jar" in one.do("value", "dialog-text"), 5), "the friend knows what is missing")
    one.picture("key-missing")
    one.click("dialog-cancel")

    # What a bad server must not do.
    for name, change in {"outside": {"file": "../../x.jar"}, "other folder": {"kind": "config"}, "without hash": {"sha1": ""}}.items():
        Keys.shared[Keys.KEY] = json.dumps({**sent, "files": [{"kind": "mods", "file": "x.jar", "sha1": MODMENU_SHA1, "site": "modrinth", **change}]}).encode()
        one.click("modpacks")
        one.click("content-key")
        one.do("type", "key-value", "ABCDEFGH2345")
        one.click("key-install")
        check(one.shows("pack-error", "Cette clé n'existe pas ou ne fonctionne plus.", 20) and len(one.saved()) == 5, "refused: " + name)
        one.click("pack-cancel")
    check(not [f for f in os.listdir(os.path.join(one.root, "instances")) if f[0] == "."], "nothing stays")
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
    """A real modpack really starts."""
    one = Launcher("game", exe)
    one.click("modpacks")
    one.click(one.key("project", "Fabulously Optimized") + "/add")
    check(wait(lambda: one.do("value", "pack-release:1/name") != "", 20), "releases")
    check(one.click("pack-release:1"), "an older one")
    chosen = one.do("value", "pack-release:1/game")
    one.picture("pack-choice")
    one.do("type", "pack-name", "Mon FO")
    one.click("pack-install")
    time.sleep(1.5)
    one.picture("pack-work")
    check(wait(lambda: len(one.saved()) == 4, 90), "installed")
    new = next(o for o in one.saved() if o["name"] == "Mon FO")
    check(new["mcVersion"] == chosen and new["loader"] == "fabric" and len(one.files(new["id"])) > 20, f"{chosen}, {len(one.files(new['id']))} mods")

    # The one whose game is already on this computer.
    path = os.path.join(OUT, "game", "pack.mrpack")
    urllib.request.urlretrieve(PACK, path)
    one.do("import", path)
    check(wait(lambda: len(one.saved()) == 5, 90), "installed from a file")
    new = next(o for o in one.saved() if o["name"] == "Fabulously Optimized")
    check(new["mcVersion"] == GAME and len(one.files(new["id"])) > 20, f"{GAME}, {len(one.files(new['id']))} mods")
    at = os.path.join(one.root, "instances", new["id"])
    instances.seed(at)
    with open(os.path.join(at, "options.txt"), "a") as f:
        f.write("onboardAccessibility:false\nnarrator:0\nmaxFps:30\nsoundCategory_master:0.0\n")
    global FABRIC
    FABRIC = new["id"]
    one.click(f"instance:{FABRIC}/play")
    check(wait(lambda: "textures/atlas/gui.png-atlas" in one.log(), 200), "the game reaches its title")
    check(os.path.exists(os.path.join(at, "config", "sodium-mixins.properties")) and not os.path.exists("config"), "the mods write in the instance")
    check("- modmenu " in one.log() and "- sodium " in one.log(), "with the mods")
    one.click(f"instance:{FABRIC}/content")
    wait(lambda: one.click("file:0/enabled"), 10)
    check(one.shows("content-message", "Fermez d'abord le jeu de cette instance."), "nothing changes while it runs")
    one.click("content-back")
    one.picture("game")
    one.click(f"instance:{FABRIC}/stop")
    wait(lambda: not one.click(f"instance:{FABRIC}/stop"), 20)
    one.quit()


def main():
    instances.OUT = OUT
    stories = {"mods": mods, "curseforge": curseforge, "offline": offline, "packs": packs, "share": share, "game": game}
    chosen = [name for name in stories if name in sys.argv[1:] or not sys.argv[1:]]
    shutil.rmtree(OUT, ignore_errors=True)
    os.makedirs(OUT)
    exe = os.path.join(OUT, "player")
    run.build(os.path.join(run.ROOT, "bin", "linux", "client", "libhusk.so"), exe, "player.cpp")
    shutil.copy2("/etc/ssl/certs/ca-certificates.crt", os.path.join(OUT, "cacert.pem"))

    def play(name):
        try:
            stories[name](exe)
        except BaseException as error: # also the launcher that does not start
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
