import os
import sys
import shutil
import subprocess
from logger import step, ok, fail_

def run():
    step("Building Husk UI (Rust)...")

    if sys.platform == "win32":
        name, dest_dir = "husk.dll", "bin/windows/client"
    elif sys.platform == "darwin":
        name, dest_dir = "libhusk.dylib", "bin/macos/client"
    elif sys.platform.startswith("freebsd"):
        name, dest_dir = "libhusk.so", "bin/freebsd/client"
    else:
        name, dest_dir = "libhusk.so", "bin/linux/client"

    if subprocess.run(["cargo", "build", "--release", "--locked"], cwd="husk").returncode != 0:
        fail_("Husk build failed")

    # Removed first: a running launcher keeps the old file.
    os.makedirs(dest_dir, exist_ok=True)
    dest = os.path.join(dest_dir, name)
    if os.path.exists(dest):
        os.remove(dest)
    shutil.copy2(os.path.join("husk", "target", "release", name), dest)
    ok(f"Husk installed in {dest}")
