#!/usr/bin/env python3
"""Tests the friends from end to end: the real server, and the real launcher of two players.

    python3 tests/native/friends.py [--image NAME]

After build.py. The server of server/ runs in Docker with an empty database that is deleted at the end, only
reachable from this computer. Only the accounts are fake: the server asks them to a local copy of the site of
Minecraft. The pictures go to tests/out/friends.
"""
import json
import os
import shutil
import signal
import socket
import ssl
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request

import run

OUT = os.path.join(run.ROOT, "tests", "out", "friends")
SITE = "api.minecraftservices.com"
# The order of the ids matters to the server: requests are tested in both directions.
PLAYERS = {
    "Alice": "ffffffffffff4fffffffffffffffffff",
    "Bruno": "11111111111141111111111111111111",
    "Diane": "22222222222242222222222222222222",
    "Chloe": "88888888888848888888888888888888",
    "Elise": "33333333333343333333333333333333",
    "Farid": "44444444444444444444444444444444",
    "Gina": "77777777777777777777777777777777",
    "Hugo": "88888888888888888888888888888888",
}
failures = 0


def certificate():
    """For the local servers. Trusted by the launchers of the test only."""
    folder = os.path.join(OUT, "tls")
    os.makedirs(folder)
    key, cert = os.path.join(folder, "key.pem"), os.path.join(folder, "cert.pem")
    openssl("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2", "-keyout", key, "-out", cert,
            "-subj", "/CN=CeroClient test", "-addext", "subjectAltName=IP:127.0.0.1")
    os.environ["SSL_CERT_FILE"] = cert
    # The launcher reads the authorities next to its program.
    with open(os.path.join(OUT, "cacert.pem"), "w") as out:
        for path in (os.path.join(run.ROOT, "bin", "linux", "client", "cacert.pem"), cert):
            if os.path.exists(path):
                with open(path) as f:
                    out.write(f.read() + "\n")


def token(name):
    return f"fake-token-of-the-player-{name}"


def dashed(name):
    u = PLAYERS[name]
    return "-".join((u[:8], u[8:12], u[12:16], u[16:20], u[20:]))


def check(ok, what):
    global failures
    print("ok    " if ok else "FAILED", what, flush=True)
    failures += not ok


def wait(ready, seconds=5):
    end = time.time() + seconds
    while time.time() < end:
        if ready():
            return True
        time.sleep(0.05)
    return False


def openssl(*args):
    subprocess.run(["openssl", *args], check=True, capture_output=True)


class Accounts:
    """Proxy of the server. Knows one site, and gives the profile of the fake players."""

    def __init__(self, address, folder):
        key, cert = os.path.join(folder, "key.pem"), os.path.join(folder, "cert.pem")
        openssl("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2", "-keyout", key, "-out", cert,
                "-subj", "/CN=CeroClient test", "-addext", f"subjectAltName=DNS:{SITE}")
        self.context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        self.context.load_cert_chain(cert, key)
        self.listener = socket.create_server((address, 0))
        self.port = self.listener.getsockname()[1]
        threading.Thread(target=self.serve, daemon=True).start()

    def serve(self):
        while True:
            client, _ = self.listener.accept()
            threading.Thread(target=self.answer, args=(client,), daemon=True).start()

    @staticmethod
    def headers(stream):
        data = b""
        while b"\r\n\r\n" not in data:
            part = stream.recv(4096)
            if not part:
                return ""
            data += part
        return data.decode()

    def answer(self, client):
        try:
            if not self.headers(client).startswith(f"CONNECT {SITE}:443 "):
                return client.sendall(b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n")
            client.sendall(b"HTTP/1.1 200 OK\r\n\r\n")
            with self.context.wrap_socket(client, server_side=True) as stream:
                request = self.headers(stream)
                name = next((n for n in PLAYERS if f"Bearer {token(n)}\r\n" in request), None)
                body = json.dumps({"id": PLAYERS[name], "name": name} if name else {}).encode()
                status = "200 OK" if name else "401 Unauthorized"
                stream.sendall(f"HTTP/1.1 {status}\r\nContent-Length: {len(body)}\r\nConnection: close\r\n\r\n".encode() + body)
        except OSError:
            pass
        finally:
            client.close()


class Server:
    def __init__(self, image, folder, name):
        gateway = subprocess.check_output(["docker", "network", "inspect", "bridge", "--format", "{{(index .IPAM.Config 0).Gateway}}"], text=True).strip()
        accounts = Accounts(gateway, folder)
        self.name = f"cero-friends-test-{os.getpid()}-{name}"
        with socket.create_server(("127.0.0.1", 0)) as free:
            self.port = free.getsockname()[1]
        self.url = f"https://127.0.0.1:{self.port}"
        subprocess.run(["docker", "run", "--detach", "--name", self.name, "--publish", f"127.0.0.1:{self.port}:3134",
                        "--volume", f"{folder}/cert.pem:/cert.pem:ro", "--volume", f"{OUT}/tls:/tls:ro",
                        "--env", "TLS_CERT=/tls/cert.pem", "--env", "TLS_KEY=/tls/key.pem", "--env", "SSL_CERT_FILE=/cert.pem",
                        "--env", f"HTTPS_PROXY=http://{gateway}:{accounts.port}", image], check=True, capture_output=True)

    def ready(self):
        try:
            return urllib.request.urlopen(self.url + "/health", timeout=1).status == 200
        except OSError:
            return False

    def docker(self, *command):
        subprocess.run(["docker", command[0], *command[1:], self.name], check=True, capture_output=True)

    def ask(self, name, method, path, body=None):
        """Like the launcher of a player, without its window."""
        request = urllib.request.Request(self.url + path, method=method, data=json.dumps(body).encode() if body else None,
                                         headers={"Authorization": "Bearer " + token(name), "Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(request, timeout=5) as reply:
                return reply.status, json.load(reply)
        except urllib.error.HTTPError as error:
            return error.code, json.load(error)

    def delete(self):
        with open(os.path.join(OUT, self.name.rsplit("-", 1)[1] + ".txt"), "w") as f:
            subprocess.run(["docker", "logs", self.name], stdout=f, stderr=subprocess.STDOUT)
        subprocess.run(["docker", "rm", "--force", "--volumes", self.name], capture_output=True)


class Player:
    def __init__(self, name, server, exe, out=None, online=False, files=None, x11=False):
        """online: can reach the Internet. files: put in the folder of the launcher before the start. x11: instead of Wayland."""
        self.name = name
        folder = os.path.join(out or OUT, name)
        home, runtime = os.path.join(folder, "home"), os.path.join(folder, "run")
        os.makedirs(os.path.join(home, ".ceroclient"))
        os.makedirs(runtime, mode=0o700)
        with open(os.path.join(home, ".ceroclient", "account.json"), "w") as f:
            json.dump({"name": name, "uuid": PLAYERS[name], "mc_token": token(name), "ms_refresh": "none", "saved_at": time.time()}, f)
        with open(os.path.join(home, ".ceroclient", "settings.json"), "w") as f:
            json.dump({"lang": "fr"}, f)
        for path, content in (files or {}).items():
            path = os.path.join(home, ".ceroclient", path)
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "wb") as f:
                f.write(content if isinstance(content, bytes) else content.encode())
        # Nothing answers at the address of the proxy: only the local server can be reached.
        # What the launcher opens with another application is only noted.
        tools = os.path.join(folder, "tools")
        os.makedirs(tools)
        with open(os.path.join(tools, "xdg-open"), "w") as f:
            f.write(f'#!/bin/sh\necho "$1" >> "{folder}/opened.txt"\n')
        os.chmod(os.path.join(tools, "xdg-open"), 0o755)
        env = {**os.environ, "PATH": tools + ":" + os.environ["PATH"], "HOME": home, "XDG_RUNTIME_DIR": runtime, "CERO_API": server.url,
               # Nobody answers there.
               **dict.fromkeys(("CERO_MOJANG", "CERO_TEXTURES", "CERO_LABY"), "http://127.0.0.1:1"),
               "http_proxy": "http://127.0.0.1:9", "https_proxy": "http://127.0.0.1:9", "no_proxy": "127.0.0.1",
               "KWIN_SCREENSHOT_NO_PERMISSION_CHECKS": "1", "KWIN_WAYLAND_NO_PERMISSION_CHECKS": "1"}
        for key in ("WAYLAND_DISPLAY", "DISPLAY", *(("http_proxy", "https_proxy") if online else ())):
            env.pop(key, None)
        env["ALSOFT_DRIVERS"] = "null"
        # The address of such a socket must be short.
        self.path = os.path.relpath(os.path.join(folder, "command"))
        script = os.path.join(folder, "start.sh")
        with open(script, "w") as f:
            f.write(f'#!/bin/sh\n{"unset WAYLAND_DISPLAY" if x11 else ""}\n"{sys.executable}" -B "{run.ROOT}/tests/native/tray.py" &\nexec "{exe}" "{run.ROOT}/bin/assets/assets.dat" "{self.path}" > "{folder}/log.txt" 2>&1\n')
        os.chmod(script, 0o755)
        self.process = subprocess.Popen(["dbus-run-session", "kwin_wayland", "--virtual", "--no-lockscreen", "--xwayland", "--exit-with-session", script],
                                        env=env, stdout=subprocess.DEVNULL, stderr=open(os.path.join(folder, "session.txt"), "w"))
        self.socket = socket.socket(socket.AF_UNIX)
        if not wait(self.connect, 15):
            sys.exit(f"{name}: the launcher does not start, see {folder}/log.txt")
        self.lines = self.socket.makefile("r", encoding="utf-8")

    def connect(self):
        try:
            self.socket.connect(self.path)
            return True
        except OSError:
            return False

    def do(self, *command):
        self.socket.sendall(("\t".join(command) + "\n").encode())
        return self.lines.readline().rstrip("\n")

    def click(self, id):
        return self.do("click", id) == "ok"

    def shows(self, id, text, seconds=5):
        return wait(lambda: self.do("value", id) == text, seconds)

    def friend(self, name, shown=True, seconds=5):
        return self.shows(f"friend:{dashed(name)}/name", name if shown else "", seconds)

    def request(self, name, shown=True):
        return self.shows(f"request:{dashed(name)}/name", name if shown else "")

    def add(self, name):
        self.click("add-friend")
        self.do("type", "friend-name", name)
        return self.click("friend-add-send")

    def picture(self, name):
        self.do("shot", os.path.join(OUT, name + ".png"))

    def quit(self):
        try:
            self.do("quit")
            self.process.wait(10)
        except (OSError, subprocess.TimeoutExpired):
            self.process.terminate()


def status_of(server, viewer, name):
    friends = server.ask(viewer, "GET", "/api/friends")[1]["friends"]
    return next((f["status"] for f in friends if f["uuid"] == dashed(name)), None)


def scenario(server, start):
    alice = start("Alice")
    check(alice.shows("online", "0 en ligne") and alice.shows("friends-hint", "Aucun ami pour le moment"), "no friend at first")
    alice.picture("empty")

    alice.add("Bruno")
    check(alice.shows("friend-add-message", "Ce joueur ne s'est jamais connecté à CeroClient."), "a player never seen cannot be added")
    alice.picture("add-unknown")
    alice.do("type", "friend-name", "alice")
    alice.click("friend-add-send")
    check(alice.shows("friend-add-message", "Vous ne pouvez pas vous ajouter vous-même."), "nor yourself")
    alice.click("friend-add-cancel")

    bruno = start("Bruno")
    check(bruno.shows("friends-hint", "Aucun ami pour le moment"), "Bruno arrives")

    # Request, refused, then accepted.
    check(alice.add("bruno"), "Alice asks Bruno")
    check(bruno.shows("requests-count", "1"), "Bruno sees it at once")
    alice.click("requests")
    check(alice.request("Bruno"), "Alice sees what she sent, with the right name")
    check(alice.shows("friends.sent", "Envoyées"), "under its title")
    alice.picture("sent")
    check(not alice.click(f"request:{dashed('Bruno')}/accept"), "and cannot accept it herself")
    alice.click("requests-close")
    alice.add("Bruno")
    check(alice.shows("friend-add-message", "Demande déjà envoyée."), "she cannot ask twice")
    alice.click("friend-add-cancel")
    bruno.click("requests")
    check(bruno.request("Alice"), "Bruno opens his requests")
    server.ask("Chloe", "GET", "/api/friends")
    server.ask("Chloe", "POST", "/api/friends/add", {"username": "Bruno"})
    check(bruno.request("Chloe"), "another one arrives while they are open")
    bruno.picture("received")
    check(bruno.click(f"request:{dashed('Alice')}/decline") and bruno.request("Alice", False), "he refuses the one of Alice")
    check(alice.request("Bruno", False), "it disappears for Alice")
    check(bruno.click(f"request:{dashed('Chloe')}/accept") and bruno.friend("Chloe"), "he accepts the one of Chloe")
    check(bruno.shows("online", "0 en ligne"), "Chloe has no launcher open: she is offline")
    bruno.click("requests-close")
    alice.add("Bruno")
    check(bruno.request("Alice"), "Alice asks again")
    bruno.click("requests")
    check(bruno.click(f"request:{dashed('Alice')}/accept"), "Bruno accepts")
    check(bruno.friend("Alice") and alice.friend("Bruno"), "both see their friend")
    check(alice.shows("online", "1 en ligne") and bruno.shows("online", "1 en ligne"), "online")
    bruno.click("requests-close")

    # Presence.
    alice.do("playing", "yes")
    check(wait(lambda: status_of(server, "Bruno", "Alice") == "ingame"), "Alice plays: the server knows it")
    time.sleep(0.3)
    bruno.picture("ingame")
    alice.do("playing", "no")
    check(wait(lambda: status_of(server, "Bruno", "Alice") == "online"), "Alice stops playing")
    bruno.quit()
    check(alice.shows("online", "0 en ligne"), "Bruno leaves: offline at once")
    alice.picture("offline")
    shutil.rmtree(os.path.join(OUT, "Bruno"))
    bruno = start("Bruno")
    check(alice.shows("online", "1 en ligne") and bruno.friend("Alice"), "Bruno comes back")

    # The server restarts.
    server.docker("stop", "--time", "3")
    check(alice.shows("friends-hint", "Serveur indisponible, nouvelle tentative automatique...", 15), "server stopped: Alice is told")
    check(alice.shows("online", "0 en ligne") and bruno.shows("online", "0 en ligne", 15), "and nobody is shown online")
    alice.picture("maintenance")
    server.docker("start")
    check(alice.friend("Bruno", seconds=40) and alice.shows("online", "1 en ligne", 40), "server back: so are the friends")
    check(bruno.shows("online", "1 en ligne", 40), "for Bruno too")

    # Both ask each other: no need to accept.
    check(alice.click(f"friend:{dashed('Bruno')}/remove"), "Alice removes Bruno")
    check(alice.shows("dialog-text", "Bruno ne verra plus quand vous êtes en ligne."), "after a question")
    alice.picture("remove")
    check(alice.click("dialog-confirm") and alice.friend("Bruno", False) and bruno.friend("Alice", False), "gone on both sides")
    bruno.add("Alice")
    check(alice.shows("requests-count", "1"), "Bruno asks Alice")
    bruno.click("requests")
    check(bruno.request("Alice"), "Bruno sees the right name too")
    check(bruno.click(f"request:{dashed('Alice')}/decline") and bruno.request("Alice", False), "he cancels")
    alice.click("requests")
    check(alice.request("Bruno", False), "it disappears for Alice")
    alice.click("requests-close")
    bruno.click("requests-close")
    bruno.add("Alice")
    alice.shows("requests-count", "1")
    alice.add("Bruno")
    check(alice.friend("Bruno") and bruno.friend("Alice"), "asking back accepts")

    # A blocked player cannot come back.
    server.ask("Alice", "POST", "/api/friends/block", {"uuid": dashed("Bruno")})
    server.ask("Bruno", "POST", "/api/friends/block", {"uuid": dashed("Alice")})
    check(server.ask("Bruno", "DELETE", f"/api/friends/{dashed('Alice')}")[0] == 403, "a blocked player cannot unblock himself")
    bruno.add("Alice")
    check(bruno.shows("friend-add-message", "Vous ne pouvez pas ajouter ce joueur."), "nor ask again")
    check(server.ask("Alice", "DELETE", f"/api/friends/{dashed('Bruno')}")[0] == 200, "the one who blocked can")
    bruno.click("friend-add-cancel")

    # Signs out.
    bruno.click("tab:settings")
    bruno.click("section:account")
    bruno.click("logout")
    bruno.click("dialog-confirm")
    check(wait(lambda: bruno.friend("Chloe", False)), "nothing is left after signing out")
    server.ask("Alice", "POST", "/api/friends/add", {"username": "Chloe"})
    server.ask("Chloe", "POST", "/api/friends/add", {"username": "Alice"})
    check(alice.friend("Chloe") and alice.shows("online", "0 en ligne"), "a friend without launcher is offline")


def long_game(server, start):
    """The server checks the accounts again after one minute: that must not end the game of the player."""
    diane = start("Diane")
    server.ask("Chloe", "GET", "/api/friends")
    diane.shows("friends-hint", "Aucun ami pour le moment")
    server.ask("Diane", "POST", "/api/friends/add", {"username": "Chloe"})
    server.ask("Chloe", "POST", "/api/friends/add", {"username": "Diane"})
    diane.do("playing", "yes")
    wait(lambda: status_of(server, "Chloe", "Diane") == "ingame")
    time.sleep(61)
    server.ask("Diane", "GET", "/api/friends")
    check(status_of(server, "Chloe", "Diane") == "ingame", "still in game after one minute")


def main(stories):
    """Each story has its own server, and they run at the same time."""
    image = sys.argv[sys.argv.index("--image") + 1] if "--image" in sys.argv else None
    shutil.rmtree(OUT, ignore_errors=True)
    folder = os.path.join(OUT, "server")
    os.makedirs(folder)
    certificate()
    if not image:
        image = "cero-friends-test"
        subprocess.run(["docker", "build", "--quiet", "--tag", image, os.path.join(run.ROOT, "server")], check=True, stdout=subprocess.DEVNULL)
    exe = os.path.join(OUT, "player")
    run.build(os.path.join(run.ROOT, "bin", "linux", "client", "libhusk.so"), exe, "player.cpp")
    # A stopped test also deletes its servers.
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(1))
    servers, players = [], []

    def play(story, name):
        os.makedirs(os.path.join(folder, name))
        server = Server(image, os.path.join(folder, name), name)
        servers.append(server)

        def start(player, **options):
            players.append(Player(player, server, exe, **options))
            return players[-1]

        try:
            check(wait(server.ready, 10), f"server of the {name}")
            story(server, start)
        except Exception as error:
            check(False, f"{name}: {error!r}")

    try:
        threads = [threading.Thread(target=play, args=story, daemon=True) for story in stories]
        for thread in threads:
            thread.start()
        for thread in threads:
            thread.join()
    finally:
        for player in players:
            if player.process.poll() is None:
                player.quit()
        for server in servers:
            server.delete()
    print(f"{failures} failure(s)")
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    main([(scenario, "friends"), (long_game, "presence")])
