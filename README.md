# Obsidian Client

Minecraft: Java Edition **26.3**, optimized, with no launcher. Open Obsidian Client and Minecraft starts.
Linux, C++17 / Qt 6 plus a Fabric mod.

Obsidian Client runs Minecraft 26.3 on Fabric with performance mods (Sodium, Lithium, FerriteCore, ImmediatelyFast,
Entity Culling, Krypton, Fast Noise, Structure Layout Optimizer, ScalableLux, C2ME, BadOptimizations, Mod Menu) and its own mod, **Obsidian Core**. Game files are
downloaded from Mojang's servers on your PC; nothing from Mojang is changed on disk or redistributed. All
modifications happen inside the game while it runs, the way every Fabric mod works. There are no cheating features.
You need to own Minecraft: Java Edition to play online.

> Obsidian Client is not an official Minecraft product and is not approved by or associated with Mojang or Microsoft.

## How it works

* **No launcher window.** Running `ObsidianClient` starts Minecraft straight away. The finished Java command line is
  saved after the first start, so normal starts make no network requests and do no file checks.
* **Obsidian Client's main menu** with Play, Mods, Textures and Stats tabs, over a small interactive 3D village. It isn't a Minecraft
  world (no server, no chunks): the village is data in the mod, ray traced by its own shader with moon shadows, lamp light,
  ice reflections, aurora and snow, using the block textures of your resource packs and your skin. Drag to look around,
  scroll to zoom, click the ground to walk there, lamps and windows to switch them, people to make them jump, the crystal
  to set it off. Its resolution drops by itself on slower graphics cards. The screen is black until it has loaded.
  `"menuScene": false` shows Minecraft's panorama instead, `"customMainMenu": false` Minecraft's own menu. Buttons that mods add to the title screen are under **⋮**.
* **Mods tab:** search and install mods from Modrinth (with required dependencies), turn them off or remove them. Mods
  that don't change Minecraft's code start right away; the others (most: 38 of 41 popular ones) need a restart, because
  Java can't add methods or fields to classes that are already loaded. **Restart now** does it.
  Mods that are marked as incompatible are refused, and removing a mod also removes what only it needed
  (after asking; to the trash).
* **Textures tab:** search, install, use and remove resource packs from Modrinth (removed ones go to the trash).
* **Stats tab:** time in worlds and on servers today, this week and in total, and for every world and server
  (`<instance>/.obsidian/playtime.json`). Single ones or all can be deleted; worlds and servers themselves are not touched.
* **Screenshots** (picture icon in the main menu, or the pause menu): grid, large view, copy, delete to the trash.
* **Settings** (sliders icon, pause menu, or Right Shift in a world): everything in `config/obsidiancore.json`, memory,
  updates and backups.
* **Game menu:** centred, icon buttons last. "Obsidian game menu" in the settings switches to Minecraft's own.
* **Zoom:** hold Z (changeable in Controls); the wheel changes the magnification.
* **Switch accounts in game, no restart.** Click your name: pick a saved account, add an offline username,
  or sign in with Microsoft, and you play as it right away (like In-Game Account Switcher: Obsidian Core replaces the
  session and everything Minecraft made from it: profile, chat-signing keys, friends, reporting, telemetry, Realms).
  Switching works from the menus, not inside a world. On the very first start you play offline under your system
  user name.
* **Faster start-up** (measured on a Ryzen 5 3600 / RTX 4060 Ti, averages of 4–8 starts):

  | | Minecraft window | Main menu usable |
  |---|---|---|
  | Plain Minecraft 26.3 + the same mods | 8.5 s | 14.3 s |
  | Obsidian Client (Vulkan) | **0.8 s** (early window) | 8.5–9.2 s |

  Where the time comes from (each measured on its own):
  * **Early window (Vulkan):** a tiny Java agent (`obsidian-early.jar`) opens Minecraft's window with Minecraft's own
    loading screen and icon about 0.7 s after Java starts, before Fabric even runs. It calls the same `libSDL3.so`
    Minecraft uses (no LWJGL: two LWJGL copies sharing SDL crash), keeps the window responsive while the game loads,
    and Minecraft takes the very same window over (`WindowHandoffMixin`), so it never closes or moves. With the
    OpenGL backend the window opens from Fabric's preLaunch instead (~2.8 s). Turn it off with `"earlyWindow": false`.
  * **No artificial loading delays (≈ 1.6 s):** when loading is done, vanilla keeps the Mojang logo up for another
    second, fades it out over one more second and then fades the menu in. Obsidian Core shows the menu at once.
  * **Block shape caches on all CPU cores:** Minecraft precomputes collision/face data for all ~35,500 block states
    one by one on the main thread; Obsidian Core builds them in parallel right after bootstrap (≈ 0.2 s saved; small,
    within measurement noise), then lets Minecraft's own code (and FerriteCore/Lithium hooks) finish them as usual. A debug mode
    (`-Dobsidian.verifyBlockCaches=true`) rebuilds every cache the normal way and compares: 0 differences.
  * **Transformed-class cache (≈ 0.9 s to the menu, ≈ 0.7 s to Minecraft's own window):** every start, Fabric reads
    each game and mod class from its jar, checks jar signatures, strips server code, applies access wideners and then
    every mod's mixins: ~2 s of the main thread, with the same result every time. The agent saves the result
    (`<instance>/.obsidian/class-cache/`, ~60–75 MB) and Fabric loads classes from it on later starts. It is keyed on
    every jar, the `config/` folder, Java and itself, so changing mods or their settings rebuilds it (that start is
    ~0.3 s slower). Mixin still sets itself up for real at the first class, and classes whose contents depend on the
    start (Mixin's session-named members and generated classes, MixinExtras' generated refs) are never cached.
    `-Dobsidian.classCache=verify` transforms everything normally and compares: 12,997 classes identical, 0
    different (in a world, all mods). `-Dobsidian.classCache=off` disables it.
  * **Java 25 AOT class cache (≈ 1.2 s to the window):** recorded on the first start (that start is slower, about
    20 s) and built after the game closes. The cache's recorded method profiles are *not* replayed: that made this
    Java build crash in its JIT compiler about once in 20 starts.
* **Smooth while exploring** (Vulkan, 60 s flight over new terrain, render distance 32, Ryzen 5 3600 / RTX 4060 Ti):

  | | FPS | 1 % low | frames over 20 ms | chunks loaded |
  |---|---|---|---|---|
  | before | 1025–1096 | 124–134 | 19–27 | 1693–1794 |
  | now | 825–875 | 176–191 | 1–3 | 2406–2449 |

  ZGC instead of G1 (no 13 ms pauses; with at least 12 GB of memory, about 1 s slower start), C2ME, ScalableLux, Fast Noise
  and Structure Layout Optimizer, and thread pacing (Linux): terrain threads run at lower priority, on half of the cores,
  and leave one core to the render thread. Render distance is never changed. `"threadPacing": 0` turns the last part off.
  C2ME and ScalableLux are alpha versions: keep backups of worlds you care about.
* **Always Vulkan.** OpenGL is never used, also not after an unclean shutdown (Minecraft would reset the setting then).
  Without a working Vulkan driver Minecraft says so and closes. `"alwaysVulkan": false` gives Minecraft's own behaviour back.
* **VSync with a real FPS counter.** VSync is switched on once (true FIFO: the refresh rate of the monitor the game is on), and
  F3 shows the FPS that are really drawn. The counter shows the FPS the computer could draw without VSync, measured from
  each frame's processor and graphics time, converted to full clock speeds (NVIDIA; other cards show a lower bound).
  Compared with VSync really off: 1166 / 1150, 1722–1895 / 2500 and 2596–2725 / 3660. `"fpsCounter": false` hides it.
* **Fullbright:** toggled with B (changeable in Controls). Only lighting changes; Darkness and Blindness still work. Some
  servers forbid it.
* **Updates in the background, with a way back.** After the game closes, Fabric, the optimization mods and the player's own
  mods and resource packs are updated from Modrinth. New files are downloaded first and swapped in together; starting the game stops a running
  update. If Minecraft then doesn't reach its menu, the update is undone and those versions are skipped. Settings can undo
  the last one by hand or turn updates off.
* **Repair game** (Settings > Updates & backups, after a failed start, or `ObsidianClient --repair`): checks every game file,
  mod and resource pack against its checksum and downloads damaged ones again.
* **Polish** menus and settings when Minecraft's language is Polish. The native windows (download, crash) are English.
* **World backups:** before updates and once a day, changed worlds are copied to `<instance>/world-backups` (5 per world;
  instant and nearly free on btrfs). Restored under Settings > Updates & backups; the replaced world becomes a backup itself.
* The only windows Obsidian Client shows itself are a progress bar while files are downloaded (first start, updates)
  and an error message if the game crashes (with the reason, the report and *Start again*).

### Obsidian Core

Obsidian Client's own Fabric mod (source in [`mod/`](mod)), bundled with the app:

* faster start-up (see above): early window, parallel block shape caches, no loading-screen delays
* skips sign text further than 32 blocks away (unreadable anyway) and the side of a sign facing away from you
* draws ordinary block entities (chests, banners, heads, …) up to 48 instead of 64 blocks
* the main menu and the in-game account switcher
* "Obsidian Client" in the window title

Bundled: the [Poppins](https://github.com/google/fonts/tree/main/ofl/poppins) font (OFL) and [Lucide](https://lucide.dev) icons (ISC).

Settings: `config/obsidiancore.json` in the game folder.

## Build

Dependencies (Arch / CachyOS): `qt6-base qt6-svg libzip`

```sh
mkdir build && cd build
qmake6 .. && make
./ObsidianClient --install   # adds "Obsidian Client" to the app menu and the desktop
./ObsidianClient             # play
```

### Building Obsidian Core

The app embeds `resources/obsidian-core.jar`. After changing the mod:

```sh
cd mod
./gradlew build                 # needs Java 25+
./gradlew runClientGameTest     # optional: in-game tests (opens a Minecraft window; needs ../build/ObsidianClient)
cp build/libs/obsidian-core-*.jar ../resources/obsidian-core.jar
```

### Tests

```sh
mkdir build-tests && cd build-tests && qmake6 ../tests/tests.pro && make && QT_QPA_PLATFORM=offscreen ./tests
python3 tests/check_translations.py   # every menu text has a Polish translation
```

## Microsoft login setup (one time)

Microsoft login needs an Azure app ID that Microsoft has approved for the Minecraft API
([review form](https://aka.ms/mce-reviewappid)). Until then, offline accounts work for singleplayer and offline-mode
servers.

1. Register an app at https://portal.azure.com → *App registrations* (account type: *Personal Microsoft accounts
   only*), enable *Allow public client flows*, and submit the review form.
2. In Minecraft, click your name (top right of the main menu), then **App ID…**, paste the Application (client) ID and press **Save**
   (or `ObsidianClient --set-client-id <application id>`). Signing in before the ID is set opens this screen too.
3. Once Microsoft has approved the app: **Sign in with Microsoft** in the same screen, open the page, type the code.

## Command line

| Command | |
|---|---|
| `ObsidianClient` | start Minecraft 26.3 |
| `ObsidianClient --repair` | check all files, download damaged ones again, start |
| `ObsidianClient --install` | app menu + desktop shortcut |
| `ObsidianClient --set-client-id <id>` | Azure app ID for Microsoft login |
| `ObsidianClient --account list\|select\|add-offline\|remove\|session\|microsoft\|client-id\|set-client-id` | used by the in-game account switcher (JSON output; only `session` prints a token, to the game that asks) |
| `ObsidianClient --mods search\|icons\|installed\|install\|remove\|enable\|disable` | used by the Mods tab (JSON output) |
| `ObsidianClient --textures …`, `--settings …`, `--trash …` | used by the Textures tab, the settings and the gallery (JSON output) |
| `OBSIDIAN_TRACE=1` | print start-up timings |
| `OBSIDIAN_NO_AOT=1` | start without the AOT cache |

## Files

| What | Where |
|---|---|
| Game files (versions, libraries, assets, Java) | `~/.local/share/ObsidianClient/minecraft` |
| The game folder (worlds, mods, options, logs) | `~/.local/share/ObsidianClient/instances/obsidian` |
| Accounts (mode 600; `.bak` is a second copy, unreadable ones are kept as `.damaged-…`) | `~/.local/share/ObsidianClient/accounts.json` |
| Settings (memory, Java path, client ID) | `~/.config/ObsidianClient/settings.conf` |

## Source layout

| File | Purpose |
|------|---------|
| `src/main.cpp` | Command dispatch |
| `src/Game.*` | Starting the game: saved command line, AOT cache, background updates, download/error windows |
| `src/ModsCli.*` | `--mods` commands for the Mods tab |
| `src/ClientCli.*` | `--textures`, `--settings` and `--trash` commands |
| `src/ModUpdates.*` | Mod and Fabric updates that can be undone |
| `src/Worlds.*` | World backups |
| `src/Accounts.*` | `--account` commands for the in-game menu |
| `src/GameInstaller.*` | Version JSONs (`inheritsFrom`), libraries, natives, assets, Java runtime, command line |
| `src/Modrinth.*` | Optimization mods from Modrinth (with dependencies) and the Fabric meta API |
| `src/Instance.*` | The game folder and its mod list |
| `src/MicrosoftAuth.*` | Microsoft → Xbox → Minecraft authentication and refresh |
| `src/Http.*`, `src/Account.*`, `src/Settings.*`, `src/Common.*` | Networking, downloader, persistence |
| `mod/` | Obsidian Core (Fabric mod: mixins, main menu, account switcher, class cache agent, in-game tests) |

The earlier launcher with a full UI (library, mod browser, custom instances) is on the `launcher-ui` branch.

## License

MIT, see [LICENSE](LICENSE).
