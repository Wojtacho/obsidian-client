#pragma once

// Modrinth API + Fabric meta API. Blocking: call from background threads only.

#include "Instance.h"

#include <QString>
#include <QStringList>
#include <atomic>
#include <functional>

namespace Modrinth {

struct Project {
    QString id, slug, title, author, description, iconUrl;
    qint64 downloads = 0;
    qint64 follows = 0;
    QStringList categories;
};

struct VersionFile {
    QString versionId, projectId, versionNumber, filename, url, sha1;
    qint64 size = -1;
    struct Dep {
        QString projectId, versionId; // either can be empty
    };
    QList<Dep> required, incompatible;
    QStringList gameVersions, loaders;

    QStringList requiredIds() const;
};

enum class Sort { Relevance, Downloads, Follows, Newest, Updated };

bool search(const QString& query, const QString& mcVersion, Sort sort, int offset,
            QList<Project>& out, int& totalHits, QString& err, bool resourcePacks = false);
bool projects(const QStringList& idsOrSlugs, QList<Project>& out, QString& err);

// Newest compatible Fabric build of a project. Returns false (err set) when there is none.
bool latestVersion(const QString& projectIdOrSlug, const QString& mcVersion, VersionFile& out,
                   QString& err, bool* noneCompatible = nullptr, bool resourcePack = false);
bool versions(const QStringList& ids, QList<VersionFile>& out, QString& err);

// The version a dependency asks for: the pinned one when it fits this Minecraft version, else the newest.
bool dependency(const VersionFile::Dep& dep, const QString& mcVersion, VersionFile& out, QString& err);

// Mods that inst has (and has enabled) or that are in the plan, but don't work with something in the plan.
// "" when there are none.
QString conflict(const Instance& inst, const QList<VersionFile>& plan, bool askInstalled);

using LogFn = std::function<void(const QString&)>;

// Installs (or updates) a project and its required dependencies into inst's mods folder.
// inst.mods is updated; the caller persists it.
bool install(Instance& inst, const QString& projectIdOrSlug, bool managed, const LogFn& log, QString& err,
             const std::atomic_bool* cancel = nullptr);

// Downloads tracked mods and resource packs again whose file does not match Modrinth's checksum.
// Files that are gone stay gone: the player removed them.
bool repair(const Instance& inst, const std::function<void(int, int)>& progress, QString& err, const std::atomic_bool* cancel);

// Brings the Obsidian optimization mod set up to date. Network failures are non-fatal
// when a previous version is already installed.
bool syncObsidianMods(Instance& inst, const LogFn& log, QString& err, const std::atomic_bool* cancel);
}

namespace Fabric {
QStringList gameVersions(bool stableOnly, QString& err);  // Minecraft versions Fabric supports
// Makes sure the Fabric profile json for inst exists in <root>/versions. Fills loaderVersion and versionId.
bool ensureProfile(const QString& root, Instance& inst, bool updateLoader, QString& versionId, QString& err);
}
