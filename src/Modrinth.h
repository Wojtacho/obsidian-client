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
    QStringList requiredDeps; // project ids
};

enum class Sort { Relevance, Downloads, Follows, Newest, Updated };

bool search(const QString& query, const QString& mcVersion, Sort sort, int offset,
            QList<Project>& out, int& totalHits, QString& err);
bool projects(const QStringList& idsOrSlugs, QList<Project>& out, QString& err);

// Newest compatible Fabric build of a project. Returns false (err set) when there is none.
bool latestVersion(const QString& projectIdOrSlug, const QString& mcVersion, VersionFile& out,
                   QString& err, bool* noneCompatible = nullptr);

using LogFn = std::function<void(const QString&)>;

// Installs (or updates) a project and its required dependencies into inst's mods folder.
// inst.mods is updated; the caller persists it.
bool install(Instance& inst, const QString& projectIdOrSlug, bool managed, const LogFn& log, QString& err,
             const std::atomic_bool* cancel = nullptr);

// Brings the Obsidian optimization mod set up to date. Network failures are non-fatal
// when a previous version is already installed.
bool syncObsidianMods(Instance& inst, const LogFn& log, QString& err, const std::atomic_bool* cancel);
}

namespace Fabric {
QStringList gameVersions(bool stableOnly, QString& err);  // Minecraft versions Fabric supports
// Makes sure the Fabric profile json for inst exists in <root>/versions. Fills loaderVersion and versionId.
bool ensureProfile(const QString& root, Instance& inst, bool updateLoader, QString& versionId, QString& err);
}
