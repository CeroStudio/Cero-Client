#!/usr/bin/env python3
"""Builds installer/unix/cero-installer.dmg, that players open: python3 installer/unix/macos/build_dmg.py

After build.py, on macOS. The options go to build_installer.py. See signing.py for the signature, that the files of
the launcher receive too.
"""
import os
import shutil
import subprocess
import sys
import tempfile
import time

import signing

HERE = os.path.dirname(os.path.abspath(__file__))
UNIX = os.path.dirname(HERE)
BUILT = os.path.join(os.path.dirname(os.path.dirname(UNIX)), "bin", "macos")
OUTPUT = os.path.join(UNIX, "cero-installer.dmg")


def main():
    for file in ("client/libhusk.dylib", "client/CeroClient", "bootstrapper/ceroclient-bootstrapper"):
        signing.sign(os.path.join(BUILT, file), hardened=False)

    subprocess.run([sys.executable, os.path.join(UNIX, "build_installer.py"), *sys.argv[1:]], check=True)
    program = os.path.join(UNIX, "cero-installer")
    signing.sign(program)  # For install.sh, which takes it alone.

    with tempfile.TemporaryDirectory() as folder:
        contents = os.path.join(folder, "CeroClient Installer.app", "Contents")
        os.makedirs(os.path.join(contents, "MacOS"))
        os.makedirs(os.path.join(contents, "Resources"))
        shutil.copy(os.path.join(HERE, "installer.plist"), os.path.join(contents, "Info.plist"))
        shutil.copy(os.path.join(HERE, "logo.icns"), os.path.join(contents, "Resources"))
        shutil.copy(program, os.path.join(contents, "MacOS"))
        application = os.path.dirname(contents)
        if signing.identity():
            signing.sign(application)
        else:
            # Without any signature, macOS says that a downloaded application is damaged.
            subprocess.run(["codesign", "--force", "--sign", "-", application], check=True)
        image = ["hdiutil", "create", "-volname", "CeroClient", "-srcfolder", folder, "-fs", "HFS+", "-format", "UDZO", "-ov", OUTPUT]
        # It sometimes says "Resource busy", while macOS looks at the new files.
        for last in (False, False, True):
            if subprocess.run(image, check=last).returncode == 0:
                break
            time.sleep(5)
    signing.sign(OUTPUT, hardened=False)
    state = "signed and accepted by Apple" if signing.notarize(OUTPUT) else "signed" if signing.identity() else "not signed"
    print(f"Installer built: {OUTPUT} ({state})")


if __name__ == "__main__":
    main()
