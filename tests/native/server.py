"""Fake server of CeroClient for tests/native/run.py. Also refuses every other site: nothing leaves the computer."""
import json
import re
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

TOKEN = "fake-token"


class Handler(BaseHTTPRequestHandler):
    skins = []  # id, name, png, favorite, worn, variant
    requests = []
    cape = ""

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
        if self.headers.get("Authorization") != f"Bearer {TOKEN}":
            return self.reply(401, {"error": "unauthorized"})
        if path == "/api/friends":
            return self.reply(200, {"friends": [
                {"name": "Zoe", "uuid": "a1", "status": "offline"},
                {"name": "Malo_with_a_very_long_name_here", "uuid": "a2", "status": "ingame"},
                {"name": "Léa", "uuid": "a3", "status": "online"}]})
        if path == "/api/library/skins" and self.command == "GET":
            return self.reply(200, {"items": [
                {"id": s["id"], "name": s["name"], "is_favorite": s["favorite"], "is_active": s["worn"],
                 "metadata": {"variant": s["variant"]}} for s in Handler.skins]})
        if path == "/api/library/skins" and self.command == "POST":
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

    do_GET = do_POST = do_PATCH = do_DELETE = handle_all


def start(skins):
    Handler.skins = skins
    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    return server
