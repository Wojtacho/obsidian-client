#pragma once

#include "Instance.h"

#include <atomic>

// World backups: <instance>/world-backups/<world folder>/<yyyy-MM-dd_HH-mm-ss>/, plain copies (instant and
// nearly free on btrfs). Restored in the game's settings (BackupScreen). Blocking; only while the game is closed.
namespace Worlds {
// Backs up worlds that changed since their newest backup. Without force, at most once a day per world.
// Keeps the newest `keep` backups of each world. False when a world could not be backed up (or cancelled).
bool backUp(const Instance& inst, int keep, bool force, QString& err, const std::atomic_bool* cancel);
}
