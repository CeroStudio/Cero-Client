<h1 align="center"><img src="./assets/logo.png" width="30" alt="CeroClient icon"> <strong>Cero</strong>Client</h1>

<p align="center">
  CeroClient is a free and open Minecraft client designed to be highly optimized and lightweight.
</p>

<p align="center">
  <img src="https://img.shields.io/github/stars/CeroStudio/Cero-Client?style=flat" alt="Stars">
  <img src="https://img.shields.io/github/license/CeroStudio/Cero-Client?style=flat" alt="License">
  <img src="https://img.shields.io/badge/Minecraft-1.7.10--26.4.1-green" alt="Versions">
  <img src="https://img.shields.io/github/v/release/CeroStudio/Cero-Client?style=flat" alt="Release">
</p>

<p align="center">
  <img src="./screenshots/launcher1.png" width="800" alt="CeroClient launcher">
</p>

<p align="center">
  <img src="https://img.shields.io/badge/C-A8B9CC?style=flat&logo=c&logoColor=black" alt="C">
  <img src="https://img.shields.io/badge/C++-00599C?style=flat&logo=cplusplus&logoColor=white" alt="C++">
  <img src="https://img.shields.io/badge/Go-00ADD8?style=flat&logo=go&logoColor=white" alt="Go">
  <img src="https://img.shields.io/badge/Python-3776AB?style=flat&logo=python&logoColor=white" alt="Python">
  <img src="https://img.shields.io/badge/Java-ED8B00?style=flat&logo=openjdk&logoColor=white" alt="Java">
  <img src="https://img.shields.io/badge/Rust-000000?style=flat&logo=rust&logoColor=white" alt="Rust">
  <img src="https://img.shields.io/badge/Nim-FFE953?style=flat&logo=nim&logoColor=black" alt="Nim">
  <img src="https://img.shields.io/badge/Lua-2C2D72?style=flat&logo=lua&logoColor=white" alt="Lua">
</p>

---
### Translations

- [Français](./translation/md/README_fr.md)

## Features & Tasks

- [x] **Instances**, on every version of Minecraft
    - [x] Fabric, Forge, NeoForge, Quilt or no loader
    - [x] Mods, resource packs and shaders from Modrinth, with what they need and their updates
    - [x] Modpacks from Modrinth, or from a file
    - [ ] CurseForge (ready, waiting for the key of our server)
    - [ ] Share a modpack with a friend through a key
- [x] **CeroClient in game**, on 19 versions from 1.7.10 to 26.4.1
    - [x] 23 modules: targeted block, keystrokes, CPS, armor, zoom...
    - [x] Menu, HUD editor, profiles and themes
    - [x] Friends and messages without leaving the game
    - [x] Faster start than the original game on 1.16.5 and 1.21.11
    - [x] First cape, seen by the other players of CeroClient
    - [x] Capes of Mojang and previous skins (from [laby.net](https://laby.net)) in the launcher
    - [x] The same page in the game, on the 19 versions, without restarting it
    - [ ] More cosmetics
    - [ ] Neutron, our own rendering optimizations
- [x] **Play Minecraft**
	- [x] Download Manifest
	- [x] Read Metadata
	- [x] Download Libs
	- [x] Download Client
	- [x] Download Assets
	- [x] Start Client
	- [x] Install Fabric
	- [x] Install Forge
    - [x] Install Quilt
	- [x] Start Fabric
	- [x] Start Forge
    - [x] Start Quilt
- [x] **Connect Microsoft Account**
    - [x] Several accounts, and offline accounts for those who have one
- [x] Create an Installer
- [x] Create an Updater
- [x] Rewrite the Launcher in C/C++
- [x] Friend & Chat system
    - [x] Send Message
    - [x] Invite in his world (some disconnections still to fix)
    - [x] Add Friend
    - [x] Remove Friend
- [ ] Create an Android App
- [x] 20 languages

The details and what comes next are in the [roadmap](ROADMAP.md).

---

## Installation

On Linux (x86_64, ARM64), run this command in a terminal, without `sudo`:

```sh
curl -fsSL https://raw.githubusercontent.com/CeroStudio/Cero-Client/main/installer/install.sh | sh
```

On FreeBSD:

```sh
fetch -qo - https://raw.githubusercontent.com/CeroStudio/Cero-Client/main/installer/install.sh | sh
```

It opens the installer. Run it again to reinstall or uninstall CeroClient.

All downloads and instructions for CeroClient are available on our [Website](https://cerostudio.fr/ceroclient) (not updated yet) or from releases.

*Note: there is no macOS release for now. It can still be [built from the sources](BUILDING.md#macos), but is largely untested.*

## Architecture

| Component | Language | Role |
|---|---|---|
| `src/`, `include/` | C / C++ | Native launcher, IPC, AES-GCM crypto |
| `husk/` | Rust | Husk UI, the graphics library of the launcher, with 3D scenes in Vulkan ([how to use it](husk/README.md)) |
| `agent/` | Java | CeroClient in game: modules, menu, mixin service, MCP/ProGuard→Tiny remapper, custom classloader |
| `bootstrapper/` | Rust | Installation and auto-update |
| `server/` | Go | Authentication, friends, messages, invitations to a world, skins, access to CurseForge |
| `server/commands/lua/` | Lua | Extensible server commands (kick, status, friends...) |
| `assets/` | XML / JSON | Interface (screens, theme, languages) |
| `tools/`, `build.py` | Python | Build pipeline, asset packaging |
| `installer/` | Nim | Installer for every system |

## Building from Source

If you want to compile CeroClient yourself, you can use the provided build scripts in the repository.

*For further assistance with installing prerequisites and compiling, please refer to `BUILDING.md`.*

**Requirements (Linux):**
* **GCC / G++** ≥ `13.3.0`
* **Python** ≥ `3.9` (Tested : 3.13)
* **Rust / Cargo** (Latest stable)
* **pkg-config**
* **Dependencies:** `gio-2.0`, `libcurl` (and `xdg-desktop-portal` to choose files)

**Requirements (Windows):**
* **MinGW-w64** (GCC / G++)
* **Rust / Cargo** (Latest stable)
* Pre-compiled dependencies in `%USERPROFILE%\mingw-deps\x64-windows`

### Instructions

1. Clone the repository.
2. Install all python dependencies: `pip install -r requirements.txt`
3. Run the build script: `python3 build.py`

### Development

You can run it easily for debugging or to test a modification.

1. Install all python dependencies: `pip install -r requirements.txt`
2. Run the run script: `python3 run.py`

---
## License

This project is licensed under the GNU General Public License v3.0 only.
See the [LICENSE](./LICENSE) file for details.

CeroClient does not include or distribute Minecraft itself or proprietary assets owned by Mojang or Microsoft. Users are responsible for obtaining and using Minecraft in accordance with Mojang's terms.

Copyright © 2025–2026 Cero Studio.


