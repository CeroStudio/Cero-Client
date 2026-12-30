# Roadmap — CeroClient

Goal: offer an experience close to Lunar Client in game (HUD, modules, menu, performance) on 19 versions of Minecraft, with a launcher that also manages instances with their mods, like Prism Launcher.

## What is left

Checked on 2026-12-28. The details are in each step.

| Subject | To do |
|---|---|
| Invitation to a world | Find why players get disconnected |
| Performance | Measure FPS and memory, then Neutron |
| Modules | Item cooldowns, state of the toggles, degrees on the compass, moving the scoreboard and the boss bars |
| Cosmetics | Our player model on the other versions, then other cosmetics |
| Servers | API: forbidden modules, waypoints |
| Instances | CurseForge with a real key |
| Systems | Most features were only tested on Linux: Windows and macOS |

## Scope

| | Play menu | Instances |
|---|---|---|
| Versions | The 19 versions below | All of them, without limit |
| Loader | In-house loader | Vanilla, Fabric, Forge, NeoForge or Quilt |
| CeroClient | Included | Not included |

## Supported versions

The versions are grouped by family: a single adapter must be able to serve a whole family.

| Family | Versions | Java | Window | Names in the code | Drawing of the interface |
|---|---|---|---|---|---|
| **A — Legacy** | 1.7.10, 1.8.9, 1.12.2 | 8 | LWJGL 2 | SRG / MCP | Direct OpenGL |
| **B** | 1.14.4, 1.15.2 | 8 | GLFW | Mojang mappings | Without `PoseStack` |
| **C** | 1.16.5, 1.17.1, 1.18.2, 1.19.4 | 8 / 16 / 17 | GLFW | Mojang mappings | `PoseStack` |
| **D** | 1.20.1, 1.20.4, 1.21.1, 1.21.4 | 17 / 21 | GLFW | Mojang mappings | `GuiGraphics` |
| **E** | 1.21.11 | 21 | GLFW | Mojang mappings | `GuiGraphics`, deferred rendering |
| **F** | 26.1, 26.2, 26.3, 26.4, 26.4.1 | 25 | GLFW, then SDL from 26.3 | Not obfuscated | `GuiGraphicsExtractor`, deferred rendering |

Java, window and mappings were checked in the Mojang metadata on 2026-12-26. The "Drawing" column was confirmed in the code of each version.

**Pilot versions:** 1.8.9 (A) and 1.21.11 (E). Each feature is validated there before being ported elsewhere.

## Step 0 — Scoping

- [x] Limit the Play menu to the 19 versions (`playVersions` in `src/ui/native/play.cpp`)
- [x] Align `testVersions` in `agent/build.gradle.kts`
- [x] Keep every version available in the instances
- [x] Choose the loader: in-house for Play, CeroClient is not a Fabric mod
- [x] Offer 26.4 and its fix 26.4.1

**Done when:** the Play menu offers exactly the wanted versions.

## Step 1 — Foundations of the agent

- [x] Start the 19 versions with the agent and write down the result of each one (see below)
- [x] Fix the remapping with Java 8: `FileAlreadyExistsException` in `JarRemapper.stripSignatureAndManifest`
- [x] Never keep an incomplete `*.mapped.jar`: write to a temporary file, then rename it
- [x] `CeroMixinService`: keep a reference to the class loader of the game instead of depending on the one of the current thread
- [x] `EventBus`: isolate the errors of the listeners, sort when registering rather than at each event, allow unregistering
- [x] World/server events on the 19 versions: `WorldTracker` follows the state of the game at each tick
- [x] Selection of the mixins by family (`GameFamily`, `MixinConfigs`), with a visible failure if an injection does not find its target
- [x] Limit the `[DEBUG]` logs of `CeroMixinService` (`-Dcero.debug=true` to get them back)
- [x] Unit tests: `EventBus`, `CapabilitySet`, conversion of the mappings
- [x] Automatic test: `python3 tests/launch/run.py` (Linux, KWin)

**Done when:** the 19 versions start and send tick, connection and disconnection.

### Results of 2026-12-26 (Linux, offline player)

The 19 versions pass the scenario of `tests/launch/run.py`: title screen, creating a world and leaving it, joining a server and leaving it, joining again then being kicked when the server closes. The events received are exactly the expected ones.

Not tested: Windows, macOS, Microsoft account, real remote server, changing server behind a proxy (only covered by a unit test).

## Step 2 — Access to the game

- [x] Events: `RenderHudEvent`, `KeyEvent`, `MouseButtonEvent`, `MouseScrollEvent`, `ScreenOpenEvent`, `ScreenCloseEvent`, `ChatEvent`
- [x] Drawing API (`Draw`): text, rectangle, texture, scale, screen size
- [x] Player and world API (`CeroApi.game()`): position, FPS, ping, health, armor, held item, effects, keys
- [x] One adapter per way of drawing, in `core/game`: `LegacyDraw` (A), `ClassicDraw` (B, C), `GraphicsDraw` (D, E, F)
- [x] Modules and adapters independent from the loader: all the Minecraft names go through `Reflect`, the only place to translate for Fabric
- [x] Implementation on the pilots, then port to the other families

**Done when:** the same code shows the FPS in 1.8.9 and in 1.21.11.

### Results of 2026-12-26 (Linux)

The same code (`tests/launch/GameCheck.java`) shows the same HUD on the 19 versions, checked on a screenshot of each one.

- From 1.14.4 on, keyboard and mouse are tested by calling the method of the game, not with a real device.
- Armor is not tested in 1.7.10, where no command can equip it.
- The cost of the drawing in FPS is not measured.
- Keyboard and mouse events cannot be cancelled: to be planned for the menu of step 4.

## Step 3 — Modules

- [x] `Module` class: turned on and off while playing, category, keyboard shortcut
- [x] Typed settings: boolean, number, color, choice, key
- [x] Saved by `ConfigApi`, with profiles (`cero/config/profile-<name>.properties`)
- [x] First HUD modules: FPS, CPS, keystrokes, coordinates, ping, armor, effects
- [x] First game modules: zoom, toggle sprint, brightness
- [x] Follow the rules of the servers: a forbidden module turns off on the server and comes back afterwards
- [x] Thirteen more modules: targeted block (WAILA), crosshair, toggle sneak, compass, item count, reach, combo, speed, saturation, clock, session, memory, time of the world
- [x] Screens of the game in our style: buttons, sliders, dark inventories, our font, and a module for the hotbar
- [x] Pictures of the game in the HUD: blocks, items and effects
- [x] Rounded backgrounds, with a setting for the radius
- [x] The name of the targeted block melts into the next one, and its box follows (the picture grows and shrinks: the game cannot draw a transparent item)
- [x] Saturation on the hunger bar and preview of the held food, like AppleSkin (exhaustion is missing: the servers do not send it)
- [x] Effects: our icons or our list take the place of those of the game
- [x] The menu opens where it was closed
- [ ] Item cooldowns, state of the toggles on screen, degrees on the compass
- [ ] Move the scoreboard and the boss bars of the game

**Done when:** ten modules work on both pilots and keep their settings after a restart.

### Results of 2026-12-26 (Linux)

The ten modules work on the 19 versions, with screenshots. The restart is tested on both pilots.

- At the first launch, only FPS and zoom (C key) are on.
- No server rule is provided: none of the ten modules should be concerned. They are added in `cero/config/server-rules.properties` (`module=domain1,domain2`).
- A press of less than 50 ms on the sprint key may be missed by toggle sprint.
- The zoom does not lower the sensitivity of the mouse.

### New modules, 2026-12-28 (Linux)

`run.py --modules <version>` turns on the 23 modules in a world and compares them with the game: they pass on 18 versions. The Play menu has 19: the missing one was not written down.

- The targeted block never names an invisible entity: that would be cheating.
- The custom crosshair replaces the whole crosshair, so the attack indicator of 1.9 and later is not shown with it.

## Step 4 — Interface in game

- [x] Menu of the modules (right Shift): search, categories, settings, profiles
- [x] HUD editor: move, resize, align
- [x] Translations in 20 languages, as in the launcher
- [x] Title screen in the colors of CeroClient
- [x] Name made from its Blockbench model (`tools/title/title.gltf`, drawn by `tools/title.py`), and the player beside the buttons
- [x] Buttons, sliders and tabs of the game in the style of the menu
- [x] New style: font, Phosphor icons (MIT), rounded corners, cards, profiles always visible
- [x] Layout and themes in XML: adapted to the size of the window, and that the player can change
- [x] Complete HUD editor: add, remove and configure in place

**Done when:** a player configures everything without changing a file.

### Results of 2026-12-26 (Linux)

A simulated player opens the menu, searches for a module, changes settings, creates and deletes a profile, then moves a module: everything passes on the 19 versions.

- The Minecraft text was drawn over the title screen, from 1.15.2 to 1.21.4. The fix is checked on 1.15.2, 1.18.2 and 1.21.4 only.
- Text input is fixed in 26.1 and 26.2. Chinese and Japanese were not tried.
- The text is checked in French only: the other languages are complete, but nobody looked at how they are displayed.

### New style

The interface is drawn by the client at the exact size of the window, then shown by the game: it looks the same everywhere.

- **Themes:** the button that creates a theme copies the current one to `cero/themes/`. `theme.xml` holds the colors (the corners are the same everywhere), `menu.xml` the layout, `icons/` optional SVG icons. An error in a file is shown, and the original theme takes over.
- **Tests:** `run.py --quick <version>` checks the screens in about a minute. `UiTest` draws the interface without starting the game, in `agent/build/ui`.
- **Versions checked:** 1.7.10, 1.8.9, 1.14.4, 1.15.2, 1.16.5, 1.18.2, 1.21.4, 1.21.11 and 26.4.1. The new style was not tried on the others.
- **Measured cost, menu open (854 × 480 window):** about 0.4 ms per frame at rest and 3 ms when a control changes. Painting everything again takes about 27 ms in 1080p and 79 ms in 4K: this happens when the menu opens, and partly while scrolling.

## Step 5 — Performance

- [ ] Play menu: **Neutron**, our own rendering optimizations (the role of Sodium), because the in-house loader does not load Fabric mods
  - Also on the versions before Fabric (1.7.10 to 1.12.2). It is harder there: the rendering code is spread over the whole game instead of being in one place
  - To do after the measures below, one family of versions at a time
- [x] Measure the startup time against the original game, and go under it on the recent versions
- [ ] Measure FPS and memory against the original game

**Done when:** the measures are done on both pilots.

### Startup, 2026-12-28 (Linux)

Seconds until the textures are ready, median of three starts taken in turns, on a laptop with an i7 of the 11th generation:

| Version | Original game | CeroClient before | CeroClient now |
|---|---|---|---|
| 1.8.9 | 3.3 | 3.8 | 3.5 |
| 1.16.5 | 16.4 | 17.8 | 6.8 |
| 1.21.11 | 9.4 | 11.2 | 7.7 |

- The classes of the game are read straight from its jar, by several threads, and their access flags are changed in place.
- The first start of a version lists its classes (`cero-classes.txt`, next to the jar). The next ones load them in advance.
- Up to 1.18.2, the conversion of old worlds is prepared only when a world needs it. Data of 1.12.2 gives the same result as in the original game.
- From Java 17, the launcher makes a cache of the libraries when the game closes for the first time (`src/launch/class_cache.c`, about 65 MB for a version).
- The launcher no longer downloads the jar of the game again at each start.
- Measures: `tests/launch/startup.py`.
- Not tested: Windows and macOS.

## Step 6 — Social and cosmetics

- [x] Friends and messages in game, through the existing launcher and server
- [x] Heads of the friends and pictures of the messages in game
- [x] CeroClient logo before the names of its players, in the tab list and above their heads
- [x] Invitation to a world: real players join each other
- [ ] Disconnections in the world of a friend: cause not known yet
- [x] Our own model of the player (`core/player`), the same for all the versions
- [x] 1.7.10 drawn with it: every layer of the skins, and slim arms
- [x] The same model on both pilots (1.8.9 and 1.21.11), and on 1.12.2
- [ ] The same model on the other versions, to attach the cosmetics to it
- [x] First cape: chosen in the launcher, seen by the other players of CeroClient on the 19 versions
- [ ] Other cosmetics
- [ ] API for the servers: forbidden modules, waypoints

### Invitation to a world, 2026-12-27 (Linux)

The connection goes through the CeroClient server: it works behind any router, and nobody sees the address of a friend.
The traffic of the guests is therefore on this server (`server/README.md`).

- Whole path with the real server and launchers, with fake games: `tests/native/worlds.py`.
- Real Minecraft on 1.8.9, 1.16.5, 1.21.11 and 26.4.1, one side at a time against a script: `tests/launch/run.py --world`.
- The guest needs the same version, and a real account: the world checks it.
- Two real players, 2026-12-28: joining a friend works, but there are disconnections. To look at later.
- Not tested: the delay on the Internet, the other versions, Windows and macOS.

### Cape, 2026-12-28 (Linux)

The server keeps the name of the cape of each account, and gives it with the answer that tells who uses CeroClient. The pictures are in the agent.
The game draws and moves the cape as its own, so its option to hide it still works, and the elytra keep their usual look.

- A new cape: its picture in `agent/src/main/resources/cero/capes` and `assets/ui/img`, its name in `server/capes.go`, `Capes.KNOWN`, `skins.cpp` and `app.cpp`. `tools/cape.py` makes the picture of the first one from the logo.
- A cape of CeroClient goes before the one of Mojang.
- The launcher shows the worn cape on the player, and also changes the one of Mojang. "No cape" takes both off.
- The old skins come from laby.net, which has no documented API: if it changes, only this tab stops working. Its address is only asked when the player opens the tab. NameMC has no API, and Crafty.gg blocks the applications.

In the game, the Skins page of the menu has the same skins, old skins and capes. The launcher keeps the account: it gives the lists and the pictures through the bridge, and changes what is worn.

- The game only asks Mojang for a skin when it starts, so the agent replaces the skin and the cape of its own player (`Wardrobe`, `Capes`). This also works for a change made in the window of the launcher.
- The other players see a new skin or a cape of Mojang when the player joins a server again, and the cape of CeroClient within a minute.
- `tests/launch/run.py --player` puts on a skin and a cape while the game runs, and looks at the colors on the screen.
- A change is seen by the others within a minute.
- From the launcher of a player to the game of another one, with the real server: `tests/native/game.py`. On a real Minecraft: `tests/launch/run.py --player`.
- Seen in game on 1.7.10, 1.8.9, 1.12.2, 1.14.4, 1.15.2, 1.16.5, 1.20.1, 1.20.4, 1.21.4, 1.21.11, 26.1 and 26.4.1. The seven others have the same code as one of these.
- Not tested: two real accounts, Windows and macOS.

### Player from 1.8, 2026-12-28 (Linux)

Our faces take the place of those of the game once, when it makes its renderer of players. The game draws them as its own: nothing is added to a frame, and the options of the skin still work.

- `tests/launch/run.py --player 1.8.9` compares every corner of the 144 faces (wide and slim arms) with a model that the game has just made.
- Same faces on 1.8.9, 1.12.2 and 1.21.11.
- If the game has another shape, its own player stays.

### Player of 1.7.10, 2026-12-28 (Linux)

The game computes the pose, the light and the colors; we draw the shape. The texture of the game is not changed: the heads placed in the world use it.

- `tests/launch/run.py --player` compares our drawing with the one of the game for an old skin, then shows two skins with every layer.
- Cost: 4.5 µs for a player, against 3.1 µs for the game.
- The heads placed in the world and worn still have a single layer.
- Not tested: a skin downloaded from Mojang, armor and items in hand, Windows and macOS.

## Launcher

- [x] Own graphics library, Husk UI, instead of a web page
- [x] Play page: versions as cards, with CeroClient or the original game
- [x] Friends, messages with files, skins and capes
- [x] Settings: game window, storage, network, Discord, interface, account
- [x] Several Microsoft accounts, and offline accounts once one of them owns the game (`tests/native/accounts.py`)
- [x] A version that is already installed starts without any network
- [x] Installer and updates on Windows, macOS, Linux and FreeBSD
- [x] 20 languages
- [ ] Move the folder of the game to another disk

### Content of the instances

The Play menu never loads the mods of Fabric or Forge: this is only for the instances.

- [x] Catalog of Modrinth: mods, resource packs and shaders for the version and the loader of the instance
- [x] Install with the required mods, update, turn off, delete, recognize the files added by hand
- [x] CurseForge through our server (`server/curseforge.go`), shown once the server has a `CURSEFORGE_KEY`
- [ ] Check CurseForge with a real key
- [x] Install a whole mod pack as a new instance, from the catalog or from a file (`.mrpack`, `.zip` of CurseForge)
- [x] Details of a project on click: picture, author, license, and its web page
- [x] Export an instance to a file (`.mrpack`), with the custom mods and the settings of the mods, without the worlds nor the options of the player
- [x] Share a mod pack with a friend through a key (`server/packs.go`), for 30 days
  - The server never stores the mods: only the list (game, loader, references and hashes of the files)
  - The launcher of the friend downloads everything again from Modrinth and CurseForge
  - With a custom mod in it, both are told: the player sends the exported file, and the friend has a button to import it

Test: `tests/native/content.py`, with the real Modrinth and a real game.

## Order of the ports

1. **Pilots:** 1.8.9 and 1.21.11
2. **Close families:** 1.7.10 and 1.12.2, then D
3. **Current version:** family F
4. **The rest:** C, then B
