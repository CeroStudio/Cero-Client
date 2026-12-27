#!/usr/bin/env python3
"""Shows a Minecraft scene with Husk on Linux, after build.py, and measures the processor that it uses.

    python3 tests/native/scene.py [--software] [libhusk.so]

The window opens in a virtual screen (kwin_wayland). The textures come from a Minecraft 1.21 already downloaded
by a test of the agent. The picture of the scene goes to tests/out/scene.
"""
import glob
import json
import math
import os
import random
import shlex
import shutil
import subprocess
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, "tests", "out", "scene")
TEXTURES = ["grass_block_top", "grass_block_side", "dirt", "stone", "oak_log", "oak_log_top", "oak_leaves",
            "oak_planks", "glass", "poppy", "dandelion", "short_grass", "cobblestone", "sand", "water_still"]
SCENE = """<stack background="#87B5FF">
    <scene turn="true" camera="6 7 14" target="0 4 1" fov="50" ambient="0.55">
        <model src="world"/>
        <character id="player" src="player" walk="true" position="0.5 3 5.5" rotation="0 25 0"/>
    </scene>
    <button place="right bottom" width="160" height="48" margin="0 20 20 0" radius="14" background="#FFFFFF"/>
</stack>
"""


def world(size=32):
    """Hills around a small house, with trees and a pond."""
    rng = random.Random(4)
    blocks = {}
    middle = size // 2
    for x in range(size):
        for z in range(size):
            far = max(0, math.hypot(x - middle, z - middle) - 9)
            top = 2 + round(far * 0.35 * (1 + math.sin(x * 0.5) * math.cos(z * 0.4)) * 0.6)
            pond = math.hypot(x - middle - 6, z - middle - 5) < 2.6
            for y in range(top + 1):
                blocks[x, y, z] = "g" if y == top else "d" if y > top - 2 else "s"
            if pond:
                blocks[x, 2, z] = "w"
                blocks[x, 1, z] = "a"
            elif rng.random() < 0.14:
                blocks[x, top + 1, z] = rng.choice("ffyhhh")
            elif far > 1 and z < middle + 2 and rng.random() < 0.05:
                for y in range(1, 6):
                    blocks[x, top + y, z] = "l"
                for dx in range(-2, 3):
                    for dz in range(-2, 3):
                        for dy in range(4, 8):
                            if abs(dx) + abs(dz) + max(0, dy - 5) * 2 < 5:
                                blocks.setdefault((x + dx, top + dy, z + dz), "v")
    for x in range(-4, 2):
        for z in range(-4, 1):
            for y in range(3, 7):
                edge = x in (-4, 1) or z in (-4, 0)
                corner = x in (-4, 1) and z in (-4, 0)
                kind = "l" if corner else "c" if y == 3 else "p"
                if y == 5 and edge and not corner and (x + z) % 2:
                    kind = "i"
                if x == 0 and z == 0 and y < 5:
                    edge = False
                blocks.pop((middle + x, y, middle + z), None)
                if edge:
                    blocks[middle + x, y, middle + z] = kind
        for step in range(4):
            for z in {-5 + step, 1 - step}:
                blocks[middle + x, 7 + step, middle + z] = "c"
    height = max(y for _, y, _ in blocks) + 1
    layers = [["".join(blocks.get((x, y, z), ".") for x in range(size)) for z in range(size)] for y in range(height)]
    green = "#79C05A"
    return len(blocks), {"blocks": {
        "g": {"top": "grass_block_top" + green, "side": "grass_block_side", "bottom": "dirt"}, "d": "dirt", "s": "stone",
        "l": {"side": "oak_log", "all": "oak_log_top"}, "v": {"all": "oak_leaves#59AE30", "open": True}, "p": "oak_planks",
        "i": {"all": "glass", "open": True}, "c": "cobblestone", "a": "sand", "w": {"all": "water_still#3F76E4", "open": True},
        "f": {"cross": "poppy"}, "y": {"cross": "dandelion"}, "h": {"cross": "short_grass" + green}}, "layers": layers}


def main():
    library = next((a for a in sys.argv[1:] if not a.startswith("--")), os.path.join(ROOT, "bin", "linux", "client", "libhusk.so"))
    jars = glob.glob(os.path.join(ROOT, "tests", "out", "versions", "*", ".ceroclient", "versions", "1.21.*", "1.21.*.jar"))
    if not jars:
        sys.exit("No Minecraft 1.21 in tests/out/versions: run tests/launch/run.py first")
    shutil.rmtree(OUT, ignore_errors=True)
    os.makedirs(os.path.join(OUT, "run"), mode=0o700)
    with zipfile.ZipFile(jars[0]) as jar:
        for name in TEXTURES:
            with open(os.path.join(OUT, name + ".png"), "wb") as f:
                f.write(jar.read(f"assets/minecraft/textures/block/{name}.png"))
        with open(os.path.join(OUT, "player.png"), "wb") as f:
            f.write(jar.read("assets/minecraft/textures/entity/player/wide/steve.png"))
    count, blocks = world()
    print(count, "blocks")
    with open(os.path.join(OUT, "blocks.json"), "w") as f:
        json.dump(blocks, f)
    with open(os.path.join(OUT, "scene.xml"), "w") as f:
        f.write(SCENE)
    exe = os.path.join(OUT, "scene")
    subprocess.run(["c++", "-std=c++17", "-O2", "-o", exe, os.path.join(ROOT, "tests", "native", "scene.cpp"), "-ldl", "-pthread"], check=True)

    env = {**os.environ, "XDG_RUNTIME_DIR": os.path.join(OUT, "run")}
    for name in ("WAYLAND_DISPLAY", "DISPLAY"):
        env.pop(name, None)
    if "--software" in sys.argv:
        env["HUSK_3D"] = "software"
    script, log, result = (os.path.join(OUT, name) for name in ("start.sh", "log.txt", "result"))
    command = shlex.join([exe, os.path.abspath(library), OUT, "player", *TEXTURES])
    with open(script, "w") as f:
        f.write(f"#!/bin/sh\n{command} > {shlex.quote(log)} 2>&1\necho $? > {shlex.quote(result)}\n")
    os.chmod(script, 0o755)
    subprocess.run(["dbus-run-session", "kwin_wayland", "--virtual", "--no-lockscreen", "--width", "1920", "--height", "1080",
                    "--exit-with-session", script], env=env, timeout=60, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    print(open(log, encoding="utf-8").read(), end="")
    sys.exit(int(open(result).read()) if os.path.exists(result) else 1)


if __name__ == "__main__":
    main()
