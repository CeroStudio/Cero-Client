#!/usr/bin/env python3
"""Writes the licenses of the Rust libraries at the end of THIRD_PARTY_LICENSES.txt.

    python3 tools/licenses.py

After a change of the dependencies of husk/ or bootstrapper/.
"""
import json
import os
import re
import subprocess

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FILE = os.path.join(ROOT, "THIRD_PARTY_LICENSES.txt")
LINE = "=" * 80 + "\n"
TITLE = "Rust libraries (libhusk and bootstrapper)\n"
TARGETS = ["x86_64-unknown-linux-gnu", "aarch64-unknown-linux-gnu", "x86_64-pc-windows-gnu", "aarch64-apple-darwin",
           "x86_64-unknown-freebsd"]
# When a library lets us choose.
PREFERRED = ["MIT", "Zlib", "ISC", "BSD-3-Clause", "Apache-2.0"]
MIT = """Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE."""


def libraries():
    """What is linked in the binaries of every system, without the build tools."""
    found = {}
    for project in ("husk", "bootstrapper"):
        for target in TARGETS:
            data = json.loads(subprocess.check_output(
                ["cargo", "metadata", "--format-version", "1", "--locked", "--filter-platform", target],
                cwd=os.path.join(ROOT, project), stderr=subprocess.DEVNULL))
            packages = {p["id"]: p for p in data["packages"]}
            nodes = {n["id"]: n for n in data["resolve"]["nodes"]}
            todo, seen = [data["resolve"]["root"]], set()
            while todo:
                one = todo.pop()
                if one in seen:
                    continue
                seen.add(one)
                todo += [d["pkg"] for d in nodes[one]["deps"] if any(k["kind"] is None for k in d["dep_kinds"])]
            for one in seen:
                if packages[one]["source"]:
                    found[packages[one]["name"], packages[one]["version"]] = packages[one]
    return [found[key] for key in sorted(found)]


def texts(package):
    folder = os.path.dirname(package["manifest_path"])
    files = sorted(f for f in os.listdir(folder) if re.match(r"(LICEN[CS]E|COPYING|NOTICE|UNLICENSE)", f, re.I)
                   and os.path.isfile(os.path.join(folder, f)))
    license = package["license"].replace("/", " OR ")
    if "AND" not in license and len(files) > 1:
        for name in PREFERRED:
            chosen = [f for f in files if name.split("-")[0].lower() in f.lower()]
            if name in re.split(r"[ ()]+", license) and chosen:
                files = chosen + [f for f in files if f.upper().startswith("NOTICE") and f not in chosen]
                break
    result = []
    for file in files:
        with open(os.path.join(folder, file), encoding="utf-8", errors="replace") as f:
            result.append("\n".join(line.rstrip() for line in f.read().strip("\n").splitlines()))
    if not result and "MIT" in license:
        owners = ", ".join(re.sub(r"\s*<.*?>", "", a) for a in package["authors"]) or f"the {package['name']} authors"
        result.append(f"MIT License\n\nCopyright (c) {owners}\n\n{MIT}")
    return license, result


def main():
    groups, missing = {}, []
    for package in libraries():
        license, found = texts(package)
        name = f"{package['name']} {package['version']} ({license}) {package['repository'] or ''}".rstrip()
        if not found:
            missing.append((license, name))
        for text in found:
            groups.setdefault(text, []).append(name)
    # A library that names its license without its text: the same text as another one.
    for license, name in missing:
        text = next(t for t, names in groups.items() if all(f"({license})" in n for n in names))
        groups[text].append(name)

    with open(FILE, encoding="utf-8") as f:
        content = f.read()
    start = content.find(LINE + TITLE)
    content = (content if start < 0 else content[:start]).rstrip("\n") + "\n\n" + LINE + TITLE + LINE
    for text, names in sorted(groups.items(), key=lambda group: group[1]):
        content += "\n" + "\n".join(names) + "\n\n" + text + "\n\n" + "-" * 80 + "\n"
    with open(FILE, "w", encoding="utf-8") as f:
        f.write(content)
    print(f"{len({n for names in groups.values() for n in names})} libraries, {len(groups)} texts")


if __name__ == "__main__":
    main()
