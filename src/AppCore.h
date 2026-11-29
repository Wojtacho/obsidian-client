#pragma once

#include "Account.h"
#include "GameInstaller.h"
#include "Instance.h"
#include "Modrinth.h"
#include "Settings.h"

#include <QHash>
#include <QObject>
#include <QSet>
#include <atomic>

class GameSession;

// Shared application state and long-running operations. Lives on the GUI thread.
class AppCore : public QObject {
    Q_OBJECT
public:
    explicit AppCore(QObject* parent = nullptr);
    ~AppCore() override;

    LauncherSettings settings;
    AccountStore accounts;
    InstanceManager instances;
    QList<VersionEntry> versions;             // Mojang manifest, newest first
    QSet<QString> fabricVersions;             // Minecraft versions Fabric supports
    QHash<QString, Modrinth::Project> obsidianModInfo; // slug -> Modrinth info

    const Account* currentAccount() const;
    void saveAccounts();
    void saveSettings() { settings.save(); }

    // Instances
    Instance* instance(const QString& id) { return instances.find(id); }
    QString createInstance(const QString& name, const QString& mcVersion, const QString& loader);
    bool deleteInstance(const QString& id, QString& err);
    void renameInstance(const QString& id, const QString& name);

    // Mods
    void installMod(const QString& instanceId, const Modrinth::Project& project);
    bool isInstalling(const QString& instanceId, const QString& projectId) const;
    bool hasProject(const QString& instanceId, const QString& projectId);
    void removeMod(const QString& instanceId, const ModFile& mod);
    void setModEnabled(const QString& instanceId, const ModFile& mod, bool enabled);
    int addModFiles(const QString& instanceId, const QStringList& paths);

    // Launching
    void play(const QString& instanceId);
    void stop(const QString& instanceId);
    void cancelTask();
    bool isPreparing(const QString& id) const { return m_taskInstance == id; }
    bool busy() const { return !m_taskInstance.isEmpty(); }
    bool isRunning(const QString& id) const;
    QString taskInstance() const { return m_taskInstance; }
    QString taskStage() const { return m_taskStage; }
    int taskDone() const { return m_taskDone; }
    int taskTotal() const { return m_taskTotal; }
    GameSession* session(const QString& id) const { return m_sessions.value(id); }
    int runningCount() const;

signals:
    void accountsChanged();
    void instancesChanged();
    void modsChanged(const QString& instanceId);
    void versionsLoaded();
    void obsidianInfoLoaded();
    void taskChanged();
    void sessionsChanged();
    void sessionLine(const QString& instanceId, const QString& line);
    void needAccount();
    void error(const QString& title, const QString& text);
    void notice(const QString& text);

private:
    void loadRemoteData();
    void setTask(const QString& id, const QString& stage, int done, int total);
    void startSession(const QString& id, const LaunchCommand& cmd, const QString& token);
    GameSession* freshSession(const QString& id);
    void logTo(const QString& id, const QString& text);

    QHash<QString, GameSession*> m_sessions;
    QSet<QString> m_installing; // "instance|project"
    QSet<QString> m_stopping;   // instances the user asked to stop
    QString m_taskInstance, m_taskStage;
    int m_taskDone = 0, m_taskTotal = 0;
    std::atomic_bool m_cancel{false};
};
