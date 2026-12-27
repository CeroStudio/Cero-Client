# Building CeroClient from source

This document was verified directly against the repository's source code
(`build.py`, `tools/build/*.py`, `installer/*`) and the official release
workflow (`.github/workflows/release.yml`) — not just against the README.

CeroClient is made up of several distinct pieces:

| Component | Language | Role |
|---|---|---|
| `src/`, `include/` | C / C++ | Native launcher, IPC, AES-GCM encryption |
| `husk/` | Rust | Husk UI, the graphics library of the launcher (`libhusk`, loaded at startup) |
| `agent/` | Java (Gradle) | Mixins, MCP/ProGuard-to-Tiny remapping, custom classloader |
| `bootstrapper/` | Rust (edition 2021) | Installation and auto-update |
| `server/` | Go | Auth, friends, WebSocket messaging — built/deployed via Docker, independent of everything else |
| `assets/` | XML / JSON | Interface (screens, theme, languages), packaged into a `.dat` bundle |
| `tools/`, `build.py`, `run.py` | Python (≥ 3.9) | Build orchestration, asset packaging |
| `installer/` | Nim | Installer for every system (its window is drawn by Husk, linked inside) |

The full pipeline (`python3 build.py`) runs, in order: dependency check →
directory setup → Java agent build → Rust bootstrapper build → Husk UI build →
asset packaging → native launcher build → finalization. `run.py` does the same
(minus the bootstrapper) and then launches the built client directly.

---

## Common Prerequisites

- **Git**
- **Python ≥ 3.9** — `requirements.txt` currently lists no external
  dependencies, but running it is still good practice:
  ```sh
  pip install -r requirements.txt
  ```
- **Rust stable** via [rustup](https://rustup.rs/)
- **pkg-config**
- A C/C++ compiler (`cc`/`c++` on Unix, `gcc`/`g++` under MinGW)

`build.py` checks for these tools at startup (`check_deps.py`).

**Java (JDK)**: `build_agent.py` looks for `JAVA_HOME`, then falls back to
scanning standard install locations (JDK 8, 17, 21, or other — in that order
of preference). The official CI uses **JDK 17 (Temurin)** on every platform;
that's the version to prefer even though the compiled bytecode targets
Java 8.

```sh
git clone https://github.com/CeroStudio/Cero-Client.git
cd Cero-Client
```

---

## Linux

```sh
sudo apt-get update
sudo apt-get install -y \
    build-essential pkg-config git \
    libgtk-3-dev libcurl4-openssl-dev
```

> GTK **3** is only used for the tray icon and the file picker: the interface
> itself is drawn by Husk UI.

System tray support is optional — the launcher builds fine without it, just
without a tray icon:

```sh
sudo apt-get install -y libayatana-appindicator3-dev
# or, on older distributions:
sudo apt-get install -y libappindicator3-dev
```

Install Rust (see above), then build:

```sh
pip install -r requirements.txt
python3 build.py
```

Produced artifacts:

```
bin/linux/client/CeroClient
bin/linux/client/libhusk.so
bin/linux/bootstrapper/ceroclient-bootstrapper
bin/assets/assets.dat
```

### Linux ARM64

Identical, except CI installs `nim` via `apt` rather than the x86_64
tarball (only relevant if you're also building the installer — see below).

---

## Windows

The launcher is built under **MSYS2 / MINGW64** — make sure you open the
**"MSYS2 MINGW64"** shell from the Start menu, not "MSYS2 UCRT64" or
"MSYS2 MSYS" (the official CI explicitly uses `msystem: MINGW64`).

> **Gotcha confirmed in real testing:** `check_deps.py` detects Windows via
> `sys.platform == "win32"`. If you install Python via
> `pacman -S python3 python3-pip` (a plain **MSYS**-layer package, no
> `mingw-w64-` prefix), that Python runs with `sys.platform == "msys"`
> rather than `"win32"` — the script then falls into the Unix branch and
> looks for `cc`/`c++` instead of `gcc`/`g++`, failing with
> `✗ cc is required.` even though MinGW-w64 is properly installed.
> **Install Python natively from [python.org](https://www.python.org/downloads/)**
> ("Add python.exe to PATH"), not via `pacman`, so that `sys.platform`
> correctly reports `"win32"`.

> **Important, confirmed in real testing:** on Windows the build invokes
> the specific binary **`mingw32-make`** (see `build_launcher.py`), not
> `make`. The MSYS `make` package (`/usr/bin/make`) does **not** provide
> this binary — install `mingw-w64-x86_64-make`, which provides
> `mingw32-make.exe`, or the compile step fails with `[WinError 2] The
> system cannot find the file specified`.

```sh
pacman -S --needed \
    git zip \
    mingw-w64-x86_64-make \
    mingw-w64-x86_64-gcc \
    mingw-w64-x86_64-pkg-config \
    mingw-w64-x86_64-curl \
    mingw-w64-x86_64-libssh2 \
    mingw-w64-x86_64-nghttp2 \
    mingw-w64-x86_64-libpsl \
    mingw-w64-x86_64-brotli \
    mingw-w64-x86_64-zstd \
    mingw-w64-x86_64-openssl
```

Install **Python** (natively, "Add python.exe to PATH"), **JDK 17
(Temurin)** and **Rust** (rustup) outside of MSYS2, making sure they stay
visible from the MINGW64 shell (start MSYS2 with `MSYS2_PATH_TYPE=inherit`
if needed).

Build, from the MINGW64 shell:

```sh
export PYTHONUTF8=1
pip install -r requirements.txt
python build.py
```

### Installer (Windows)

It is the same one as on the other systems, with what it needs from Windows in `installer/windows/`. Install Nim,
then, from the MINGW64 shell:

```sh
rustup target add x86_64-pc-windows-gnu
python installer/build_installer.py
```

Produced artifact: `installer/cero-installer.exe`, a single file. It installs the bootstrapper in
`%LOCALAPPDATA%\CeroClient`, with shortcuts and an entry in the installed applications, and removes what the previous
installer (NSIS) left. The accounts, the settings and the instances are in `%APPDATA%\.ceroclient`: they are never removed.

It can also be built and tested on Linux, with `mingw-w64`, Wine and `kwin_wayland`:

```sh
python3 installer/build_installer.py windows
python3 tests/installer/windows.py
```

The CI runs the same test on a real Windows: its results are in the summary of the run, its pictures in
`windows-installer-test`.

---

## macOS

The macOS client **is genuinely built and released in CI** (Apple Silicon
only, no Intel/x86_64 release) — **no GTK on the macOS client side**.

> That said, the project notes macOS is "largely untested, due to a lack of
> testers": the build works in CI, but quality support isn't guaranteed.

### macOS implementation notes

- **Tray**: not available on macOS. Closing the window minimizes it to the Dock.
- **Java**: Adoptium's macOS archives extract to `Contents/Home/bin/java`;
  on Apple Silicon the arm64 JRE is downloaded (x64/Rosetta only as a
  fallback when no arm64 build exists for that Java major).
- **`-XstartOnFirstThread`** is added for Minecraft 1.13+ (LWJGL 3 / GLFW).
- Browser opening uses `open` instead of `xdg-open`.
- The release workflow starts the launcher for 15 seconds on `macos-15` and
  uploads the log and a screenshot (`macos-smoke-test` artifact). For another
  branch than `main` and `dev`, run `macOS check` from the Actions tab.

### Known limitations (macOS)

- Minecraft **1.18 and older on Apple Silicon**: Mojang ships no arm64 LWJGL
  natives for those versions, so they need an x64 JRE (Rosetta 2) plus x64
  natives. Not implemented yet (needs a per-architecture runtime directory).
- Without signature, macOS refuses to open the `.dmg` of a release: the player has to allow it in System Settings,
  Privacy & Security, "Open Anyway". The one-line command of the README does not have this problem.
- The account tokens are not in the macOS keychain yet, but in a file that only the player can read.

### Signing the macOS release

It needs the Apple Developer Program (99 USD a year). No Mac is needed: the CI signs.

1. Make a key and a request, and give `cero.csr` to https://developer.apple.com/account/resources/certificates
   ("Developer ID Application"), which gives `developerID_application.cer`:
   ```sh
   openssl req -new -newkey rsa:2048 -nodes -keyout cero.key -out cero.csr -subj "/CN=CeroClient"
   ```
2. Put the key and the certificate in one file, with a password (`-legacy`: macOS does not read the new format):
   ```sh
   openssl x509 -inform DER -in developerID_application.cer -out cero.pem
   openssl pkcs12 -export -legacy -inkey cero.key -in cero.pem -out cero.p12
   ```
3. In App Store Connect, Users and Access, Integrations, create a team key with the "Developer" role, and download
   its `.p8` file.
4. In the settings of the repository, Secrets and variables, Actions, add `MACOS_CERTIFICATE`
   (`base64 -w0 cero.p12`), `MACOS_CERTIFICATE_PASSWORD`, `MACOS_NOTARY_KEY` (`base64 -w0` of the `.p8`),
   `MACOS_NOTARY_KEY_ID` and `MACOS_NOTARY_ISSUER`.

Never commit these files. The next release is signed and sent to Apple by `installer/macos/signing.py`.

```sh
brew install python@3.12 curl pkg-config git nim
brew install --cask temurin@17
curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh -s -- -y
source "$HOME/.cargo/env"

pip install -r requirements.txt
python3 build.py
```

---

## FreeBSD

Supported and built in CI on FreeBSD 14.2:

```sh
env IGNORE_OSVERSION=yes pkg install -y \
    python3 pkgconf gtk3 curl git openjdk17 \
    gmake bzip2 rust nim zip

printf "Name: bzip2\nDescription: bzip2\nVersion: 1.0.8\nLibs: -lbz2\n" \
    > /usr/local/libdata/pkgconfig/bzip2.pc

ln -sf /usr/local/bin/pkg-config /usr/bin/pkg-config
ln -sf "$(command -v nim)" /usr/bin/nim

export PATH="/usr/local/bin:/usr/bin:$PATH"
export PKG_CONFIG_PATH=/usr/local/lib/pkgconfig:/usr/local/libdata/pkgconfig

python3 build.py
python3 installer/build_installer.py
```

---

## Installer (Linux / FreeBSD / macOS)

`installer/build_installer.py` compiles an installer written in
**Nim**. Husk is linked inside it, so that players only have one file to run:

```sh
python3 installer/build_installer.py
```

It needs `nim` on `PATH`, and `husk/target/release/libhusk.a`, which `build.py` leaves there (it is built if
it is missing). Its window and its languages are in `installer/assets/`. On macOS,
`python3 installer/macos/build_dmg.py` builds it and puts it in an application, in `cero-installer.dmg`. It
installs `~/Applications/CeroClient.app`, which only starts the bootstrapper of `~/.ceroclient`: the updates do
not touch the application, so its signature stays valid.

`installer/install.sh` is the one-line command of the README: it downloads the `.tar.gz` of the installer
from the latest release, checks it and runs it.

`python3 tests/installer/run.py` tests it on Linux, with a fake release server. `tests/installer/macos.py` does it
on the macOS runner of the CI: its results are in the summary of the run, its pictures in `macos-smoke-test`.

On Linux x86_64, CI installs Nim **2.0.16** from the official tarball; on
ARM64/FreeBSD/macOS it uses the system package manager (`apt`/`pkg`/`brew`).

Produced artifact: `installer/cero-installer`.

---

## Development (quick build + run)

```sh
pip install -r requirements.txt
python3 run.py
```

`run.py` builds the launcher, Husk UI, the agent and the assets (skipping the
bootstrapper), then launches the produced binary directly.

---

## The server (Go)

`server/` is a separate service (auth, friends, WebSocket), built and
published as a Docker image via `server/Dockerfile` by a dedicated CI
workflow (`.github/workflows/server.yml`) — entirely independent from the
client/installer pipeline described above.

How to run it: [server/README.md](server/README.md).

---

## Troubleshooting

- **No tray icon**: `ayatana-appindicator3-0.1` /
  `appindicator3-0.1` are missing — the build still succeeds, the tray is
  simply disabled (`Tray: NOT detected - disabled`), and closing the window
  minimizes it.
- **"CeroClient cannot show its interface"**: `libhusk` must be next to the
  launcher. Build it again with `python3 build.py`.
- **A 3D scene is wrong or black**: start the launcher with `HUSK_3D=software`. If this
  fixes it, the graphics driver is the cause. See [husk/README.md](husk/README.md).
- **`JAVA_HOME not found`**: Gradle will fall back to the system `PATH`
  Java; set `JAVA_HOME` to a JDK 17 install if the agent build fails.
- **Windows: `[WinError 2] The system cannot find the file specified`
  during compilation** *(confirmed in real testing)* — the `mingw32-make`
  binary is missing. The MSYS `make` package doesn't provide it; install
  `mingw-w64-x86_64-make`.
- **Windows: `✗ cc is required.`** *(confirmed in real testing)* — you're
  likely using the MSYS-layer Python (`pacman -S python3`) instead of
  native Windows Python. `sys.platform` then reports `"msys"` instead of
  `"win32"`, so `check_deps.py` looks for `cc`/`c++` (missing) instead of
  `gcc`/`g++`. Install Python from python.org and rebuild with that Python.
  Also confirm you're in the **MSYS2 MINGW64** shell, not UCRT64/MSYS —
  `mingw-w64-x86_64-*` packages install into `/mingw64`, which isn't on a
  UCRT64 shell's `PATH`.

---

## License

CeroClient is distributed under the **GNU General Public License v3.0
only** (see [`LICENSE`](LICENSE)). CeroClient does not include or
distribute Minecraft itself or proprietary assets owned by Mojang or
Microsoft; users are required to obtain and use Minecraft in accordance
with Mojang's terms.