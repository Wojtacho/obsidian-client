#pragma once

#include "Account.h"
#include "GameInstaller.h"
#include "Instance.h"
#include "Settings.h"

#include <QPixmap>
#include <QString>

// Obsidian Client has no launcher window: running it starts Minecraft 26.3 directly.
//
// The finished java command line is saved in the instance folder (with the account
// fields as placeholders), so normal starts do no network requests and no file checks.
// A window is shown only while files are downloaded (first start, updates) or when
// something goes wrong. Accounts are chosen inside Minecraft's main menu (Obsidian Core),
// which calls `ObsidianClient --account ...` (see Accounts.h).
namespace Game {

int run();

// The instance this app plays (always the managed Obsidian 26.3 instance).
Instance obsidianInstance();

// Bundled Obsidian Core mod -> instance mods folder (keeps it disabled if the player disabled it).
bool ensureObsidianCore(Instance& inst, QString& err);

// Adds "Obsidian Client" to the app menu and the desktop.
bool installShortcut(QString& err, QString* desktopPath = nullptr);

QPixmap logo(int px);
}
