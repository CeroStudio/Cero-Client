"""Fake server of CeroClient for tests/native/run.py. Also refuses every other site: nothing leaves the computer."""
import json
import re
import struct
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

TOKEN = "fake-token"


def cape(color):
    """Like those of Mojang: the outside with a border, then the inside."""
    rows = b""
    for y in range(32):
        rows += b"\0"
        for x in range(64):
            edge = x in (1, 10) or y in (1, 16)
            rows += bytes([*(255 if edge else part for part in color), 255])
    chunk = lambda kind, data: struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 64, 32, 8, 6, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b"")


class Handler(BaseHTTPRequestHandler):
    skins = []  # id, name, png, favorite, worn, variant
    requests = []
    cape = ""
    mojang = [["1a-1", "Migrator", "aa1", (200, 30, 30), True], ["1a-2", "Vanilla", "aa2", (20, 120, 200), False]]
    down = ""  # "mojang" or "laby": chosen by the test with /down/<name>
    old = {}  # hash: png
    leaked = False  # the token went to a site that must not have it

    def log_message(self, *args):
        pass

    def do_CONNECT(self):
        self.send_error(403)

    def reply(self, status, body, kind="application/json"):
        data = body if isinstance(body, bytes) else json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def handle_all(self):
        # Used as a proxy: the path is the whole address.
        path = re.sub(r"^http://[^/]+", "", self.path)
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        Handler.requests.append(f"{self.command} {path}")
        if path.startswith("/down/"):
            Handler.down = path[6:]
            return self.reply(200, {})
        if path.startswith(("/texture/", "/api/v3/")):
            Handler.leaked |= "Authorization" in self.headers
            return self.public(path)
        if self.headers.get("Authorization") != f"Bearer {TOKEN}":
            return self.reply(401, {"error": "unauthorized"})
        if path.startswith("/minecraft/profile"):
            if Handler.down == "mojang":
                return self.reply(429, {})
            if path.endswith("/capes/active"):
                wanted = json.loads(body)["capeId"] if self.command == "PUT" else None
                for one in Handler.mojang:
                    one[4] = one[0] == wanted
            return self.reply(200, {"capes": [
                {"id": c[0], "alias": c[1], "url": "http://textures.minecraft.net/texture/" + c[2],
                 "state": "ACTIVE" if c[4] else "INACTIVE"} for c in Handler.mojang]})
        if path == "/api/friends":
            return self.reply(200, {"friends": [
                {"name": "Zoe", "uuid": "a1", "status": "offline"},
                {"name": "Malo_with_a_very_long_name_here", "uuid": "a2", "status": "ingame"},
                {"name": "Léa", "uuid": "a3", "status": "online"}]})
        if path == "/api/library/skins" and self.command == "GET":
            return self.reply(200, {"items": [
                {"id": s["id"], "name": s["name"], "is_favorite": s["favorite"], "is_active": s["worn"],
                 "metadata": {"variant": s["variant"]}} for s in Handler.skins]})
        if path.startswith("/api/library/skins?variant=") or path == "/api/library/skins" and self.command == "POST":
            name = re.search(rb'filename="([^"]+)"', body).group(1).decode()
            png = body[body.index(b"\x89PNG"):body.rindex(b"\r\n--")]
            skin = {"id": 99, "name": name, "png": png, "favorite": False, "worn": False, "variant": "classic"}
            Handler.skins.insert(0, skin)
            return self.reply(201, {"item": {"id": 99}})
        if path == "/api/cape":
            if self.command == "POST":
                Handler.cape = json.loads(body)["cape"]
            return self.reply(200, {"cape": Handler.cape, "capes": ["ceroclient", "from-a-newer-server"]})
        found = re.match(r"/api/library/skins/(\d+)(/\w+)?$", path)
        skin = found and next((s for s in Handler.skins if s["id"] == int(found[1])), None)
        if not skin:
            return self.reply(404, {"error": "not_found"})
        if found[2] == "/file":
            return self.reply(200, skin["png"], "image/png")
        if found[2] == "/apply":
            for other in Handler.skins:
                other["worn"] = other is skin
        elif self.command == "PATCH":
            skin["favorite"] = json.loads(body)["is_favorite"]
        elif self.command == "DELETE":
            Handler.skins.remove(skin)
        self.reply(200, {"ok": True})

    def public(self, path):
        name = path.split("/")[-1]
        if name == "textures":
            if Handler.down == "laby":
                return self.reply(503, {})
            days = ["2021-03-09", "2024-11-30", "2022-12-15"]
            return self.reply(200, {"SKIN": [
                {"image_hash": key, "last_seen_at": day + "T08:28:12+00:00", "slim_skin": False, "active": i == 1}
                for i, (key, day) in enumerate(zip(Handler.old, days))] + [{"image_hash": "../bad", "last_seen_at": None}]})
        png = Handler.old.get(name[:-4]) or next((cape(c[3]) for c in Handler.mojang if c[2] == name), None)
        return self.reply(200, png, "image/png") if png else self.reply(404, {})

    do_GET = do_POST = do_PUT = do_PATCH = do_DELETE = handle_all


def start(skins):
    Handler.skins = skins
    # The first one is also in the library.
    Handler.old = {"0a1": skins[1]["png"], "0a2": skins[3]["png"], "0a3": skins[6]["png"] + b"\0"}
    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    return server
