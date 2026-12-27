#!/usr/bin/env python3
"""Builds installer/cero-installer, a single file that contains Husk.
On Windows, and elsewhere with "windows" (needs mingw-w64), it is installer/cero-installer.exe.

On macOS, installer/macos/build_dmg.py puts it in an application.

python3 installer/build_installer.py [release|debug] [windows] [-d:releases=ADDRESS]   (another address: for the tests)
"""
import os
import re
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
HUSK = os.path.join(ROOT, "husk")
LIBRARY = os.path.join(HUSK, "target", "release", "libhusk.a")
OUTPUT = os.path.join(HERE, "cero-installer")
# The Rust of Windows usually works with the compiler of Microsoft, and Nim with GCC.
WINDOWS = "x86_64-pc-windows-gnu"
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

WINDOWS_SYSTEM = [f"-l{name}" for name in ("kernel32", "ntdll", "userenv", "ws2_32", "dbghelp", "gdi32", "user32", "imm32", "dwmapi",
                                           "uxtheme", "ole32", "oleaut32", "shell32", "uuid", "propsys", "winmm",
                                           "synchronization")] + ["-Wl,--gc-sections"]


def resources(folder):
    """The icon, the version and the manifest of the .exe."""
    with open(os.path.join(ROOT, "tools", "packaging", "config.py"), encoding="utf-8") as f:
        version = re.search(r'LAUNCHER_VERSION = "([\d.]+)"', f.read())[1]
    numbers = ",".join((version.split(".") + ["0"] * 4)[:4])
    output = os.path.join(folder, "resources.o")
    cross = "x86_64-w64-mingw32-windres"
    subprocess.run([cross if shutil.which(cross) else "windres", f"-DVERSION={version}", f"-DNUMBERS={numbers}",
                    f"-I{os.path.join(ROOT, 'assets')}", f"-I{os.path.join(HERE, 'windows')}",
                    os.path.join(HERE, "windows", "installer.rc"), output], check=True)
    return output


def main():
    mode = "release"
    windows = sys.platform == "win32"
    options = []
    for argument in sys.argv[1:]:
        if argument in ("release", "debug"):
            mode = argument
        elif argument == "windows":
            windows = True
        elif argument.startswith("-d:"):
            options.append(argument)
        else:
            sys.exit(__doc__)
    if not shutil.which("nim"):
        sys.exit("Error: the Nim compiler is not in the PATH.")
    if windows:
        build_windows(mode, options)
        return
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

    compile(mode, OUTPUT, [LIBRARY, *SYSTEM], options if sys.platform == "darwin" else ["-d:ssl", *options])


def build_windows(mode, options):
    # Always asked to cargo, which only builds what changed.
    subprocess.run(["cargo", "rustc", "--release", "--locked", "--lib", "--crate-type", "staticlib", "--target", WINDOWS], cwd=HUSK, check=True)
    target = os.environ.get("CARGO_TARGET_DIR", os.path.join(HUSK, "target"))
    library = os.path.join(target, WINDOWS, "release", "libhusk.a")
    if sys.platform == "win32":
        options = [f"--gcc.path:{os.path.dirname(shutil.which('gcc'))}", *options]
    else:
        options = ["-d:mingw", *options]
    with tempfile.TemporaryDirectory() as folder:
        # Nothing of GCC beside the .exe.
        compile(mode, OUTPUT + ".exe", [library, resources(folder), *WINDOWS_SYSTEM, "-static"], ["--cpu:amd64", "--app:gui", *options])


def compile(mode, output, libraries, options):
    command = ["nim", "c", "--mm:arc", "--threads:on", "--hints:off", f"-o:{output}",
               f"--passC:-I{os.path.join(ROOT, 'include')}", f"--passC:-I{os.path.join(HERE, 'windows')}",
               *(f"--passL:{flag}" for flag in libraries), *options]
    command += ["-d:release", "--opt:size", "-d:strip"] if mode == "release" else ["--debuginfo", "--lineTrace:on"]
    command.append(os.path.join(HERE, "src", "main.nim"))
    if subprocess.run(command).returncode != 0:
        sys.exit("Error: the installer could not be built.")
    print(f"Installer built: {output}")


if __name__ == "__main__":
    main()
