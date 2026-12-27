"""Signature of the macOS files, for the CI. Without certificate in the environment, nothing is signed.

MACOS_CERTIFICATE            "Developer ID Application" certificate and its key (.p12), in base64
MACOS_CERTIFICATE_PASSWORD   password of this file
MACOS_NOTARY_KEY             App Store Connect API key (.p8), in base64
MACOS_NOTARY_KEY_ID          its identifier
MACOS_NOTARY_ISSUER          its issuer
"""
import base64
import functools
import os
import re
import secrets
import subprocess
import tempfile


def run(*command):
    """Never shows the command: it can contain a password."""
    result = subprocess.run(command, capture_output=True, text=True)
    if result.returncode != 0:
        raise SystemExit(f"Error: {command[0]} {command[1]}: {result.stdout}{result.stderr}")
    return result.stdout


@functools.cache
def identity():
    """Puts the certificate in a keychain of its own. Returns its name, or None without certificate."""
    certificate = os.environ.get("MACOS_CERTIFICATE")
    if not certificate:
        return None
    keychain, password = os.path.join(tempfile.mkdtemp(), "cero.keychain-db"), secrets.token_hex(16)
    run("security", "create-keychain", "-p", password, keychain)
    run("security", "set-keychain-settings", keychain)
    run("security", "unlock-keychain", "-p", password, keychain)
    with tempfile.NamedTemporaryFile(suffix=".p12") as file:
        file.write(base64.b64decode(certificate))
        file.flush()
        run("security", "import", file.name, "-k", keychain, "-P", os.environ.get("MACOS_CERTIFICATE_PASSWORD", ""), "-T", "/usr/bin/codesign")
    run("security", "set-key-partition-list", "-S", "apple-tool:,apple:", "-s", "-k", password, keychain)
    others = re.findall(r'"(.+)"', run("security", "list-keychains", "-d", "user"))
    run("security", "list-keychains", "-d", "user", "-s", keychain, *others)
    found = re.search(r'"(Developer ID Application: .+)"', run("security", "find-identity", "-v", "-p", "codesigning", keychain))
    if not found:
        raise SystemExit('Error: MACOS_CERTIFICATE is not a "Developer ID Application" certificate.')
    return found[1]


def sign(path, hardened=True):
    """Apple only accepts what is hardened, but a hardened program can only load what has the same signature."""
    if identity():
        run("codesign", "--force", "--timestamp", *(["--options", "runtime"] if hardened else []), "--sign", identity(), path)


def notarize(path):
    """Apple checks the file, then its answer is put in it: it opens without Internet too."""
    key = os.environ.get("MACOS_NOTARY_KEY")
    if not identity() or not key:
        return False
    with tempfile.NamedTemporaryFile(suffix=".p8") as file:
        file.write(base64.b64decode(key))
        file.flush()
        account = ["--key", file.name, "--key-id", os.environ["MACOS_NOTARY_KEY_ID"], "--issuer", os.environ["MACOS_NOTARY_ISSUER"]]
        answer = run("xcrun", "notarytool", "submit", path, *account, "--wait", "--timeout", "30m")
        if "status: Accepted" not in answer:
            found = re.search(r"id: (\S+)", answer)
            raise SystemExit("Error: refused by Apple.\n" + answer + (run("xcrun", "notarytool", "log", found[1], *account) if found else ""))
    run("xcrun", "stapler", "staple", path)
    return True
