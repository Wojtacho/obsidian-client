#include "Settings.h"

#include <QSettings>
#include <QStandardPaths>

QString LauncherSettings::defaultGameDir()
{
    return QStandardPaths::writableLocation(QStandardPaths::AppDataLocation) + "/minecraft";
}

void LauncherSettings::load()
{
    QSettings s(QSettings::IniFormat, QSettings::UserScope, "ObsidianClient", "settings");
    gameDir = s.value("gameDir", defaultGameDir()).toString();
    javaPath = s.value("javaPath").toString();
    memoryMb = s.value("memoryMb", 4096).toInt();
    extraJvmArgs = s.value("extraJvmArgs").toString();
    clientId = s.value("clientId").toString();
    showReleases = s.value("showReleases", true).toBool();
    showSnapshots = s.value("showSnapshots", false).toBool();
    showOld = s.value("showOld", false).toBool();
    showInstalled = s.value("showInstalled", true).toBool();
    lastVersion = s.value("lastVersion").toString();
}

void LauncherSettings::save() const
{
    QSettings s(QSettings::IniFormat, QSettings::UserScope, "ObsidianClient", "settings");
    s.setValue("gameDir", gameDir);
    s.setValue("javaPath", javaPath);
    s.setValue("memoryMb", memoryMb);
    s.setValue("extraJvmArgs", extraJvmArgs);
    s.setValue("clientId", clientId);
    s.setValue("showReleases", showReleases);
    s.setValue("showSnapshots", showSnapshots);
    s.setValue("showOld", showOld);
    s.setValue("showInstalled", showInstalled);
    s.setValue("lastVersion", lastVersion);
}
