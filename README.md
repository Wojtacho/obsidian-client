# Obsidian Client

Minecraft: Java Edition **26.3**, optimized, with no launcher. Open Obsidian Client and Minecraft starts.
Linux, C++17 / Qt 6 plus a Fabric mod.

Obsidian Client runs Minecraft 26.3 on Fabric with performance mods (Sodium, Lithium, FerriteCore, ImmediatelyFast,
Entity Culling, Dynamic FPS, Krypton, BadOptimizations, Mod Menu) and its own mod, **Obsidian Core**. Game files are
downloaded from Mojang's servers on your PC; nothing from Mojang is changed on disk or redistributed. All
modifications happen inside the game while it runs, the way every Fabric mod works. There are no cheating features.
You need to own Minecraft: Java Edition to play online.

> Obsidian Client is not an official Minecraft product and is not approved by or associated with Mojang or Microsoft.

## How it works

* **No launcher window.** Running `ObsidianClient` starts Minecraft straight away. The finished Java command line is
  saved after the first start, so normal starts make no network requests and do no file checks.
* **Accounts are chosen in Minecraft's main menu.** Obsidian Core adds an **Account** button (top left of the title
  screen): pick a saved account, add an offline username, or sign in with Microsoft. Switching accounts restarts the
  game (a few seconds). On the very first start you play offline under your system user name.
* **Faster start-up** (measured on a Ryzen 5 3600 / RTX 4060 Ti, averages of 4–8 starts):

  | | Minecraft window | Main menu usable |
  |---|---|---|
  | Plain Minecraft 26.3 + the same mods | 8.5 s | 14.3 s |
  | Obsidian Client (Vulkan) | **0.8 s** (early window) | 9.2 s |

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
  * **Java 25 AOT class cache (≈ 1.2 s to the window):** recorded on the first start (that start is slower, about
    20 s) and built after the game closes. The cache's recorded method profiles are *not* replayed: that made this
    Java build crash in its JIT compiler about once in 20 starts.
* **Updates in the background.** After the game closes, Fabric and the optimization mods are updated from Modrinth;
  the updates apply on the next start.
* The only windows Obsidian Client shows itself are a progress bar while files are downloaded (first start, updates)
  and an error message if the game crashes.

### Obsidian Core

Obsidian Client's own Fabric mod (source in [`mod/`](mod)), bundled with the app:

* faster start-up (see above): early window, parallel block shape caches, no loading-screen delays
* skips sign text further than 32 blocks away (unreadable anyway) and the side of a sign facing away from you
* draws ordinary block entities (chests, banners, heads, …) up to 48 instead of 64 blocks
* the **Account** menu on the title screen
* "Obsidian Client" in the window title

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

## Microsoft login setup (one time)

Microsoft login needs an Azure app ID that Microsoft has approved for the Minecraft API
([review form](https://aka.ms/mce-reviewappid)). Until then, offline accounts work for singleplayer and offline-mode
servers.

1. Register an app at https://portal.azure.com → *App registrations* (account type: *Personal Microsoft accounts
   only*), enable *Allow public client flows*, and submit the review form.
2. Once approved: `ObsidianClient --set-client-id <application id>`
3. In Minecraft: **Account → Sign in with Microsoft**, open the page, type the code.

## Command line

| Command | |
|---|---|
| `ObsidianClient` | start Minecraft 26.3 |
| `ObsidianClient --install` | app menu + desktop shortcut |
| `ObsidianClient --set-client-id <id>` | Azure app ID for Microsoft login |
| `ObsidianClient --account list\|select\|add-offline\|remove\|microsoft` | used by the in-game Account menu (JSON output, never prints tokens) |
| `OBSIDIAN_TRACE=1` | print start-up timings |
| `OBSIDIAN_NO_AOT=1` | start without the AOT cache |

## Files

| What | Where |
|---|---|
| Game files (versions, libraries, assets, Java) | `~/.local/share/ObsidianClient/minecraft` |
| The game folder (worlds, mods, options, logs) | `~/.local/share/ObsidianClient/instances/obsidian` |
| Accounts (mode 600) | `~/.local/share/ObsidianClient/accounts.json` |
| Settings (memory, Java path, client ID) | `~/.config/ObsidianClient/settings.conf` |

## Source layout

| File | Purpose |
|------|---------|
| `src/main.cpp` | Command dispatch |
| `src/Game.*` | Starting the game: saved command line, AOT cache, restarts, background updates, download/error windows |
| `src/Accounts.*` | `--account` commands for the in-game menu |
| `src/GameInstaller.*` | Version JSONs (`inheritsFrom`), libraries, natives, assets, Java runtime, command line |
| `src/Modrinth.*` | Optimization mods from Modrinth (with dependencies) and the Fabric meta API |
| `src/Instance.*` | The game folder and its mod list |
| `src/MicrosoftAuth.*` | Microsoft → Xbox → Minecraft authentication and refresh |
| `src/Http.*`, `src/Account.*`, `src/Settings.*`, `src/Common.*` | Networking, downloader, persistence |
| `mod/` | Obsidian Core (Fabric mod: mixins, account menu, in-game tests) |

The earlier launcher with a full UI (library, mod browser, custom instances) is on the `launcher-ui` branch.

## License

MIT, see [LICENSE](LICENSE).
