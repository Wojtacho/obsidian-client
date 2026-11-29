#pragma once

#include "Account.h"
#include "GameInstaller.h"
#include "Instance.h"
#include "Settings.h"

#include <QString>

// Starting the game straight from a desktop shortcut, without the launcher window.
//
// The launcher saves the finished java command line next to each instance after a
// successful launch. A shortcut runs `ObsidianClient --play <instance>`, which shows a
// small loading window at once, reuses that saved command (no network, no file checks)
// and hides as soon as Minecraft opens its own window.
namespace QuickPlay {

// Identifies everything that ends up in the command line; a mismatch means "prepare again".
QString fingerprint(const Instance& inst, const LauncherSettings& s, const Account& acc);

// The access token is never written to disk: it is stored as a placeholder.
void saveCommand(const Instance& inst, const LauncherSettings& s, const Account& acc, const LaunchCommand& cmd);
bool loadCommand(const Instance& inst, const LauncherSettings& s, const Account& acc, LaunchCommand& out,
                 qint64* expectedStartupMs = nullptr);
void saveStartupTime(const Instance& inst, qint64 ms);

// Java AOT cache (Java 25+): one "learning" start records which classes the game loads,
// then a cache is built after the game exits; later starts are ~20% faster.
enum class AotMode { None, Use, Record };
AotMode applyAot(const Instance& inst, LaunchCommand& cmd); // adds the JVM flags
bool buildAotCache(const Instance& inst, const LaunchCommand& cmd); // after a Record session; blocking

// Copies the bundled Obsidian Core mod into the managed instance (keeps it disabled if the user disabled it).
bool ensureObsidianCore(Instance& inst, QString& err);

// Desktop + application-menu shortcut that runs the instance directly.
bool createShortcut(const Instance& inst, QString& err, QString* desktopPath = nullptr);

// Entry point for `--play <instance>`. Returns the process exit code.
int run(const QString& instanceId);
}
