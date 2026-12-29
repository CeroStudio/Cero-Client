<h1 align="center"><img src="../../assets/logo.png" width="30" alt="Icône CeroClient"> <strong>Cero</strong>Client</h1>

<p align="center">
  CeroClient est un client Minecraft gratuit et open source conçu pour être hautement optimisé et léger.
</p>

<p align="center">
  <img src="https://img.shields.io/github/stars/CeroStudio/Cero-Client?style=flat" alt="Stars">
  <img src="https://img.shields.io/github/license/CeroStudio/Cero-Client?style=flat" alt="License">
  <img src="https://img.shields.io/badge/Minecraft-1.7.10--26.4.1-green" alt="Versions">
  <img src="https://img.shields.io/github/v/release/CeroStudio/Cero-Client?style=flat" alt="Release">
</p>

<p align="center">
  <img src="../../screenshots/launcher1.png" width="800" alt="Lanceur CeroClient">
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
### Traductions

- [English](../../README.md)

## Fonctionnalités & Tâches

- [x] **Instances**, sur toutes les versions de Minecraft
    - [x] Fabric, Forge, NeoForge, Quilt ou aucun chargeur
    - [x] Mods, packs de textures et shaders depuis Modrinth, avec leurs dépendances et leurs mises à jour
    - [x] Modpacks depuis Modrinth ou un fichier
    - [ ] CurseForge (prêt, en attente de la clé de notre serveur)
    - [ ] Partager un modpack avec un ami grâce à une clé
- [x] **CeroClient en jeu**, sur 19 versions de la 1.7.10 à la 26.4.1
    - [x] 23 modules : bloc visé, touches, CPS, armure, zoom...
    - [x] Menu, éditeur de HUD, profils et thèmes
    - [x] Amis et messages sans quitter le jeu
    - [x] Démarrage plus rapide que le jeu d'origine en 1.16.5 et 1.21.11
    - [x] Première cape, visible par les autres joueurs de CeroClient
    - [ ] D'autres cosmétiques
    - [ ] Neutron, nos propres optimisations du rendu
- [x] **Jouer à Minecraft**
    - [x] Télécharger le manifeste
    - [x] Lire les métadonnées
    - [x] Télécharger les bibliothèques
    - [x] Télécharger le client
    - [x] Télécharger les assets
    - [x] Démarrer le client
    - [x] Installer Fabric
    - [x] Installer Forge
    - [x] Installer Quilt
    - [x] Démarrer Fabric
    - [x] Démarrer Forge
    - [x] Démarrer Quilt
- [x] **Connexion au compte Microsoft**
    - [x] Plusieurs comptes, et des comptes hors-ligne pour ceux qui en ont un
- [x] Créer un installateur
- [x] Créer un système de mise à jour (Updater)
- [x] Réécrire le lanceur en C/C++
- [x] Système d'amis et de chat
    - [x] Envoyer un message
    - [x] Inviter dans son monde (des déconnexions restent à corriger)
    - [x] Ajouter un ami
    - [x] Supprimer un ami
- [ ] Créer une application Android
- [x] 20 langues

Les détails et la suite sont dans la [roadmap](../../ROADMAP.md) (en anglais).

---

## Installation

Sous Linux (x86_64, ARM64) ou macOS (Apple Silicon), lancez cette commande dans un terminal, sans `sudo` :

```sh
curl -fsSL https://raw.githubusercontent.com/CeroStudio/Cero-Client/main/installer/install.sh | sh
```

Sous FreeBSD :

```sh
fetch -qo - https://raw.githubusercontent.com/CeroStudio/Cero-Client/main/installer/install.sh | sh
```

Elle ouvre l'installeur. Relancez-la pour réinstaller ou désinstaller CeroClient.

Tous les téléchargements et instructions pour CeroClient sont disponibles sur notre [Site Web](https://cerostudio.fr/ceroclient) (pas encore à jour) ou depuis les releases.

*Note : macOS est largement non testé — nous n'avons actuellement aucun testeur sur macOS.*

## Architecture

| Composant | Langage | Rôle |
|---|---|---|
| `src/`, `include/` | C / C++ | Lanceur natif, IPC, chiffrement AES-GCM |
| `husk/` | Rust | Husk UI, la bibliothèque graphique du lanceur, avec des scènes 3D en Vulkan ([comment l'utiliser](../../husk/README.md)) |
| `agent/` | Java | CeroClient en jeu : modules, menu, service de mixin, remappeur MCP/ProGuard vers Tiny, classloader personnalisé |
| `bootstrapper/` | Rust | Installation et mise à jour automatique |
| `server/` | Go | Authentification, amis, messages, invitations dans un monde, skins, accès à CurseForge |
| `server/commands/lua/` | Lua | Commandes serveur extensibles (kick, status, friends...) |
| `assets/` | XML / JSON | Interface (écrans, thème, langues) |
| `tools/`, `build.py` | Python | Pipeline de build, empaquetage d'assets |
| `installer/` | Nim | Installateur pour tous les systèmes |

## Compilation depuis les sources

Si vous souhaitez compiler CeroClient vous-même, vous pouvez utiliser les scripts de build fournis dans le dépôt.

*Pour plus d'aide sur l'installation des prérequis et la compilation, veuillez consulter `BUILDING.md`.*

**Prérequis (Linux) :**
* **GCC / G++** ≥ `13.3.0`
* **Python** ≥ `3.9` (Testé : 3.13)
* **Rust / Cargo** (Dernière version stable)
* **pkg-config**
* **Dépendances :** `gio-2.0`, `libcurl` (et `xdg-desktop-portal` pour choisir des fichiers)

**Prérequis (Windows) :**
* **MinGW-w64** (GCC / G++)
* **Rust / Cargo** (Dernière version stable)
* Dépendances pré-compilées dans `%USERPROFILE%\mingw-deps\x64-windows`

### Instructions

1. Clonez le dépôt.
2. Installez toutes les dépendances Python : `pip install -r requirements.txt`
3. Exécutez le script de build : `python3 build.py`

### Développement

Vous pouvez l'exécuter facilement pour le débogage ou pour tester une modification.

1. Installez toutes les dépendances Python : `pip install -r requirements.txt`
2. Exécutez le script d'exécution : `python3 run.py`

---
## Licence

Ce projet est sous licence GNU General Public License v3.0 uniquement.
Voir le fichier [LICENSE](../../LICENSE) pour plus de détails.

CeroClient n'inclut ni ne distribue Minecraft lui-même ou les actifs propriétaires appartenant à Mojang ou Microsoft. Les utilisateurs sont tenus d'obtenir et d'utiliser Minecraft conformément aux conditions de Mojang.

Copyright © 2025–2026 Cero Studio.
