#pragma once

#include <QString>

struct LauncherSettings {
    QString gameDir;
    QString javaPath;       // empty = download Mojang's Java runtime automatically
    int memoryMb = 4096;
    QString extraJvmArgs;
    QString clientId;       // Azure application (client) ID for Microsoft login
    bool showReleases = true;
    bool showSnapshots = false;
    bool showOld = false;
    bool showInstalled = true;
    QString lastVersion;

    static QString defaultGameDir();
    void load();
    void save() const;
};
