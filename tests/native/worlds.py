#!/usr/bin/env python3
"""Tests the invitations to a world: the real server, the real launchers, and fake games on both sides.

    python3 tests/native/worlds.py [--image NAME]

After build.py. The pictures go to tests/out/worlds.
"""
import hashlib
import os
import socket
import threading
import time
import urllib.error
import urllib.request

import friends
from chat import become_friends
from friends import check, dashed, token, wait
from game import Game

friends.OUT = os.path.join(friends.run.ROOT, "tests", "out", "worlds")


class World:
    """The world of the host: answers what it receives, in capitals."""

    def __init__(self):
        self.listener = socket.create_server(("127.0.0.1", 0))
        self.port = self.listener.getsockname()[1]
        self.guests = []
        threading.Thread(target=self.serve, daemon=True).start()

    def serve(self):
        while True:
            guest, _ = self.listener.accept()
            self.guests.append(guest)
            threading.Thread(target=self.answer, args=(guest,), daemon=True).start()

    def answer(self, guest):
        try:
            while data := guest.recv(65536):
                guest.sendall(data.upper())
        except OSError:
            pass
        guest.close()


def come(address):
    host, port = address.split(":")
    guest = socket.create_connection((host, int(port)))
    guest.settimeout(10)
    return guest


def says(guest, data):
    try:
        guest.sendall(data)
        answer = b""
        while len(answer) < len(data):
            part = guest.recv(65536)
            if not part:
                return None
            answer += part
        return answer
    except OSError:
        return None


def worlds(server, start):
    become_friends(server, "Alice", "Bruno")
    become_friends(server, "Alice", "Diane")
    alice, bruno = start("Alice"), start("Bruno")
    check(alice.friend("Bruno") and bruno.friend("Alice") and alice.shows("online", "1 en ligne"), "Alice and Bruno are friends")
    world, host, guest = World(), Game(alice), Game(bruno)

    host.ask("invite", uuid=dashed("Diane"), version="1.8.9", port=world.port)
    check(wait(lambda: host.last("invited").get("error") == "Cet ami n'est pas en ligne."), "an absent friend cannot be invited")
    host.ask("invite", uuid=dashed("Chloe"), version="1.8.9", port=world.port)
    check(wait(lambda: host.last("invited").get("uuid") == dashed("Chloe") and host.last("invited")["error"]), "nor a stranger")
    host.ask("invite", uuid=dashed("Bruno"), version="1.8.9", port=world.port)
    check(wait(lambda: host.last("invited").get("uuid") == dashed("Bruno") and not host.last("invited")["error"]), "Bruno is invited")
    check(wait(lambda: guest.last("invitation").get("uuid") == dashed("Alice") and guest.last("invitation")["version"] == "1.8.9"
               and guest.last("invitation")["name"] == "Alice"), "his game shows it")

    # Without being invited.
    def refused(name, path):
        request = urllib.request.Request(server.url + path, headers={"Authorization": "Bearer " + token(name)} if name else {})
        try:
            return urllib.request.urlopen(request, timeout=5).status
        except urllib.error.HTTPError as error:
            return error.code
    check(refused("Diane", f"/relay?host={dashed('Alice')}") == 403, "a friend who is not invited cannot come")
    check(refused("Chloe", f"/relay?host={dashed('Alice')}") == 403, "nor a stranger")
    check(refused(None, f"/relay?host={dashed('Alice')}") == 401, "nor someone without account")
    check(refused("Bruno", "/relay?id=" + "0" * 32) == 404, "nor with an invented number")

    guest.ask("join", uuid=dashed("Alice"))
    check(wait(lambda: guest.last("connect").get("address", "").startswith("127.0.0.1:")), "Bruno joins, through his own computer")
    first = come(guest.last("connect")["address"])
    check(says(first, b"hello") == b"HELLO", "the worlds are linked")
    delays = []
    for _ in range(50):
        begin = time.time()
        says(first, b"ping")
        delays.append(time.time() - begin)
    delays.sort()
    check(delays[25] < 0.02, f"added delay: {delays[25] * 1000:.1f} ms, at most {delays[-1] * 1000:.1f} ms")

    # Like the chunks of a world, then more than what is allowed at once.
    big = os.urandom(3_000_000).lower()
    begin = time.time()
    received = bytearray()

    def read():
        while len(received) < len(big):
            part = first.recv(65536)
            if not part:
                return
            received.extend(part)
    reader = threading.Thread(target=read)
    reader.start()
    first.sendall(big)
    reader.join(20)
    check(hashlib.sha256(received).digest() == hashlib.sha256(big.upper()).digest(), f"3 MB in both directions, intact, in {time.time() - begin:.1f} s")

    second = come(guest.last("connect")["address"])
    check(says(second, b"two") == b"TWO" and says(first, b"one") == b"ONE", "two connections at once")
    second.close()
    check(wait(lambda: says(first, b"still") == b"STILL"), "one leaves, the other stays")

    host.ask("world_closed")
    check(wait(lambda: guest.last("invitation").get("version") == ""), "Alice leaves her world: the invitation goes away")
    check(says(first, b"gone") is None, "and Bruno is disconnected")
    guest.ask("join", uuid=dashed("Alice"))
    time.sleep(0.5)
    check(len([line for line in guest.lines if line["type"] == "connect"]) == 1, "he cannot come back")

    # Not friends anymore.
    host.ask("invite", uuid=dashed("Bruno"), version="1.8.9", port=world.port)
    wait(lambda: guest.last("invitation").get("version") == "1.8.9")
    guest.ask("join", uuid=dashed("Alice"))
    wait(lambda: len([line for line in guest.lines if line["type"] == "connect"]) == 2)
    third = come(guest.last("connect")["address"])
    check(says(third, b"again") == b"AGAIN", "invited again")
    server.ask("Alice", "DELETE", f"/api/friends/{dashed('Bruno')}")
    check(says(third, b"x") is None or wait(lambda: says(third, b"x") is None), "a friend who is removed is disconnected")
    become_friends(server, "Alice", "Bruno")
    check(alice.friend("Bruno"), "friends again")

    # Without a game: the launcher asks.
    guest.close()
    time.sleep(0.5)
    host.ask("invite", uuid=dashed("Bruno"), version="1.8.9", port=world.port)
    check(bruno.shows("world-title", "Alice vous invite dans son monde") and bruno.shows("world-text", "Minecraft 1.8.9"), "without a game, the launcher asks")
    time.sleep(0.3)
    bruno.picture("invitation")
    bruno.click("world-later")
    time.sleep(0.3)
    bruno.picture("friend")
    check(bruno.click(f"friend:{dashed('Alice')}/world"), "later, from the list of friends")
    again = Game(bruno)
    check(wait(lambda: again.last("invitation").get("version") == "1.8.9"), "a game that starts receives it too")
    again.ask("join", uuid=dashed("Alice"))
    wait(lambda: again.last("connect"))
    fourth = come(again.last("connect")["address"])
    check(says(fourth, b"hi") == b"HI", "and joins")
    host.close()
    check(says(fourth, b"x") is None or wait(lambda: says(fourth, b"x") is None), "the game of Alice stops: Bruno is disconnected")
    check(wait(lambda: again.last("invitation").get("version") == ""), "and the invitation goes away")
    for name in ("Alice", "Bruno"):
        with open(os.path.join(friends.OUT, name, "log.txt"), encoding="utf-8", errors="replace") as f:
            check(token(name) not in f.read(), f"{name}: no token in the log")


if __name__ == "__main__":
    friends.main([(worlds, "worlds")])
