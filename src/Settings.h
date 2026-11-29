#pragma once

#include <QString>

struct LauncherSettings {
    QString gameDir;        // shared files: versions, libraries, assets, Java runtimes
    QString javaPath;       // empty = download Mojang's Java runtime automatically
    int memoryMb = 4096;
    QString extraJvmArgs;
    QString clientId;       // Azure application (client) ID for Microsoft login

    static QString defaultGameDir();
    static QString instancesDir();
    void load();
    void save() const;
};
