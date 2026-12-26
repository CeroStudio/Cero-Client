#!/usr/bin/env python3
"""Puts the files of the launcher (interface, languages, agent) in assets.dat.

    python3 tools/pack.py [assets] [bin/assets/assets.dat]
"""
import hashlib
import os
import sys
import zipfile

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "packaging"))

from logger import step, ok, info, warn_, fail_
import config


def find_files(root):
    for folder, dirs, files in os.walk(root):
        dirs.sort()
        for file in sorted(files):
            path = os.path.join(folder, file)
            name = os.path.relpath(path, root).replace("\\", "/")
            if not name.startswith(config.INCLUDED):
                continue
            if os.path.islink(path):
                warn_(f"Symlink rejected: {name}")
            elif os.path.splitext(name)[1].lower() not in config.ALLOWED_EXTENSIONS:
                warn_(f"Extension rejected: {name}")
            elif os.path.getsize(path) > config.MAX_FILE_SIZE:
                warn_(f"Too large: {name}")
            else:
                yield name, path


def main():
    root = sys.argv[1] if len(sys.argv) > 1 else config.ASSETS_ROOT
    out = sys.argv[2] if len(sys.argv) > 2 else config.OUT_DAT
    if not os.path.isdir(root):
        fail_(f"Directory {root} not found")
    info(f"Launcher version: {config.LAUNCHER_VERSION}")

    files = list(find_files(root))
    if not files:
        fail_("No assets to package")

    step(f"Building ZIP ({len(files)} files)...")
    os.makedirs(os.path.dirname(out) or ".", exist_ok=True)
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for name, path in files:
            with open(path, "rb") as f:
                data = f.read()
            if name.endswith((".xml", ".json")):
                data = config.VERSION_TAG_REGEX.sub(config.LAUNCHER_VERSION, data.decode("utf-8")).encode("utf-8")
            archive.writestr(name, data)
            info(f"+ {name:50s} {len(data):>8} bytes")

    size = os.path.getsize(out)
    if size > config.MAX_BUNDLE_SIZE:
        fail_(f"ZIP too large: {size}")
    with open(out, "rb") as f:
        digest = hashlib.sha256(f.read()).hexdigest()
    with open(out + ".checksum", "w", encoding="ascii") as f:
        f.write(digest + "\n")
    ok(f"{out}: {size} bytes, {len(files)} files")
    ok(f"sha256: {digest}")


if __name__ == "__main__":
    main()
