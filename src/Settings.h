#pragma once

#include <QString>

struct LauncherSettings {
    QString gameDir;        // shared files: versions, libraries, assets, Java runtimes
    QString javaPath;       // empty = download Mojang's Java runtime automatically
    int memoryMb = 4096;        // what the game gets
    int memoryChoice = 0;       // MB the player chose, 0 = follow the computer's memory
    bool autoUpdate = true;     // update mods and Fabric after the game closes
    int worldBackups = 5;       // backups kept per world, 0 = off
    QString extraJvmArgs;
    QString clientId;       // Azure application (client) ID for Microsoft login

    static QString defaultGameDir();
    static QString instancesDir();
    static int defaultMemoryMb();
    static int totalMemoryMb();
    void load();
    void save() const;
};
