#!/usr/bin/env python3
"""Tests the icon near the clock and the file picker on Linux: python3 tests/native/desktop.py

After build.py. The desktop is replaced by this script, on a D-Bus of its own: nothing appears on the screen. The menu
is read by libdbusmenu, like in the desktops. Needs the gi module of Python and libdbusmenu.
"""
import os
import subprocess
import sys
import tempfile
import threading
import time

import gi
gi.require_version("Dbusmenu", "0.4")
from gi.repository import Dbusmenu, Gio, GLib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import run

WATCHER = "org.kde.StatusNotifierWatcher"
PORTAL = "org.freedesktop.portal.Desktop"
XML = """<node>
<interface name="org.kde.StatusNotifierWatcher"><method name="RegisterStatusNotifierItem"><arg type="s" direction="in"/></method></interface>
<interface name="org.freedesktop.portal.FileChooser"><method name="OpenFile"><arg type="s" direction="in"/><arg type="s" direction="in"/>
<arg type="a{sv}" direction="in"/><arg type="o" direction="out"/></method></interface>
<interface name="org.freedesktop.Notifications"><method name="Notify"><arg type="s" direction="in"/><arg type="u" direction="in"/>
<arg type="s" direction="in"/><arg type="s" direction="in"/><arg type="s" direction="in"/><arg type="as" direction="in"/>
<arg type="a{sv}" direction="in"/><arg type="i" direction="in"/><arg type="u" direction="out"/></method></interface>
</node>"""
failures = 0


def check(ok, name):
    global failures
    failures += not ok
    print("ok    " if ok else "FAILED", name, flush=True)


def wait(condition, seconds=5):
    context, end = GLib.MainContext.default(), time.time() + seconds
    while not condition():
        if time.time() > end:
            return False
        context.iteration(False)
        time.sleep(0.005)
    return True


class Desktop:
    def __init__(self, bus):
        self.bus, self.items, self.asked, self.notices, self.answer, self.late = bus, [], [], [], None, False
        for interface, path in zip(Gio.DBusNodeInfo.new_for_xml(XML).interfaces,
                                   ("/StatusNotifierWatcher", "/org/freedesktop/portal/desktop", "/org/freedesktop/Notifications")):
            bus.register_object(path, interface, self.call, None, None)

    def call(self, bus, sender, path, interface, method, arguments, answer):
        values = arguments.unpack()
        if method == "RegisterStatusNotifierItem":
            self.items.append(values[0])
            answer.return_value(None)
        elif method == "Notify":
            self.notices.append(values)
            answer.return_value(GLib.Variant("(u)", (1,)))
        else:
            self.asked.append(values)
            request = f"/org/freedesktop/portal/desktop/request/{sender[1:].replace('.', '_')}/{values[2]['handle_token']}"
            if self.late: # like the portals that wait for the player: the answer, then the end of the call
                GLib.timeout_add(27000, lambda: answer.return_value(GLib.Variant("(o)", (request,))))
            else:
                answer.return_value(GLib.Variant("(o)", (request,)))
            if self.answer:
                code, uris = self.answer
                details = {"uris": GLib.Variant("as", uris)} if uris else {}
                bus.emit_signal(sender, request, "org.freedesktop.portal.Request", "Response", GLib.Variant("(ua{sv})", (code, details)))

    def own(self, name):
        self.bus.call_sync("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "RequestName",
                           GLib.Variant("(su)", (name, 4)), None, 0, -1, None)

    def leave(self, name):
        self.bus.call_sync("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "ReleaseName",
                           GLib.Variant("(s)", (name,)), None, 0, -1, None)


class Program:
    def __init__(self, exe, **env):
        self.process = subprocess.Popen([exe], env={**os.environ, **env}, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                        stderr=subprocess.DEVNULL, text=True)
        self.lines = []
        threading.Thread(target=lambda: self.lines.extend(iter(lambda: self.process.stdout.readline().strip(), "")), daemon=True).start()

    def say(self, text):
        self.process.stdin.write(text + "\n")
        self.process.stdin.flush()

    def get(self, start, seconds=5):
        """The next line that starts with this."""
        found = []

        def look():
            for i, line in enumerate(self.lines):
                if line.startswith(start):
                    found.append(self.lines.pop(i))
                    return True
            return False
        wait(look, seconds)
        return found[0] if found else ""

    def shown(self):
        self.say("shown")
        return self.get("shown") == "shown 1"


def tree(item):
    return [(child.property_get("label") or child.property_get("type"), tree(child)) for child in item.get_children()]


def find(item, label):
    for child in item.get_children():
        found = child if child.property_get("label") == label else find(child, label)
        if found:
            return found
    return None


def click(item):
    item.handle_event("clicked", GLib.Variant("i", 0), 0)


def inside(folder):
    exe = os.path.join(folder, "desktop")
    bus = Gio.bus_get_sync(Gio.BusType.SESSION)
    desktop = Desktop(bus)
    program = Program(exe, PATH=folder)
    time.sleep(0.3)
    check(not program.shown(), "no place for the icon: the launcher knows it")
    program.say("menu")
    desktop.own(WATCHER)
    check(wait(lambda: desktop.items) and wait(program.shown), "the desktop comes later: the icon appears")
    name = desktop.items[0]
    everything = bus.call_sync(name, "/StatusNotifierItem", "org.freedesktop.DBus.Properties", "GetAll",
                               GLib.Variant("(s)", ("org.kde.StatusNotifierItem",)), None, 0, -1, None).unpack()[0]
    check(everything["Title"] == "CeroClient" and everything["Status"] == "Active" and everything["IconName"], f"icon: {everything['IconName']}")

    client = Dbusmenu.Client.new(name, everything["Menu"])
    wanted = [("Play", []), ("separator", []), ("Folders", [("My__game é", []), ("More", [("Deep", [])])]), ("Quit", [])]
    check(wait(lambda: client.get_root() and tree(client.get_root()) == wanted), "the menu, with its submenus")
    click(find(client.get_root(), "My__game é"))
    check(program.get("action") == "action folder:a_b", "click in a submenu")
    old = find(client.get_root(), "Play")
    number = old.get_id()
    program.say("menu2")
    check(wait(lambda: tree(client.get_root()) == [("New", []), ("Play", []), ("Quit", [])]), "the menu changes")
    check(find(client.get_root(), "Play").get_id() == number, "a line keeps its number")
    click(find(client.get_root(), "Quit"))
    check(program.get("action") == "action quit", "click in the new menu")
    bus.call_sync(name, "/StatusNotifierItem", "org.kde.StatusNotifierItem", "Activate", GLib.Variant("(ii)", (0, 0)), None, 0, -1, None)
    check(program.get("show") == "show", "the icon opens the launcher")

    desktop.leave(WATCHER)
    check(wait(lambda: not program.shown()), "the desktop stops")
    desktop.own(WATCHER)
    check(wait(lambda: len(desktop.items) == 2) and wait(program.shown), "and starts again: the icon comes back")

    # Files.
    file = os.path.join(folder, "Été 1.png")
    open(file, "w").write("0123456789")
    uri = GLib.filename_to_uri(file)
    desktop.own(PORTAL)
    desktop.answer = (0, [uri])
    program.say("pick")
    check(program.get("picked") == "picked name=Été 1.png content=0123456789 big=0 none=0", "a file from the portal")
    options = desktop.asked[0][2]
    check(desktop.asked[0][1] == "Choose" and options["filters"] == [("*.png, *.mp3", [(0, "*.[pP][nN][gG]"), (0, "*.[mM][pP]3")])], "with its title and its kinds")
    open(file, "w").write("0123456789+")
    program.say("pick")
    check("big=1" in program.get("picked"), "a file too big")
    desktop.late = True
    program.say("pick")
    check("big=1" in program.get("picked", 30), "a portal that keeps the call open for longer than 25 s")
    desktop.late = False
    desktop.answer = (1, [])
    program.say("pick")
    check(not program.get("picked", 1), "the player cancels")
    desktop.answer = None
    program.say("pick")
    wait(lambda: len(desktop.asked) == 5)
    desktop.leave(PORTAL)
    check(not program.get("picked", 1), "the portal stops: like cancelled")
    program.say("pick")
    check(program.get("picked") == "picked name= content= big=0 none=1", "nothing to choose a file: the launcher can say it")
    zenity = os.path.join(folder, "zenity")
    open(zenity, "w").write(f'#!/bin/sh\nprintf "%s\\n" "$@" > "{folder}/asked"\necho "{file}"\n')
    os.chmod(zenity, 0o755)
    program.say("pick")
    check("name=Été 1.png" in program.get("picked") and "--file-filter=*.png *.mp3" in open(os.path.join(folder, "asked")).read(), "without portal: zenity")
    os.remove(zenity)

    desktop.own("org.freedesktop.Notifications")
    program.say("error")
    check(program.get("error done") != "" and desktop.notices[0][3:5] == ("CeroClient", "It &lt;failed&gt;"), "error of the start: a notification")

    program.say("stop")
    check(program.get("stopped") == "stopped", "the icon stops")
    owned = bus.call_sync("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "NameHasOwner", GLib.Variant("(s)", (name,)), None, 0, -1, None)
    check(not owned.unpack()[0], "and leaves the desktop")
    program.process.stdin.close()
    check(program.process.wait(5) == 0, "the program ends")

    alone = Program(exe, PATH=folder, DBUS_SESSION_BUS_ADDRESS="unix:path=/nowhere")
    alone.say("menu")
    alone.say("pick")
    check("none=1" in alone.get("picked") and not alone.shown(), "without D-Bus")
    alone.process.stdin.close()
    check(alone.process.wait(5) == 0, "nothing breaks")


def main():
    if len(sys.argv) > 1:
        inside(sys.argv[1])
        sys.exit(1 if failures else 0)
    with tempfile.TemporaryDirectory(prefix="cero-desktop-") as folder:
        run.build(os.path.join(run.ROOT, "bin", "linux", "client", "libhusk.so"), os.path.join(folder, "desktop"), "desktop.cpp")
        config = os.path.join(folder, "bus.conf")
        with open(config, "w") as f:
            f.write(f'<busconfig><type>session</type><listen>unix:dir={folder}</listen><policy context="default"><allow send_destination="*"/>'
                    '<allow eavesdrop="true"/><allow own="*"/></policy></busconfig>')
        done = subprocess.run(["dbus-run-session", "--config-file", config, "--", sys.executable, "-B", os.path.abspath(__file__), folder], timeout=90)
    print("0 failure(s)" if done.returncode == 0 else "failure(s)")
    sys.exit(done.returncode)


if __name__ == "__main__":
    main()
