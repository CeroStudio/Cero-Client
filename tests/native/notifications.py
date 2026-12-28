#!/usr/bin/env python3
"""Tests the notifications above the other applications: the real server and the real launchers.

    python3 tests/native/notifications.py [--image NAME]

After build.py. The pictures of the whole screen go to tests/out/notices.
"""
import os
import sys
import time

import friends
from chat import post
from friends import check, dashed, wait

friends.OUT = os.path.join(friends.run.ROOT, "tests", "out", "notices") # short: the sockets of the sessions are in it


def notice(player, action, part, text, seconds=5):
    return wait(lambda: player.do("notice-value", f"notice:{action}/{part}") == text, seconds)


def screen(player, name):
    time.sleep(0.4)
    path = os.path.join(friends.OUT, name + ".png")
    check(player.do("run", f"timeout 20 spectacle -b -n -f -o '{path}' 2> /dev/null") == "ok" and os.path.exists(path), f"picture {name}")


def away(player):
    player.do("hide")
    check(wait(lambda: player.do("focused") == "no"), "the player leaves the launcher")


def story(x11):
    def play(server, start):
        bruno = start("Bruno", x11=x11, out=os.path.join(friends.OUT, "x11" if x11 else "wayland"))
        name = "x11-" if x11 else "wayland-"
        check(bruno.shows("friends-hint", "Aucun ami pour le moment"), "Bruno is alone")
        check(wait(lambda: bruno.do("focused") == "yes"), "he uses the launcher")
        server.ask("Alice", "GET", "/api/friends")
        server.ask("Alice", "POST", "/api/friends/add", {"username": "Bruno"})
        check(bruno.shows("requests-count", "1") and notice(bruno, "requests", "title", ""), "a request is only shown in the launcher")
        server.ask("Alice", "DELETE", f"/api/friends/{dashed('Bruno')}")
        away(bruno)
        server.ask("Alice", "POST", "/api/friends/add", {"username": "Bruno"})
        check(notice(bruno, "requests", "title", "Alice") and notice(bruno, "requests", "text", "Vous a envoyé une demande d'ami"), "a request when he is elsewhere")
        screen(bruno, name + "request")
        check(bruno.do("notice-click", "notice:requests") == "ok" and bruno.request("Alice"), "a click opens the requests")
        check(notice(bruno, "requests", "title", ""), "and closes the notification")
        check(wait(lambda: bruno.do("focused") == "yes"), "the launcher is back")
        bruno.click(f"request:{dashed('Alice')}/accept")
        check(bruno.friend("Alice"), "Alice is a friend")
        bruno.click("requests-close")

        alice = start("Alice", out=os.path.join(friends.OUT, "x11" if x11 else "wayland"))
        check(alice.friend("Bruno"), "Alice opens her launcher")
        away(bruno)
        chat = "chat:" + dashed("Alice")
        post(server, "Alice", "Bruno", "Salut !\nTu viens jouer ?")
        check(notice(bruno, chat, "text", "Salut ! Tu viens jouer ?"), "a message, on one line")
        server.ask("Diane", "GET", "/api/friends")
        server.ask("Diane", "POST", "/api/friends/add", {"username": "Bruno"})
        check(notice(bruno, "requests", "title", "Diane"), "two at the same time")
        status = server.ask("Alice", "POST", "/api/worlds/invite", {"to": dashed("Bruno"), "version": "1.21.4"})[0]
        world = "world:" + dashed("Alice")
        check(status == 200 and notice(bruno, world, "title", "Alice vous invite dans son monde") and notice(bruno, world, "button-text", "Rejoindre"),
              f"an invitation ({status})")
        post(server, "Alice", "Bruno", "Une très longue phrase qui ne peut pas tenir entière sur une seule ligne de la notification")
        check(notice(bruno, chat, "text", "Une très longue phrase qui ne peut pas tenir entière sur une seule ligne de la notification"), "the next message replaces the first one")
        screen(bruno, name + "three")
        server.ask("Alice", "POST", "/api/worlds/close", {})
        check(notice(bruno, world, "title", ""), "the invitation goes away with the world")
        check(notice(bruno, chat, "title", "", 9) and notice(bruno, "requests", "title", ""), "they close by themselves")
        post(server, "Alice", "Bruno", "Encore moi")
        check(notice(bruno, chat, "text", "Encore moi") and bruno.do("notice-click", f"notice:{chat}/close") == "ok" and notice(bruno, chat, "title", ""), "the cross closes one")
        check(bruno.do("focused") == "no", "without opening the launcher")
        bruno.click("tab:settings")
        bruno.click("section:interface")
        bruno.picture("../notices/" + name + "settings")
        bruno.click("switch:notifications")
        post(server, "Alice", "Bruno", "Et là ?")
        time.sleep(0.7)
        check(notice(bruno, chat, "title", ""), "nothing when the player does not want them")
    return play


if __name__ == "__main__":
    friends.main([one for one in ((story(False), "wayland"), (story(True), "x11")) if len(sys.argv) < 2 or sys.argv[-1] not in ("x11", "wayland") or sys.argv[-1] == one[1]])
