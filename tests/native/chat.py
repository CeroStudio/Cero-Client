#!/usr/bin/env python3
"""Tests the chat from end to end, like friends.py: the real server, and the real launcher of the players.

    python3 tests/native/chat.py [--image NAME]

After build.py, with ImageMagick and ffmpeg for the files that are sent. The pictures go to tests/out/chat.
"""
import os
import subprocess
import time
import urllib.request

import friends
from friends import check, dashed, wait

friends.OUT = os.path.join(friends.run.ROOT, "tests", "out", "chat")


def become_friends(server, one, other):
    server.ask(one, "GET", "/api/friends")
    server.ask(other, "GET", "/api/friends")
    server.ask(one, "POST", "/api/friends/add", {"username": other})
    server.ask(other, "POST", "/api/friends/add", {"username": one})


def post(server, sender, to, content, files=()):
    status, reply = server.ask(sender, "POST", "/api/messages", {"to": dashed(to), "content": content, "attachment_ids": list(files)})
    return reply["message"]["id"] if status == 200 else reply


def upload(server, name, file, mime, content):
    """A file with any name and any type, like a player who would not use the launcher."""
    body = (f'--x\r\nContent-Disposition: form-data; name="file"; filename="{file}"\r\nContent-Type: {mime}\r\n\r\n').encode() + content + b"\r\n--x--\r\n"
    request = urllib.request.Request(server.url + "/api/uploads", data=body, headers={
        "Authorization": "Bearer " + friends.token(name), "Content-Type": "multipart/form-data; boundary=x"})
    with urllib.request.urlopen(request, timeout=5) as reply:
        return friends.json.load(reply)["attachment"]


def unread(server, name):
    return {row["from_uuid"]: row["count"] for row in server.ask(name, "GET", "/api/messages/unread/count")[1]["unread"]}


def files_of(server, viewer, other):
    messages = server.ask(viewer, "GET", f"/api/messages/{dashed(other)}")[1]["messages"]
    return {file["name"]: file["url"].rsplit("/", 1)[1] for message in messages for file in message.get("attachments", [])}


def write(player, text):
    player.do("type", "chat-input", text)
    return player.click("chat-send")


def text(player, id, wanted, seconds=5):
    return player.shows(f"message:{id}/text", wanted, seconds)


def chat_with(player, name):
    return player.click("tab:message") and player.click(f"chat-with:{dashed(name)}")


def conversation(server, start):
    become_friends(server, "Alice", "Bruno")
    become_friends(server, "Chloe", "Bruno")
    alice, bruno = start("Alice"), start("Bruno")
    check(alice.friend("Bruno") and bruno.friend("Alice"), "Alice and Bruno are friends")
    alice.click("tab:message")
    alice.picture("choose")
    check(chat_with(alice, "Bruno") and alice.shows("chat-name", "Bruno"), "Alice opens the conversation")
    time.sleep(0.3)
    alice.picture("nothing")

    # Two ways.
    check(write(alice, "  Salut, tu joues ce soir ?  ") and text(alice, 1, "Salut, tu joues ce soir ?"), "she writes")
    check(alice.do("value", "chat-input") == "", "the field is empty again")
    check(bruno.shows("unread-count", "1") and unread(server, "Bruno") == {dashed("Alice"): 1}, "Bruno is told, on another page")
    bruno.picture("unread")
    bruno.click("tab:message")
    check(bruno.shows(f"chat-with:{dashed('Alice')}/count", "1"), "in the list too")
    check(chat_with(bruno, "Alice") and text(bruno, 1, "Salut, tu joues ce soir ?"), "he reads it")
    check(wait(lambda: not unread(server, "Bruno")), "the server knows it")
    check(write(bruno, "Oui, vers 21 h 🎮") and text(alice, 2, "Oui, vers 21 h 🎮"), "he answers")
    check(wait(lambda: not unread(server, "Alice")), "read at once: the conversation is open")
    long = "é" * 1000
    check(write(alice, long) and text(bruno, 3, long), "1000 letters with an accent")
    alice.do("type", "chat-input", "   ")
    alice.click("chat-send")
    check(len(server.ask("Alice", "GET", f"/api/messages/{dashed('Bruno')}")[1]["messages"]) == 3, "an empty message is not sent")

    # Changes.
    check(write(alice, "On se retrouve sur le serveur habituel") and text(bruno, 4, "On se retrouve sur le serveur habituel"), "one more")
    check(alice.click("message:4/edit") and alice.do("value", "message:4/field") == "On se retrouve sur le serveur habituel", "Alice changes it")
    alice.do("type", "message:4/field", "On se retrouve sur le nouveau serveur")
    alice.picture("edit")
    alice.do("submit", "message:4/field")
    check(text(alice, 4, "On se retrouve sur le nouveau serveur") and text(bruno, 4, "On se retrouve sur le nouveau serveur"), "both see the change")
    check(bruno.do("value", "message:4/time").endswith("modifié"), "it is written")
    check(not bruno.click("message:4/edit"), "Bruno cannot change it")
    check(bruno.click("message:4/copy") and text(bruno, 4, "On se retrouve sur le nouveau serveur"), "but can copy it")
    check(write(alice, "Oups") and text(bruno, 5, "Oups") and alice.click("message:5/remove"), "Alice deletes a message")
    alice.picture("delete")
    check(alice.click("dialog-confirm") and text(alice, 5, "") and text(bruno, 5, ""), "gone on both sides")

    # Drafts and other conversations.
    bruno.do("type", "chat-input", "pas fini")
    chat_with(bruno, "Chloe")
    check(bruno.do("value", "chat-input") == "", "nothing is written for Chloe")
    chloe = post(server, "Chloe", "Bruno", "Coucou")
    check(text(bruno, chloe, "Coucou"), "Chloe writes")
    chat_with(bruno, "Alice")
    check(bruno.do("value", "chat-input") == "pas fini" and text(bruno, 4, "On se retrouve sur le nouveau serveur"), "the draft for Alice is still there")
    bruno.do("type", "chat-input", "")

    # Without the server.
    server.docker("stop", "--time", "3")
    check(alice.shows("chat-hint", "Serveur indisponible, nouvelle tentative automatique...", 15), "server stopped")
    alice.do("type", "chat-input", "encore là ?")
    check(not alice.click("chat-send") and alice.do("value", "chat-input") == "encore là ?", "nothing is sent or lost")
    alice.picture("stopped")
    server.docker("start")
    check(alice.shows("chat-status", "En ligne", 40), "server back")
    check(wait(lambda: alice.click("chat-send")) and text(bruno, 7, "encore là ?", 40), "the message leaves")

    # Away, then back.
    bruno.quit()
    write(alice, "Tu es parti ?")
    check(wait(lambda: unread(server, "Bruno") == {dashed("Alice"): 1}), "a message for someone who is away")
    friends.shutil.rmtree(os.path.join(friends.OUT, "Bruno"))
    bruno = start("Bruno")
    check(bruno.shows("unread-count", "1", 10), "he sees it when he comes back")
    chat_with(bruno, "Alice")
    check(text(bruno, 8, "Tu es parti ?"), "and reads it")
    check(alice.shows("chat-status", "En ligne"), "status in the conversation")
    alice.do("playing", "yes")
    check(bruno.shows("chat-status", "En jeu"), "in game")
    time.sleep(0.3)
    bruno.picture("conversation")

    # The end.
    server.ask("Alice", "DELETE", f"/api/friends/{dashed('Bruno')}")
    check(bruno.shows(f"chat-with:{dashed('Alice')}/name", "") and not bruno.click("chat-send"), "not friends anymore: the conversation is closed")
    bruno.click("tab:settings")
    bruno.click("section:account")
    bruno.click("logout")
    bruno.click("dialog-confirm")
    check(bruno.shows(f"chat-with:{dashed('Chloe')}/name", "") and bruno.do("value", "message:1/text") == "", "nothing is left after signing out")


def files(server, start):
    folder = os.path.join(friends.OUT, "files")
    os.makedirs(folder)
    photo, square, sound = (os.path.join(folder, name) for name in ("photo.jpg", "carré.webp", "son.mp3"))
    subprocess.run(["magick", "-size", "3000x2000", "plasma:steelblue-orange", photo], check=True)
    subprocess.run(["magick", "-size", "300x300", "radial-gradient:gold-purple", square], check=True)
    subprocess.run(["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", "sine=duration=2", sound], check=True)
    program, big = os.path.join(folder, "program.exe"), os.path.join(folder, "film.mp4")
    with open(program, "wb") as f:
        f.write(b"MZ")
    with open(big, "wb") as f:
        f.write(b"\0" * 24 * 1024 * 1024)

    become_friends(server, "Chloe", "Diane")
    chloe, diane = start("Chloe"), start("Diane")
    check(chloe.friend("Diane") and diane.friend("Chloe"), "Chloe and Diane are friends")
    chat_with(chloe, "Diane")
    chat_with(diane, "Chloe")
    chloe.do("attach", program)
    check(chloe.shows("chat-error", "Seules les images, les sons et les vidéos sont acceptés."), "a program is refused")
    for file in (photo, square, sound):
        chloe.do("attach", file)
    check(chloe.shows("upload:3/name", "son.mp3"), "three files")
    check(wait(lambda: server.ask("Chloe", "GET", "/api/uploads/quota")[1]["used"] == sum(map(os.path.getsize, (photo, square, sound)))), "they arrive on the server")
    time.sleep(0.4)
    chloe.picture("attach")
    check(write(chloe, "Regarde ça"), "sent with a text")
    check(text(diane, 1, "Regarde ça"), "Diane receives it")
    names = files_of(server, "Diane", "Chloe")
    check(set(names) == {"photo.jpg", "carré.webp", "son.mp3"}, "with the three files")
    check(server.ready() and server.ask("Diane", "GET", "/api/friends")[0] == 200, "the server still answers")
    time.sleep(1.5)
    diane.picture("files")
    chloe.picture("files-sent")
    check(diane.click("attachment:" + names["photo.jpg"]), "she opens the photo")
    time.sleep(1.2)
    diane.picture("photo")
    check(not diane.click("chat-send") and diane.click("chat-view-close"), "then closes it")
    opened = os.path.join(friends.OUT, "Diane", "opened.txt")

    def last_opened():
        return open(opened).read().split("\n")[-2] if os.path.exists(opened) else ""

    check(write(diane, "Jolie") and text(chloe, 2, "Jolie"), "she answers")
    second = upload(server, "Chloe", "son.mp3", "audio/mpeg", open(sound, "rb").read())
    post(server, "Chloe", "Diane", "Et ça", [second["id"]])
    name = second["url"].rsplit("/", 1)[1]
    check(diane.shows(f"attachment:{name}/name", "son.mp3"), "a sound alone")
    check(diane.click("attachment:" + name) and wait(lambda: last_opened().endswith(".mp3")), "she listens to the sound")
    with open(sound, "rb") as sent, open(last_opened(), "rb") as received:
        check(sent.read() == received.read(), "the same file")

    # Someone who does not use the launcher.
    trap = upload(server, "Chloe", "film.mp4.exe", "video/mp4", b"MZ")
    post(server, "Chloe", "Diane", "", [trap["id"]])
    name = trap["url"].rsplit("/", 1)[1]
    check(diane.shows(f"attachment:{name}/name", "film.mp4.exe"), "a program that says it is a video")
    check(diane.click("attachment:" + name) and wait(lambda: last_opened().endswith(name.split(".")[0] + ".mp4")), "is not opened as a program")
    fake = upload(server, "Chloe", "image.png", "image/png", b"not a picture")
    post(server, "Chloe", "Diane", "", [fake["id"]])
    name = fake["url"].rsplit("/", 1)[1]
    check(diane.shows(f"attachment:{name}/name", "image.png"), "a picture that is not one stays a file")

    # Limits.
    chloe.do("attach", big)
    check(chloe.click("upload:4/cancel") and chloe.do("value", "upload:4/name") == "", "a file can be removed")
    time.sleep(1)
    chloe.do("attach", big)
    chloe.do("attach", big)
    chloe.do("attach", big)
    check(chloe.shows("chat-error", "Limite d'envoi de fichiers atteinte pour aujourd'hui.", 10), "limit of the day")
    chloe.picture("limit")


def history(server, start):
    become_friends(server, "Elise", "Farid")
    for i in range(130):
        post(server, "Elise" if i % 3 else "Farid", "Farid" if i % 3 else "Elise", f"Message numéro {i + 1}" + ", un peu plus long que les autres" * (i % 5))
    elise = start("Elise")
    elise.friend("Farid")
    chat_with(elise, "Farid")
    check(text(elise, 130, "Message numéro 130" + ", un peu plus long que les autres" * 4) and elise.do("value", "message:80/text") == "", "the last messages of an old conversation")
    elise.picture("end")
    elise.do("top", "chat-messages")
    check(elise.shows("message:31/text", "Message numéro 31"), "the older ones when she goes up")
    elise.picture("older")
    elise.do("top", "chat-messages")
    check(elise.shows("message:1/text", "Message numéro 1"), "up to the first one")
    post(server, "Farid", "Elise", "En bas")
    check(text(elise, 131, "En bas"), "a new one arrives")
    elise.picture("still-up")
    elise.do("top", "chat-messages")
    time.sleep(0.2)
    elise.picture("start")


if __name__ == "__main__":
    friends.main([(conversation, "conversation"), (files, "files"), (history, "history")])
