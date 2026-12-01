#pragma once

#include "Instance.h"
#include "Settings.h"

#include <atomic>

// Mod and Fabric updates that can be undone. New files are downloaded next to the mods folder first and then
// swapped in together; the replaced ones are kept until the next update. If Minecraft does not reach its menu
// after an update, the update is undone and not offered again.
namespace ModUpdates {

// Updates inst's mods (the optimization set and the player's own) and Fabric. Only while the game is closed,
// off the GUI thread. Worlds are backed up first. Returns false (err set) when nothing was changed.
bool run(Instance& inst, const LauncherSettings& settings, QString& err, const std::atomic_bool* cancel);

// Replaces a resource pack's file name in options.txt, so a pack in use stays in use.
bool renamePackInOptions(const QString& optionsFile, const QString& from, const QString& to);

// Undoes the last update and saves inst. `changed` lists what was put back (for the player).
bool undo(Instance& inst, QStringList& changed, QString& err);

bool interrupted(const Instance& inst);   // stopped while swapping files: undo before starting
bool untested(const Instance& inst);      // Minecraft has not reached its menu since the last update
void confirm(const Instance& inst);       // it has

// What the settings screen shows: {"time", "mods": [...], "untested"}; empty when there is nothing to undo.
QJsonObject info(const Instance& inst);

// The settings screen can ask for an undo; the files are in use then, so it happens at the next start.
QString undoRequestFile(const Instance& inst);
}
