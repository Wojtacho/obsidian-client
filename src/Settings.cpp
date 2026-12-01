#include "Settings.h"

#include <QFile>
#include <QSettings>
#include <QStandardPaths>

QString LauncherSettings::defaultGameDir()
{
    return QStandardPaths::writableLocation(QStandardPaths::AppDataLocation) + "/minecraft";
}

QString LauncherSettings::instancesDir()
{
    return QStandardPaths::writableLocation(QStandardPaths::AppDataLocation) + "/instances";
}

// 6 GB lets the low-pause garbage collector work without running out; only with enough memory to spare.
int LauncherSettings::defaultMemoryMb()
{
    return totalMemoryMb() > 12 * 1024 ? 6144 : 4096;
}

int LauncherSettings::totalMemoryMb()
{
    QFile f("/proc/meminfo");
    if (f.open(QIODevice::ReadOnly)) {
        const QList<QByteArray> w = f.readLine().simplified().split(' '); // "MemTotal: <n> kB"
        if (w.size() > 1)
            return int(w[1].toLongLong() / 1024);
    }
    return 0;
}

void LauncherSettings::load()
{
    QSettings s(QSettings::IniFormat, QSettings::UserScope, "ObsidianClient", "settings");
    gameDir = s.value("gameDir", defaultGameDir()).toString();
    javaPath = s.value("javaPath").toString();
    if (s.contains("memory")) {
        memoryChoice = s.value("memory").toInt();
    } else { // before "memory" existed, the defaults were written without anyone choosing them
        const int old = s.value("memoryMb", 4096).toInt();
        memoryChoice = old == 4096 || old == defaultMemoryMb() ? 0 : old;
    }
    memoryMb = memoryChoice > 0 ? memoryChoice : defaultMemoryMb();
    autoUpdate = s.value("autoUpdate", true).toBool();
    worldBackups = qBound(0, s.value("worldBackups", 5).toInt(), 50);
    extraJvmArgs = s.value("extraJvmArgs").toString();
    clientId = s.value("clientId").toString();
}

void LauncherSettings::save() const
{
    QSettings s(QSettings::IniFormat, QSettings::UserScope, "ObsidianClient", "settings");
    s.setValue("gameDir", gameDir);
    s.setValue("javaPath", javaPath);
    s.setValue("memory", memoryChoice);
    s.remove("memoryMb");
    s.setValue("autoUpdate", autoUpdate);
    s.setValue("worldBackups", worldBackups);
    s.setValue("extraJvmArgs", extraJvmArgs);
    s.setValue("clientId", clientId);
}
