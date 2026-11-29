# Obsidian Client

A free, open-source Minecraft: Java Edition launcher for Linux, written in C++17 / Qt 6.

Obsidian Client signs you in with your Microsoft account, downloads the official game files from Mojang's servers,
and launches the game. Its one-click optimized mode installs Fabric with performance mods
(Sodium, Lithium, …) for better FPS. Obsidian Client does not modify or redistribute Minecraft game files and
contains no cheating features. You need to own Minecraft: Java Edition to play online.

> Obsidian Client is not an official Minecraft product and is not approved by or associated with Mojang or Microsoft.

### Features

* **Clean, full-window design**: custom title bar with built-in navigation and window buttons, a full-bleed launch
  screen and large instance cards. Instance art is generated pixel-art scenery (no game assets are bundled) and is
  replaced by your newest in-game screenshot once you have one.
* **Obsidian 26.3**: a one-click, optimized Minecraft 26.3 instance on Fabric with Sodium, Lithium, FerriteCore,
  ImmediatelyFast, Entity Culling, Dynamic FPS, Krypton, BadOptimizations and Mod Menu. Mods are downloaded from
  Modrinth and kept up to date automatically every time you press Play.
* **Obsidian Core**: Obsidian Client's own Fabric mod (source in [`mod/`](mod)), bundled with the launcher and
  installed into Obsidian 26.3. It skips sign text too far away to read (32 blocks), skips the side of a sign that
  faces away from you, draws ordinary block entities (chests, banners, heads, …) up to 48 instead of 64 blocks, and
  shows "Obsidian Client" in the window title. Settings live in `config/obsidiancore.json`.
* **Desktop shortcuts that start the game directly**: *Create desktop shortcut* in an instance's ⋯ menu (or
  `ObsidianClient --create-shortcut <instance>`) adds a launcher-free shortcut. Clicking it shows a loading window
  within ~0.1 s and starts Java from the saved command line (no network, no file checks); the window disappears as
  soon as Minecraft opens its own. The first start also records a Java AOT cache (that start is slower, about 20 s);
  afterwards Minecraft's window appears about 20% sooner (8.7 s → 6.7 s on the test machine).
* **Custom instances**: any Minecraft version (releases or snapshots), Vanilla or Fabric, each with its own worlds,
  settings and only the mods you choose.
* **Browse mods**: search Modrinth from inside the launcher; required dependencies are installed automatically and
  only builds compatible with the instance's version are shown.
* **Mod management**: see every mod with its icon and version, enable/disable with a toggle, remove, add .jar files
  from disk or by drag-and-drop.
* **Accounts**: Microsoft login (device code → Xbox Live → Minecraft, auto refresh), offline accounts, username
  changer (offline rename or real Minecraft name change).
* **Live logs**, playtime tracking, automatic Java runtime per version (Java 8 / 17 / 21 / 25 …).

## Build

Dependencies (Arch/CachyOS): `qt6-base qt6-svg libzip` (plus `qt6-imageformats` for WebP mod icons)

```sh
mkdir -p build && cd build
qmake6 ..
make -j$(nproc)
./ObsidianClient
```

### Building Obsidian Core

The launcher embeds `resources/obsidian-core.jar`. After changing the mod:

```sh
cd mod
./gradlew build                 # needs Java 25+
./gradlew runClientGameTest     # optional: in-game tests (opens a Minecraft window)
cp build/libs/obsidian-core-*.jar ../resources/obsidian-core.jar
```

## Microsoft login setup (one time)

Microsoft requires every launcher to use its **own** Azure app registration:

1. Go to <https://portal.azure.com> → **Microsoft Entra ID** → **App registrations** → **New registration**.
   * Name: anything (e.g. `Obsidian Client`)
   * Supported account types: **Personal Microsoft accounts only**
   * Redirect URI: leave empty
2. Open the app → **Authentication** → set **Allow public client flows** to **Yes** → Save.
3. Copy the **Application (client) ID** and paste it into the launcher under **Settings → Azure client ID**.
4. New app IDs must be approved by Mojang/Microsoft before they can use the Minecraft API.
   Submit the form at <https://aka.ms/mce-reviewappid>. Until it is approved, signing in to Microsoft
   works but the Minecraft step fails with HTTP 403 ("Invalid app registration").

Then click **Add Microsoft…**. A code is shown and copied to your clipboard; enter it on the page that opens.

## Offline accounts

**Add offline…** creates a local account for singleplayer and offline-mode/LAN servers. The UUID is derived
from the name the same way vanilla servers do it, so renaming an offline account gives you a new player identity
(new inventory) in existing worlds.

## Instances

Every instance is a folder in `~/.local/share/ObsidianClient/instances/<name>/` that acts as its own `.minecraft`
(saves, mods, options, screenshots). Game versions, libraries, assets and Java runtimes are shared between instances
so nothing is downloaded twice.

## Files

| Path | Contents |
|------|----------|
| `~/.config/ObsidianClient/settings.ini` | Settings |
| `~/.local/share/ObsidianClient/accounts.json` | Accounts and tokens (mode 600) |
| `~/.local/share/ObsidianClient/instances/` | One folder per instance (worlds, mods, settings) |
| `~/.local/share/ObsidianClient/minecraft/` | Shared files: versions, libraries, assets, Java runtimes |

## Source layout

| File | Purpose |
|------|---------|
| `src/MainWindow.*` | Frameless window: art backdrop, title bar with navigation and window buttons, toasts |
| `src/HomeLibrary.cpp` | Home launch screen (selected instance + card row) and Library grid |
| `src/QuickPlay.*` | `--play` mode for desktop shortcuts: instant loading window, saved command line, AOT cache |
| `mod/` | Obsidian Core Fabric mod (mixins, config, in-game tests) |
| `src/Art.*` | Generated pixel-art backgrounds, screenshot art, cover scaling |
| `src/InstancePage.cpp` | Instance page: mods list, toggles, drag-and-drop, live logs |
| `src/BrowseSettings.cpp` | Modrinth browser and Settings page |
| `src/Dialogs.cpp`, `src/MsLoginDialog.*` | Accounts, new instance and Microsoft login dialogs |
| `src/AppCore.*` | App state, launch pipeline (auth → Fabric → mods → game files → Java) |
| `src/Modrinth.*` | Modrinth API (search, versions, dependency-aware install) and Fabric meta API |
| `src/Instance.*` | Instances on disk, reading mod metadata/icons from jars |
| `src/GameInstaller.*` | Version JSONs (`inheritsFrom`), libraries, natives, assets, Java runtime, command line |
| `src/GameSession.*` | Running game process and readable log |
| `src/MicrosoftAuth.*` | Microsoft → Xbox → Minecraft authentication, refresh, name change |
| `src/Theme.*`, `src/Widgets.*` | Obsidian theme, icons, flow layout, toggle switch, image cache |
| `src/Http.*`, `src/Account.*`, `src/Settings.*` | Networking, downloader, persistence |

## License

MIT, see [LICENSE](LICENSE).
