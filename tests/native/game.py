#!/usr/bin/env python3
"""Tests the friends and the messages given to the game: the real server, the real launcher, and a fake game.

    python3 tests/native/game.py [--image NAME]

After build.py. The pictures go to tests/out/game.
"""
import json
import os
import re
import socket
import threading
import time

import friends
from chat import become_friends, chat_with, post, unread, write
from friends import check, dashed, wait

friends.OUT = os.path.join(friends.run.ROOT, "tests", "out", "game")


class Game:
    def __init__(self, player, key=None):
        port, real = player.do("bridge").split(" ")
        self.lines = []
        self.closed = False
        self.socket = socket.create_connection(("127.0.0.1", int(port)))
        self.raw("KEY;" + (real if key is None else key))
        self.raw("HELLO;CeroClient;1.8.9;CeroClient")
        self.ask("hello")
        threading.Thread(target=self.read, daemon=True).start()

    def raw(self, line):
        self.socket.sendall((line + "\n").encode())

    def ask(self, type, **values):
        self.raw("SOCIAL;" + json.dumps({"type": type, **values}, ensure_ascii=False))

    def read(self):
        for line in self.socket.makefile("r", encoding="utf-8"):
            self.lines.append(json.loads(line))
        self.closed = True

    def last(self, type):
        return next((line for line in reversed(self.lines) if line["type"] == type), {})

    def friend(self, name):
        return next((one for one in self.last("friends").get("friends", []) if one["uuid"] == dashed(name)), {})

    def texts(self):
        return [message["text"] for message in self.last("conversation").get("messages", [])]

    def close(self):
        self.socket.shutdown(socket.SHUT_RDWR)
        self.socket.close()


def log_of(name):
    with open(os.path.join(friends.OUT, name, "log.txt"), encoding="utf-8", errors="replace") as f:
        return f.read()


def messages(server, start):
    become_friends(server, "Alice", "Bruno")
    become_friends(server, "Alice", "Chloe")
    alice, bruno = start("Alice"), start("Bruno")
    check(alice.friend("Bruno") and bruno.friend("Alice"), "Alice and Bruno are friends")

    # Another program of the computer.
    for key in ("", "0" * 32):
        stranger = Game(alice, key)
        stranger.ask("open", uuid=dashed("Bruno"))
        stranger.ask("send", text="Pas moi")
        post(server, "Bruno", "Alice", "Secret")
        time.sleep(1)
        check(not stranger.lines, "nothing without the right key")
        stranger.close()
    check(len(server.ask("Alice", "GET", f"/api/messages/{dashed('Bruno')}")[1]["messages"]) == 2, "and nothing is sent")
    post(server, "Bruno", "Alice", "Salut")

    game = Game(alice)
    check(wait(lambda: game.friend("Bruno").get("status") == "online" and game.friend("Chloe").get("status") == "offline"), "the game receives the friends")
    check(wait(lambda: game.friend("Bruno").get("unread")), "with the unread messages")
    game.ask("open", uuid=dashed("Bruno"))
    check(wait(lambda: game.texts() == ["Secret", "Secret", "Salut"]), "it opens a conversation")
    check(wait(lambda: not game.friend("Bruno")["unread"] and not unread(server, "Alice")), "read in the game: read everywhere")

    # Who uses CeroClient on the server where she plays.
    def using(*ids):
        before = len(game.lines)
        game.ask("players", players=list(ids))
        wait(lambda: any(line["type"] == "players" for line in game.lines[before:]))
        return game.last("players").get("players")

    check(wait(lambda: using(dashed("Alice"), dashed("Bruno"), dashed("Chloe")) == [dashed("Alice")] and len(game.last("players")["asked"]) == 3), "only Alice plays with CeroClient")
    check(using("ALICE", "Bruno", "'; x") == ["ALICE"], "by name too")
    other = Game(bruno)
    check(wait(lambda: using(dashed("Bruno"), dashed("Chloe")) == [dashed("Bruno")]), "Bruno starts a game: Alice sees it")
    other.close()
    check(wait(lambda: using(dashed("Bruno"), dashed("Alice")) == [dashed("Alice")]), "he stops")
    bruno.do("playing", "yes")
    time.sleep(1.5)
    check(using(dashed("Bruno")) == [], "a game without CeroClient does not count")
    bruno.do("playing", "no")
    check(server.ask("Alice", "POST", "/api/players", {"players": ["x"] * 101})[0] == 400, "at most 100 players at once")

    # What is being written in the launcher stays there.
    chat_with(alice, "Chloe")
    alice.do("type", "chat-input", "pas fini")
    game.ask("send", text="  J'arrive é 🎮 \"ok\"  ")
    check(wait(lambda: game.texts()[-1:] == ["J'arrive é 🎮 \"ok\""] and not game.last("conversation")["sending"]), "it answers")
    check(chat_with(bruno, "Alice") and bruno.shows("message:4/text", "J'arrive é 🎮 \"ok\""), "Bruno receives it")
    check(alice.do("value", "chat-input") == "pas fini", "the draft of the launcher is still there")
    write(bruno, "Super")
    check(wait(lambda: game.texts()[-1:] == ["Super"]), "a message arrives in the open conversation")
    time.sleep(0.3)
    check(not game.last("message") and not unread(server, "Alice"), "read, without notification")
    chat_with(alice, "Bruno")
    check(alice.shows("message:5/text", "Super"), "the launcher shows the same conversation")
    chat_with(alice, "Chloe")
    game.ask("send", text="x" * 500)
    check(wait(lambda: game.texts()[-1:] == ["x" * 500]), "the longest message")

    game.ask("close")
    write(bruno, "Encore là ?")
    check(wait(lambda: game.last("message").get("text") == "Encore là ?" and game.last("message")["name"] == "Bruno"), "conversation closed: a notification")
    check(wait(lambda: game.friend("Bruno").get("unread") == 1), "and one unread message")

    # Refusals.
    game.ask("open", uuid=dashed("Bruno"))
    wait(lambda: game.last("conversation").get("uuid") == dashed("Bruno"))
    server.docker("stop", "--time", "3")
    check(wait(lambda: game.last("friends").get("reachable") is False, 15), "server stopped: the game knows it")
    game.ask("send", text="perdu ?")
    check(wait(lambda: game.last("failed").get("text") == "perdu ?"), "the message comes back")
    error = game.last("failed").get("error", "")
    check(" " in error, f"with a sentence: {error}")
    server.docker("start")
    check(wait(lambda: game.last("friends").get("reachable"), 40), "server back")
    for line in ("SOCIAL;", "SOCIAL;{", 'SOCIAL;{"type":"open"}', 'SOCIAL;{"type":"open","uuid":"x"}', "SOCIAL;[1]", "x" * 20000):
        game.raw(line)
    game.ask("open", uuid=dashed("Bruno"))
    check(alice.friend("Bruno"), "wrong requests change nothing")
    server.ask("Bruno", "DELETE", f"/api/friends/{dashed('Alice')}")
    check(wait(lambda: not game.friend("Bruno")), "a friend is removed")

    # Private: neither in the log of the launcher.
    log = log_of("Alice")
    key = alice.do("bridge").split(" ")[1]
    check("HELLO" in log and not re.search("Super|Secret|arrive|perdu", log) and key not in log, "the log has no message and no key")
    game.close()
    check(wait(lambda: Game(alice).socket and True), "another game can start")


def frozen(server, start):
    """A game that does not read anymore must not block the launcher."""
    become_friends(server, "Diane", "Elise")
    for i in range(120):
        post(server, "Elise" if i % 2 else "Diane", "Diane" if i % 2 else "Elise", f"{i} " + "é" * 900)
    diane = start("Diane")
    diane.friend("Elise")
    game = Game(diane)
    game.ask("open", uuid=dashed("Elise"))
    check(wait(lambda: len(game.texts()) == 50), "the last messages")
    game.ask("older")
    check(wait(lambda: len(game.texts()) == 100), "older ones")
    game.ask("older")
    check(wait(lambda: len(game.texts()) == 120 and game.last("conversation")["complete"]), "all of them")
    game.close()

    port, key = diane.do("bridge").split(" ")
    stuck = socket.socket()
    stuck.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 4096)
    stuck.connect(("127.0.0.1", int(port)))
    open_it = json.dumps({"type": "open", "uuid": dashed("Elise")})
    close_it = json.dumps({"type": "close"})
    hello = json.dumps({"type": "hello"})
    stuck.sendall(f"KEY;{key}\nSOCIAL;{hello}\n".encode() + f"SOCIAL;{open_it}\nSOCIAL;{close_it}\n".encode() * 60)
    time.sleep(1)
    started = time.time()
    check(diane.click("tab:settings") and wait(lambda: diane.do("sees", "settings") == "yes", 8), "the launcher still answers")
    check(time.time() - started < 6, f"after {time.time() - started:.1f} s")
    stuck.close()
    again = Game(diane)
    check(wait(lambda: again.friend("Elise")), "and the next game works")


def capes(server, start):
    """Farid chooses a cape in the launcher: Elise sees it in the game."""
    farid, elise = start("Farid"), start("Elise")
    theirs, game = Game(farid), Game(elise)

    def seen(*ids):
        before = len(game.lines)
        game.ask("players", players=list(ids))
        wait(lambda: any(line["type"] == "players" for line in game.lines[before:]))
        return game.last("players").get("capes")

    check(wait(lambda: seen("Farid") == {} and game.last("players")["players"] == ["Farid"]), "no cape at first")
    check(farid.click("tab:skins") and farid.click("filter:capes"), "opens the capes")
    check(wait(lambda: farid.click("cape:ceroclient")), "and takes the one of CeroClient")
    check(wait(lambda: seen("Farid", dashed("Farid"), "Elise") == {"Farid": "ceroclient", dashed("Farid"): "ceroclient"}), "Elise sees it, by name and by uuid")
    check(server.ask("Farid", "GET", "/api/cape")[1]["cape"] == "ceroclient", "the server keeps it")
    check(server.ask("Elise", "POST", "/api/cape", {"cape": "../x"})[0] == 400, "an unknown cape is refused")
    server.docker("restart", "--time", "3")
    check(wait(lambda: theirs.last("friends").get("reachable") and game.last("friends").get("reachable")
               and seen("Farid") == {"Farid": "ceroclient"}, 40), "still there after a restart of the server")
    check(farid.click("cape:none") and wait(lambda: seen("Farid") == {}), "takes it off")


if __name__ == "__main__":
    friends.main([(messages, "messages"), (frozen, "frozen"), (capes, "capes")])
