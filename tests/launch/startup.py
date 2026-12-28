#!/usr/bin/env python3
"""Measures how long Minecraft takes to start, with CeroClient and without it (Linux only).

    python3 tests/launch/startup.py 1.8.9 1.21.11             the versions, three times each
    python3 tests/launch/startup.py 1.21.11 --runs 5 --only cero
    python3 tests/launch/startup.py 1.21.11 --only cero --less=-XX:+AlwaysPreTouch --more=-Xshare:off

The command of the launcher is caught once, then started again alone. Times are in seconds since Java started:
"code" when the game has its classes ("Setting user"), "window" when it starts to load its assets, and
"ready" when the sounds and the textures are there. Close the other programs before.

Needs what tests/launch/run.py needs, and a version it already installed.
"""
import argparse
import os
import re
import signal
import statistics
import subprocess
import sys
import tempfile
import time

import run

STEPS = (("code", re.compile(r"Setting user")), ("window", re.compile(r"Reloading ResourceManager")),
         ("ready", re.compile(r"Created: .*(textures/atlas/blocks|textures-atlas|textures/atlas/items)")))
QUIET = 1.5  # the last texture is followed by this much silence


def stop(process):
    for sig in (signal.SIGTERM, signal.SIGKILL):
        try:
            os.killpg(process.pid, sig)
        except ProcessLookupError:
            break
        time.sleep(1)
    process.wait()


def catch(version, tools, runtime):
    """The Java command of the launcher, and its folder."""
    process, _ = run.start_game(version, "menu", "A", runtime, *tools, runtime)
    try:
        limit = time.time() + 60
        while time.time() < limit:
            for pid in filter(str.isdigit, os.listdir("/proc")):
                try:
                    with open(f"/proc/{pid}/cmdline", "rb") as f:
                        command = f.read().decode().split("\0")[:-1]
                    if "--realMainClass" in command and os.path.join(run.OUT, "homeA") in " ".join(command):
                        return command, os.readlink(f"/proc/{pid}/cwd")
                except OSError:
                    pass
            time.sleep(0.05)
    finally:
        stop(process)
    sys.exit(version + ": the game did not start")


def original(command):
    """The same command for the game alone."""
    command = list(command)
    at = command.index("--realMainClass")
    command[command.index("fr.cerostudio.Main")] = command[at + 1]
    for name in ("--realMainClass", "--ceroMcVersion"):
        at = command.index(name)
        del command[at:at + 2]
    paths = command.index("-cp") + 1
    command[paths] = ":".join(p.replace(".mapped.jar", ".jar") for p in command[paths].split(":") if "CeroClient-MC" not in p)
    return command


def measure(command, folder, runtime, quiet=QUIET):
    home = os.path.join(run.OUT, "homeA")
    os.makedirs(os.path.join(runtime, "A"), mode=0o700, exist_ok=True)
    env = {k: v for k, v in os.environ.items() if k not in ("DISPLAY", "WAYLAND_DISPLAY", "DBUS_SESSION_BUS_ADDRESS")}
    env.update(HOME=home, XDG_RUNTIME_DIR=os.path.join(runtime, "A"), ALSOFT_DRIVERS="null")
    env.pop("JAVA_TOOL_OPTIONS", None)
    log = os.path.join(runtime, "game.log")
    script = os.path.join(runtime, "game.sh")
    with open(script, "w") as f:
        f.write(f"#!/bin/sh\ncd {run.shlex.quote(folder)}\ndate +%s.%N > {runtime}/start\n"
                f"exec {' '.join(map(run.shlex.quote, command))} > {log} 2>&1\n")
    os.chmod(script, 0o755)
    open(log, "w").close()
    process = subprocess.Popen(["dbus-run-session", "kwin_wayland", "--virtual", "--width", "1280", "--height", "800",
                                "--no-lockscreen", "--xwayland", "--socket", "cero-A", "--exit-with-session", script],
                               env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
    seen = {}
    try:
        limit = time.time() + 60
        with open(log, encoding="utf-8", errors="replace") as f:
            while time.time() < limit and process.poll() is None:
                line = f.readline()
                now = time.time()
                if not line:
                    if "ready" in seen and now - seen["ready"] > quiet:
                        break
                    time.sleep(0.01)
                    continue
                for name, pattern in STEPS:
                    if pattern.search(line) and (name == "ready" or name not in seen):
                        seen[name] = now
    finally:
        stop(process)
    if len(seen) != len(STEPS):
        with open(log, encoding="utf-8", errors="replace") as f:
            sys.exit("The game did not start:\n" + f.read()[-3000:])
    with open(os.path.join(runtime, "start")) as f:
        started = float(f.read())
    return [seen[name] - started for name, _ in STEPS]


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("versions", nargs="+")
    parser.add_argument("--runs", type=int, default=3)
    parser.add_argument("--only", choices=("cero", "original"))
    parser.add_argument("--less", action="append", default=[], help="Java option to remove")
    parser.add_argument("--more", action="append", default=[], help="Java option to add")
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix="cero-startup-") as work:
        tools = run.build_tools(work)
        for version in args.versions:
            command, folder = catch(version, tools, work)
            command = [part for part in command if part not in args.less]
            command[1:1] = args.more
            games = {"cero": command, "original": original(command)}
            if args.only:
                games = {args.only: games[args.only]}
            times = {name: [] for name in games}
            # One after the other, so that both meet the same conditions. The first round only
            # fills the disk cache, and leaves time for CeroClient to list the classes.
            for turn in range(args.runs + 1):
                for name, game in games.items():
                    result = measure(game, folder, work, QUIET if turn else 4)
                    if turn:
                        times[name].append(result)
            for name, results in times.items():
                columns = "   ".join(f"{step} {statistics.median(c):5.2f} ({min(c):.2f}-{max(c):.2f})"
                                     for (step, _), c in zip(STEPS, zip(*results)))
                print(f"{version:8} {name:8} {columns}", flush=True)


if __name__ == "__main__":
    main()
