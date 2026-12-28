import shutil
import sys
from logger import step, ok, fail_

def run():
    step("Checking dependencies...")

    if sys.platform == "win32":
        cmds = ["python", "gcc", "g++", "windres", "cargo"]
    else:
        cmds = ["python3", "cc", "c++", "pkg-config", "cargo"]

    for cmd in cmds:
        if not shutil.which(cmd):
            fail_(f"{cmd} is required.")

    ok("All dependencies satisfied.")
