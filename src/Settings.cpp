#include "Settings.h"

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

void LauncherSettings::load()
{
    QSettings s(QSettings::IniFormat, QSettings::UserScope, "ObsidianClient", "settings");
    gameDir = s.value("gameDir", defaultGameDir()).toString();
    javaPath = s.value("javaPath").toString();
    memoryMb = s.value("memoryMb", 4096).toInt();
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
