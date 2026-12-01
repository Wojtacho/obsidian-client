#pragma once

#include "Account.h"

#include <QDateTime>
#include <QHash>
#include <QJsonObject>
#include <QList>
#include <QString>
#include <QStringList>
#include <atomic>
#include <functional>

struct DownloadTask;

struct VersionEntry {
    QString id;
    QString type;          // release, snapshot, old_beta, old_alpha, or whatever a local json says
    QString url;           // empty for locally installed (e.g. modded) versions
    QString sha1;
    QDateTime releaseTime;
    bool installed = false;
};

struct LaunchRequest {
    QString versionId;
    QString rootDir;       // shared files: versions, libraries, assets, Java runtimes
    QString gameDir;       // the instance folder (saves, mods, options.txt)
    QString javaPath;      // empty = automatic
    int memoryMb = 4096;
    QString extraJvmArgs;
    bool verify = false;   // check every file's checksum (repair)
    Account account;
    QHash<QString, VersionEntry> manifest; // remote versions by id
};

struct LaunchCommand {
    QString program;
    QStringList args;
    QString workDir;
};

class GameInstaller {
public:
    using LogFn = std::function<void(const QString&)>;
    using ProgressFn = std::function<void(const QString& stage, int done, int total)>;

    GameInstaller(LaunchRequest req, LogFn log, ProgressFn progress, const std::atomic_bool* cancel);

    // Downloads everything the version needs and builds the java command line.
    bool prepare(LaunchCommand& out, QString& err);

    static QList<VersionEntry> fetchManifest(QString& err);
    static QList<VersionEntry> scanInstalled(const QString& gameDir);

private:
    bool resolveVersion(const QString& id, QJsonObject& out, QString& err, int depth = 0);
    bool ensureJava(const QJsonObject& v, QString& java, QString& err);
    bool installAssets(const QJsonObject& v, QString& indexName, QString& gameAssets, QString& err);
    bool download(const QString& stage, const QList<DownloadTask>& tasks, QString& err);
    bool cancelled() const { return m_cancel && m_cancel->load(); }

    QString versionsDir() const { return m_root + "/versions"; }
    QString librariesDir() const { return m_root + "/libraries"; }
    QString assetsDir() const { return m_root + "/assets"; }

    LaunchRequest m_req;
    QString m_root;
    LogFn m_log;
    ProgressFn m_progress;
    const std::atomic_bool* m_cancel;
};
