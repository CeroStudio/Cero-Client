"""A keyring in memory (org.freedesktop.secrets) for account.py. What it holds goes to a file.

    python3 keyring.py <file> open|locked|silent <command...>
"""
import json
import subprocess
import sys
import threading

from gi.repository import Gio, GLib

XML = """<node>
<interface name="org.freedesktop.Secret.Service">
  <method name="OpenSession"><arg type="s" direction="in"/><arg type="v" direction="in"/><arg type="v" direction="out"/><arg type="o" direction="out"/></method>
  <method name="SearchItems"><arg type="a{ss}" direction="in"/><arg type="ao" direction="out"/><arg type="ao" direction="out"/></method>
  <method name="Unlock"><arg type="ao" direction="in"/><arg type="ao" direction="out"/><arg type="o" direction="out"/></method>
  <method name="GetSecrets"><arg type="ao" direction="in"/><arg type="o" direction="in"/><arg type="a{o(oayays)}" direction="out"/></method>
  <method name="ReadAlias"><arg type="s" direction="in"/><arg type="o" direction="out"/></method>
  <property name="Collections" type="ao" access="read"/>
</interface>
<interface name="org.freedesktop.Secret.Collection">
  <method name="CreateItem"><arg type="a{sv}" direction="in"/><arg type="(oayays)" direction="in"/><arg type="b" direction="in"/><arg type="o" direction="out"/><arg type="o" direction="out"/></method>
  <property name="Items" type="ao" access="read"/><property name="Label" type="s" access="read"/><property name="Locked" type="b" access="read"/>
  <property name="Created" type="t" access="read"/><property name="Modified" type="t" access="read"/>
</interface>
<interface name="org.freedesktop.Secret.Item">
  <method name="Delete"><arg type="o" direction="out"/></method>
  <property name="Locked" type="b" access="read"/><property name="Attributes" type="a{ss}" access="read"/><property name="Label" type="s" access="read"/>
  <property name="Created" type="t" access="read"/><property name="Modified" type="t" access="read"/>
</interface></node>"""

ROOT, COLLECTION, ITEM = "/org/freedesktop/secrets", "/org/freedesktop/secrets/collection/test", "/org/freedesktop/secrets/collection/test/1"
file, mode, command = sys.argv[1], sys.argv[2], sys.argv[3:]
locked = mode == "locked"
try:
    secret = json.load(open(file))
except FileNotFoundError:
    secret = None


def keep(value):
    global secret
    secret = value
    json.dump(value, open(file, "w"))


def call(bus, sender, path, interface, method, args, answer):
    global locked
    args = args.unpack()
    if mode == "silent":
        return
    if method == "OpenSession":
        if args[0] != "plain":
            answer.return_dbus_error("org.freedesktop.DBus.Error.NotSupported", "plain only")
        else:
            answer.return_value(GLib.Variant("(vo)", (GLib.Variant("s", ""), ROOT + "/session/1")))
    elif method == "SearchItems":
        found = [ITEM] if secret else []
        answer.return_value(GLib.Variant("(aoao)", ([], found) if locked else (found, [])))
    elif method == "Unlock":
        locked = False  # as if the player had written the password
        answer.return_value(GLib.Variant("(aoo)", (args[0], "/")))
    elif method == "GetSecrets":
        answer.return_value(GLib.Variant("(a{o(oayays)})", ({ITEM: (args[1], b"", secret.encode(), "text/plain")},)))
    elif method == "ReadAlias":
        answer.return_value(GLib.Variant("(o)", (COLLECTION,)))
    elif method == "CreateItem":
        keep(bytes(args[1][2]).decode())
        answer.return_value(GLib.Variant("(oo)", (ITEM, "/")))
    elif method == "Delete":
        keep(None)
        answer.return_value(GLib.Variant("(o)", ("/",)))


def get(bus, sender, path, interface, name):
    return {"Collections": GLib.Variant("ao", [COLLECTION]), "Items": GLib.Variant("ao", [ITEM] if secret else []), "Label": GLib.Variant("s", "test"),
            "Locked": GLib.Variant("b", locked), "Attributes": GLib.Variant("a{ss}", {"account": "minecraft"})}.get(name, GLib.Variant("t", 0))


def run():
    loop.code = subprocess.run(command).returncode
    GLib.idle_add(loop.quit)


bus = Gio.bus_get_sync(Gio.BusType.SESSION)
service, collection, item = Gio.DBusNodeInfo.new_for_xml(XML).interfaces
for path, interface in ((ROOT, service), (COLLECTION, collection), (ROOT + "/aliases/default", collection), (ITEM, item)):
    bus.register_object(path, interface, call, get, None)
loop = GLib.MainLoop()
Gio.bus_own_name_on_connection(bus, "org.freedesktop.secrets", Gio.BusNameOwnerFlags.NONE, lambda *_: threading.Thread(target=run).start(), None)
loop.run()
sys.exit(loop.code)
