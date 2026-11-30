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
static int defaultMemoryMb()
{
    QFile f("/proc/meminfo");
    if (f.open(QIODevice::ReadOnly)) {
        const QList<QByteArray> w = f.readLine().simplified().split(' '); // "MemTotal: <n> kB"
        if (w.size() > 1 && w[1].toLongLong() > 12LL * 1024 * 1024)
            return 6144;
    }
    return 4096;
}

void LauncherSettings::load()
{
    QSettings s(QSettings::IniFormat, QSettings::UserScope, "ObsidianClient", "settings");
    gameDir = s.value("gameDir", defaultGameDir()).toString();
    javaPath = s.value("javaPath").toString();
    memoryMb = s.value("memoryMb", 4096).toInt();
    if (memoryMb == 4096) // the old default, or never chosen: follow the computer's memory
        memoryMb = defaultMemoryMb();
    extraJvmArgs = s.value("extraJvmArgs").toString();
    clientId = s.value("clientId").toString();
}

void LauncherSettings::save() const
{
    QSettings s(QSettings::IniFormat, QSettings::UserScope, "ObsidianClient", "settings");
    s.setValue("gameDir", gameDir);
    s.setValue("javaPath", javaPath);
    s.setValue("memoryMb", memoryMb);
    s.setValue("extraJvmArgs", extraJvmArgs);
    s.setValue("clientId", clientId);
}
