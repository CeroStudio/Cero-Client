#!/usr/bin/env python3
"""Launches Minecraft with the CeroClient agent and checks the events it sends (Linux only).

    python3 tests/launch/run.py                  every version of the Play menu
    python3 tests/launch/run.py 1.8.9 1.21.11    some versions
    python3 tests/launch/run.py --menu 1.8.9     only reach the title screen
    python3 tests/launch/run.py --modules 1.8.9  only what the modules read from the game, alone
    python3 tests/launch/run.py --quick 1.8.9    only the title screen and the in-game menu, alone
    python3 tests/launch/run.py --world 1.8.9    only the invitation to a world: one game at a time, the script is the other
    python3 tests/launch/run.py --player 1.8.9   the player and its cape

Default scenario: one client creates a world and opens it, a second one joins it, leaves,
joins again and is disconnected when the world closes. The first one also checks the game API (HUD,
keys, chat, player), the modules and the menu, and leaves screenshots in tests/out/versions/logs/<version>*.png.
Two games run at the same time. The pilot versions are then started again to check the kept settings.

Needs a finished build (python3 build.py), kwin_wayland, Xwayland and spectacle. The games run in a virtual
screen with an offline player. Everything stays in tests/out/versions: ~/.ceroclient is not used.
"""
import argparse
import glob
import io
import json
import os
import re
import shlex
import shutil
import signal
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
OUT = os.path.join(ROOT, "tests", "out", "versions")
AGENT = os.path.join(ROOT, "agent", "build", "libs", "CeroClient-MC.jar")
ASSETS = os.path.join(ROOT, "bin", "assets", "assets.dat")
ADDRESS = "127.0.0.1:25599"
LOG_ERRORS = re.compile(r"\[(ERROR|FATAL)\] \[|MixinApplyError|InjectionError|InvalidInjection|"
                        r"Mixin transformation error|Failed to load texture: cero:|World/server events disabled|Game access disabled|threw an exception")
# Logged on every version because CeroMixinService starts in the DEFAULT phase, which all our configs use.
HARMLESS = "Initialising mixin subsystem after game pre-init phase"
PILOTS = ("1.8.9", "1.21.11")
EXPECTED = {
    "menu": ["GameStart"],
    "restart": ["GameStart"],
    "quick": ["GameStart", "WorldJoin"],
    "invite": ["GameStart", "WorldJoin", "WorldLeave"],
    "visit": ["GameStart"],
    "player": ["GameStart", "WorldJoin"],
    "modules": ["GameStart", "WorldJoin"],
    "screens": ["GameStart", "WorldJoin"],
    "host": ["GameStart", "WorldJoin", "WorldLeave"],
    "join": ["GameStart"] + [f"ServerConnect {ADDRESS}", "ServerDisconnect"] * 2,
}


def play_versions():
    with open(os.path.join(ROOT, "src", "ui", "native", "play.cpp"), encoding="utf-8") as f:
        block = re.search(r"kVersions\[\] = \{(.*?)\}", f.read(), re.S)
    return re.findall(r'"([\d.]+)"', block.group(1))[::-1]


def java_home():
    for home in (os.environ.get("CERO_JAVA_HOME"), os.path.expanduser("~/.ceroclient/runtime/java21"),
                 os.environ.get("JAVA_HOME")):
        if home and os.path.exists(os.path.join(home, "bin", "javac")):
            return home
    return None


def build_tools(work):
    """Compiles the probe and a launcher that never reads the real account."""
    home = java_home()
    tool = (lambda n: os.path.join(home, "bin", n)) if home else (lambda n: n)
    subprocess.run([tool("javac"), "-nowarn", "-Xlint:-options", "--release", "8", "-d", work, "-cp", AGENT,
                    os.path.join(HERE, "Probe.java"), os.path.join(HERE, "GameCheck.java"),
                    os.path.join(HERE, "ModuleCheck.java"), os.path.join(HERE, "MenuCheck.java")], check=True)
    manifest = os.path.join(work, "manifest")
    with open(manifest, "w") as f:
        f.write("Premain-Class: Probe\n")
    probe = os.path.join(work, "probe.jar")
    classes = [os.path.basename(c) for c in glob.glob(os.path.join(work, "*.class"))]
    subprocess.run([tool("jar"), "cfm", probe, manifest, *classes], cwd=work, check=True)

    stub = os.path.join(work, "account_stub.o")
    subprocess.run(["cc", "-c", "-I", os.path.join(ROOT, "include"), "-I", os.path.join(ROOT, "src"),
                    os.path.join(HERE, "account_stub.c"), "-o", stub], check=True)
    # Not the objects of sources that no longer exist.
    sources = glob.glob(os.path.join(ROOT, "src", "**", "*.c*"), recursive=True)
    objects = [os.path.join(ROOT, "obj", os.path.splitext(os.path.relpath(s, os.path.join(ROOT, "src")))[0] + ".o")
               for s in sources if not s.endswith(os.path.join("launch", "account.c"))]
    libs = subprocess.check_output(["pkg-config", "--libs", "gio-2.0"], text=True).split()
    launcher = os.path.join(work, "launcher-test")
    subprocess.run(["c++", "-o", launcher, *objects, stub, *libs, "-lcurl", "-lz", "-ldl", "-pthread"], check=True)
    return probe, launcher


def write_options(home, version):
    client = os.path.join(home, ".ceroclient")
    os.makedirs(client, exist_ok=True)
    lang = "en_US" if version in ("1.7.10", "1.8.9") else "en_us"
    with open(os.path.join(client, "options.txt"), "w") as f:
        f.write(f"lang:{lang}\nlastServer:{ADDRESS}\npauseOnLostFocus:false\nonboardAccessibility:false\n"
                "skipMultiplayerWarning:true\njoinedFirstServer:true\ntutorialStep:none\nnarrator:0\n"
                "renderDistance:4\nmaxFps:30\nsoundCategory_master:0.0\n")


def reset_modules(home, role):
    """Starts from the default settings, and forbids the zoom on the test server."""
    config = os.path.join(home, ".ceroclient", "cero", "config")
    shutil.rmtree(config, ignore_errors=True)
    if role == "join":
        os.makedirs(config)
        with open(os.path.join(config, "server-rules.properties"), "w") as f:
            f.write("zoom=" + ADDRESS.split(":")[0] + "\n")


def start_game(version, role, lane, shared, probe, launcher, runtime):
    home = os.path.join(OUT, "home" + lane)
    write_options(home, version)
    if role != "restart":
        reset_modules(home, role)
    # The launcher downloads files next to its own binary: one copy per lane.
    binary = os.path.join(OUT, "bin" + lane, "launcher-test")
    os.makedirs(os.path.dirname(binary), exist_ok=True)
    shutil.copy2(launcher, binary)

    env = {k: v for k, v in os.environ.items()
           if k not in ("DISPLAY", "WAYLAND_DISPLAY", "DBUS_SESSION_BUS_ADDRESS", "XDG_CONFIG_HOME",
                        "XDG_DATA_HOME", "XDG_CACHE_HOME")}
    run_dir = os.path.join(runtime, lane)
    os.makedirs(run_dir, mode=0o700, exist_ok=True)
    env.update(HOME=home, XDG_RUNTIME_DIR=run_dir, ALSOFT_DRIVERS="null",
               KWIN_SCREENSHOT_NO_PERMISSION_CHECKS="1", CERO_TEST_NAME="Cero" + role,
               JAVA_TOOL_OPTIONS=f"-javaagent:{probe}={role},{shared}")

    log = os.path.join(OUT, "logs", f"{version}-{role}.log")
    script = os.path.join(shared, role + ".sh")
    with open(script, "w") as f:
        f.write(f"#!/bin/sh\ncd {shlex.quote(home)}\nexec {shlex.quote(binary)} "
                f"--customAssetsPath={shlex.quote(ASSETS)} --launch={version} > {shlex.quote(log)} 2>&1\n")
    os.chmod(script, 0o755)
    process = subprocess.Popen(
        ["dbus-run-session", "kwin_wayland", "--virtual", "--width", "1280", "--height", "800",
         "--no-lockscreen", "--xwayland", "--socket", "cero-" + lane, "--exit-with-session", script],
        env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
    return process, log


def number(value):
    out = b""
    while True:
        out += bytes([value & 0x7F | (0x80 if value > 0x7F else 0)])
        value >>= 7
        if not value:
            return out


def text(value):
    return number(len(value.encode())) + value.encode()


class Packets:
    """The start of the protocol of Minecraft, before any compression."""

    def __init__(self, link):
        self.link = link
        self.stream = link.makefile("rb")

    def send(self, kind, data=b""):
        self.link.sendall(number(len(number(kind) + data)) + number(kind) + data)

    def number(self):
        value = shift = 0
        while True:
            byte = self.stream.read(1)
            if not byte:
                raise EOFError("connection closed")
            value |= (byte[0] & 0x7F) << shift
            shift += 7
            if byte[0] < 0x80:
                return value

    def receive(self):
        """Kind, then the text it starts with."""
        length = self.number()
        kind = self.number()  # always on one byte here
        content = Packets.of(self.stream.read(length - 1))
        return kind, content.stream.read(content.number()).decode(errors="replace")

    @classmethod
    def of(cls, data):
        packets = cls.__new__(cls)
        packets.stream = io.BytesIO(data)
        return packets


def visit_world(shared, problems):
    """Comes in the world of the game like a guest, until the server asks to prove the account."""
    path = os.path.join(shared, "port")
    while not os.path.exists(path):
        time.sleep(0.2)
    try:
        with open(path) as f:
            port = int(f.read())
        listening = subprocess.run(["ss", "-Hltn", f"sport = :{port}"], capture_output=True, text=True).stdout
        if "127.0.0.1" not in listening or "*:" + str(port) in listening or "0.0.0.0:" + str(port) in listening:
            problems.append("invite : the port is not only for this computer: " + listening)
        hello = text("127.0.0.1") + struct.pack(">H", port)
        with socket.create_connection(("127.0.0.1", port), 10) as link:
            packets = Packets(link)
            packets.send(0, number(0) + hello + number(1))
            packets.send(0)
            protocol = json.loads(packets.receive()[1])["version"]["protocol"]
        with socket.create_connection(("127.0.0.1", port), 10) as link:
            packets = Packets(link)
            packets.send(0, number(protocol) + hello + number(2))
            packets.send(0, text("Bruno") + (bytes(16) if protocol > 763 else b""))
            kind, content = packets.receive()
            if kind != 1:
                problems.append(f"invite : the guest is refused: {content}")
    except (OSError, EOFError, ValueError, KeyError) as error:
        problems.append(f"invite : the guest cannot come: {error!r}")
    open(os.path.join(shared, "visited"), "w").close()


def receive_guest(shared, problems):
    """The world of the friend: waits for the game."""
    listener = socket.create_server(("127.0.0.1", 0))
    address = "127.0.0.1:%d" % listener.getsockname()[1]
    with open(os.path.join(shared, "address"), "w") as f:
        f.write(address)
    link, _ = listener.accept()
    with link:
        link.settimeout(20)
        try:
            packets = Packets(link)
            packets.number()
            packets.number()
            packets.number()  # protocol
            packets.stream.read(packets.number() + 2)
            if packets.number() != 2:
                problems.append("visit : the game does not ask to play")
            _, name = packets.receive()
            if name != "Cerovisit":
                problems.append("visit : arrives as " + name)
        except (OSError, EOFError) as error:
            problems.append(f"visit : {error!r}")
        open(os.path.join(shared, "arrived"), "w").close()
        time.sleep(1)


def check(role, shared, log):
    """Returns the list of problems found for one game."""
    try:
        with open(os.path.join(shared, role + ".txt"), encoding="utf-8") as f:
            lines = f.read().splitlines()
    except OSError:
        lines = []
    problems = []
    if not any(line.startswith("RESULT OK") for line in lines):
        problems.append("stopped after: " + (lines[-1] if lines else "no sign of the game"))
    problems += [line[8:] for line in lines if line.startswith("PROBLEM ")]
    events = [line[6:] for line in lines if line.startswith("EVENT ")]
    if events != EXPECTED[role]:
        problems.append(f"events received: {events}")
    if os.path.exists(log):
        with open(log, encoding="utf-8", errors="replace") as f:
            errors = [line.strip()[:200] for line in f
                      if LOG_ERRORS.search(line) and HARMLESS not in line]
        if errors:
            problems.append(f"{len(errors)} error(s) in the log: {errors[0]}")
    return problems


def copy_skins(shared):
    """Skins of Mojang with every layer, from the newest installed version."""
    jar = sorted(glob.glob(os.path.join(OUT, "homeA", ".ceroclient", "versions", "26.*", "26.*[0-9].jar")))[-1]
    with zipfile.ZipFile(jar) as z:
        for shape, name in (("wide", "kai"), ("slim", "makena")):
            with open(os.path.join(shared, shape + ".png"), "wb") as f:
                f.write(z.read(f"assets/minecraft/textures/entity/player/{shape}/{name}.png"))


def run_version(version, roles, tools, timeout):
    started = time.time()
    with tempfile.TemporaryDirectory(prefix="cero-") as runtime:
        shared = os.path.join(runtime, "shared")
        os.mkdir(shared)
        if roles == ["player"] and version == "1.7.10":
            copy_skins(shared)
        games = {role: start_game(version, role, lane, shared, *tools, runtime)
                 for role, lane in zip(roles, "AB")}
        others = []
        other = {"invite": visit_world, "visit": receive_guest}.get(roles[0])
        if other:
            threading.Thread(target=other, args=(shared, others), daemon=True).start()
        try:
            while time.time() - started < timeout and any(p.poll() is None for p, _ in games.values()):
                time.sleep(0.5)
        finally:
            for process, _ in games.values():
                for sig in (signal.SIGTERM, signal.SIGKILL):
                    try:
                        os.killpg(process.pid, sig)
                    except ProcessLookupError:
                        break
                    time.sleep(1)
                process.wait()
        problems = others
        for role, (_, log) in games.items():
            report = os.path.join(shared, role + ".txt")
            if os.path.exists(report):
                shutil.copy(report, os.path.join(OUT, "logs", f"{version}-{role}.probe.txt"))
            for name, suffix in (("screen", ""), ("modules", "-modules"), ("zoom", "-zoom"),
                                 ("title", "-title"), ("title-menu", "-title-menu"), ("options", "-options"), ("language", "-language"), ("create", "-create"), ("menu", "-menu"), ("editor", "-editor"), ("move", "-move"), ("themes", "-themes"), ("black", "-black"),
                                 ("color", "-color"), ("friends", "-friends"), ("skins", "-skins"), ("capes", "-capes"), ("notice", "-notice"), ("logo", "-logo"),
                                 ("world-invite", "-world-invite"), ("world-join", "-world-join"), ("world-notice", "-world-notice")):
                screen = os.path.join(shared, name + ".png")
                if role in ("host", "quick", "invite", "visit") and os.path.exists(screen):
                    shutil.copy(screen, os.path.join(OUT, "logs", f"{version}{suffix}.png"))
            for screen in glob.glob(os.path.join(shared, "player-*.png")) + glob.glob(os.path.join(shared, "all-*.png")):
                shutil.copy(screen, os.path.join(OUT, "logs", f"{version}-{os.path.basename(screen)}"))
            problems += [f"{role} : {p}" for p in check(role, shared, log)]
    label = version + (" (restarted)" if roles == ["restart"] else f" ({roles[0]})" if roles[0] in ("invite", "visit") else "")
    print(f"{'✗' if problems else '✓'} {label:8} {time.time() - started:4.0f} s", flush=True)
    for problem in problems:
        print("    " + problem, flush=True)
    return not problems


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("versions", nargs="*", help="by default: all those of the Play menu")
    parser.add_argument("--menu", action="store_true", help="stop at the title screen")
    parser.add_argument("--quick", action="store_true", help="only the screens of CeroClient")
    parser.add_argument("--world", action="store_true", help="only the invitation to a world")
    parser.add_argument("--player", action="store_true", help="only the shape of the player")
    parser.add_argument("--modules", action="store_true", help="only the modules, on a block, items and a pig")
    parser.add_argument("--screens", action="store_true", help="only the screens of the game and its hotbar")
    parser.add_argument("--timeout", type=int, default=300, help="secondes par version")
    args = parser.parse_args()

    if not sys.platform.startswith("linux") or not shutil.which("kwin_wayland"):
        sys.exit("This test needs Linux and kwin_wayland.")
    if not os.path.exists(ASSETS):
        sys.exit("Lance d'abord python3 build.py.")
    os.makedirs(os.path.join(OUT, "logs"), exist_ok=True)

    roles = ["menu"] if args.menu else ["quick"] if args.quick else ["invite"] if args.world else ["player"] if args.player else ["modules"] if args.modules else ["screens"] if args.screens else ["host", "join"]
    with tempfile.TemporaryDirectory(prefix="cero-tools-") as work:
        tools = build_tools(work)
        failed = []
        for version in args.versions or (["1.7.10", *PILOTS] if args.player else None) or play_versions():
            ok = run_version(version, roles, tools, args.timeout)
            if ok and args.world:
                ok = run_version(version, ["visit"], tools, args.timeout)
            elif ok and not args.menu and not args.quick and not args.player and not args.modules and not args.screens and version in PILOTS:
                ok = run_version(version, ["restart"], tools, args.timeout)
            if not ok:
                failed.append(version)
    if failed:
        sys.exit("Failed: " + ", ".join(failed))
    print("All the tested versions are good.")


if __name__ == "__main__":
    main()
