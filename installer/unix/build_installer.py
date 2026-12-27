#!/usr/bin/env python3
"""Builds installer/unix/cero-installer, a single file that contains Husk.

On macOS, installer/unix/macos/build_dmg.py puts it in an application.

python3 installer/unix/build_installer.py [release|debug] [-d:releases=ADDRESS]   (another address: for the tests)
"""
import os
import shutil
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
HUSK = os.path.join(os.path.dirname(os.path.dirname(HERE)), "husk")
LIBRARY = os.path.join(HUSK, "target", "release", "libhusk.a")
OUTPUT = os.path.join(HERE, "cero-installer")
MACOS = os.path.join(HERE, "macos")

# What a Rust library needs from the system.
if sys.platform == "darwin":
    FRAMEWORKS = ("AppKit", "ApplicationServices", "Carbon", "CoreFoundation", "CoreGraphics", "CoreServices",
                  "CoreVideo", "Foundation", "QuartzCore")
    SYSTEM = ["-lobjc", "-liconv", *(f"-framework {name}" for name in FRAMEWORKS), "-Wl,-dead_strip"]
elif sys.platform.startswith("freebsd"):
    SYSTEM = ["-lpthread", "-lm", "-lrt", "-lutil", "-lexecinfo", "-lkvm", "-lmemstat", "-lprocstat", "-ldevstat",
              "-lgcc_s", "-Wl,--gc-sections"]
else:
    SYSTEM = ["-lpthread", "-lm", "-ldl", "-lrt", "-lutil", "-lgcc_s", "-Wl,--gc-sections"]


def main():
    mode = "release"
    options = []
    for argument in sys.argv[1:]:
        if argument in ("release", "debug"):
            mode = argument
        elif argument.startswith("-d:"):
            options.append(argument)
        else:
            sys.exit(__doc__)
    if not shutil.which("nim"):
        sys.exit("Error: the Nim compiler is not in the PATH.")
    # Already there after build.py.
    if not os.path.exists(LIBRARY):
        subprocess.run(["cargo", "build", "--release", "--locked"], cwd=HUSK, check=True)

    if sys.platform == "darwin":
        # The program of the installed application, that the installer contains.
        starter = os.path.join(MACOS, "starter")
        subprocess.run(["cc", "-Os", "-Wall", "-o", starter, starter + ".c"], check=True)
        sys.path.insert(0, MACOS)
        import signing
        signing.sign(starter)

    command = ["nim", "c", "--mm:arc", "--threads:on", "--hints:off", f"-o:{OUTPUT}",
               f"--passL:{LIBRARY}", *(f"--passL:{flag}" for flag in SYSTEM), *options]
    if sys.platform != "darwin":
        command.append("-d:ssl")
    command += ["-d:release", "--opt:size", "-d:strip"] if mode == "release" else ["--debuginfo", "--lineTrace:on"]
    command.append(os.path.join(HERE, "src", "main.nim"))
    if subprocess.run(command).returncode != 0:
        sys.exit("Error: the installer could not be built.")
    print(f"Installer built: {OUTPUT}")


if __name__ == "__main__":
    main()
