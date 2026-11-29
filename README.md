# Obsidian Client

A free, open-source Minecraft: Java Edition launcher for Linux, written in C++17 / Qt 6.

Obsidian Client signs you in with your Microsoft account, downloads the official game files from Mojang's servers,
and launches the game. Planned: a one-click optimized mode that installs Fabric with performance mods
(Sodium, Lithium, …) for better FPS. Obsidian Client does not modify or redistribute Minecraft game files and
contains no cheating features. You need to own Minecraft: Java Edition to play online.

> Obsidian Client is not an official Minecraft product and is not approved by or associated with Mojang or Microsoft.

* **Window**: Play tab (account, version, log, Play button) and Settings tab
* **Version picker**: every version from Mojang's manifest (releases, snapshots, old beta/alpha), plus locally installed/modded versions (Fabric, Quilt, Forge, NeoForge profiles that use `inheritsFrom`)
* **Username changer**: offline accounts can be renamed instantly; Microsoft accounts can change their real Minecraft name (with checks and confirmation)
* **Microsoft accounts**: device-code login → Xbox Live → XSTS → Minecraft, with automatic token refresh
* Downloads the right **Java runtime** per version from Mojang (Java 8 / 17 / 21 …) automatically, or you can pick your own
* Parallel, checksum-verified downloads of libraries, assets and the client jar; works offline once a version is installed

## Build

Dependencies (Arch/CachyOS): `qt6-base libzip`

```sh
mkdir -p build && cd build
qmake6 ..
make -j$(nproc)
./ObsidianClient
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

## Modded versions

Run the Fabric / Forge / NeoForge installer with **Install client** and point it at the launcher's game directory
(Settings → Game directory, default `~/.local/share/ObsidianClient/minecraft`). The launcher creates
`launcher_profiles.json` there so the installers accept the folder. Click **Refresh** and tick *Installed / modded*.

## Files

| Path | Contents |
|------|----------|
| `~/.config/ObsidianClient/settings.ini` | Settings |
| `~/.local/share/ObsidianClient/accounts.json` | Accounts and tokens (mode 600) |
| `~/.local/share/ObsidianClient/minecraft/` | Game directory: versions, libraries, assets, Java runtimes, saves |

## Source layout

| File | Purpose |
|------|---------|
| `src/MainWindow.*` | Main window, accounts / versions / settings UI, starts the game process |
| `src/MsLoginDialog.*` | Microsoft device-code login dialog |
| `src/MicrosoftAuth.*` | Microsoft → Xbox → Minecraft authentication, token refresh, name change |
| `src/GameInstaller.*` | Version manifest, version JSON resolution (`inheritsFrom`), libraries, natives, assets, Java runtime, command line |
| `src/Http.*` | Blocking HTTP helpers and the parallel downloader |
| `src/Account.*`, `src/Settings.*` | Persistence |

## License

MIT, see [LICENSE](LICENSE).
