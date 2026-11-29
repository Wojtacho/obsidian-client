#include "Modrinth.h"
#include "Common.h"
#include "Http.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QSaveFile>
#include <QSet>

namespace {

const QString kApi = "https://api.modrinth.com/v2";
const QString kFabricMeta = "https://meta.fabricmc.net/v2";
// Modrinth asks API clients to identify themselves with a project and contact URL.
const QByteArray kUserAgent = "Wojtacho/obsidian-client/1.0 (github.com/Wojtacho/obsidian-client)";

using Query = QList<QPair<QString, QString>>;

HttpResponse apiGet(const QString& path, const Query& q = {})
{
    QByteArray url = (kApi + path).toUtf8();
    for (int i = 0; i < q.size(); ++i)
        url += (i ? '&' : '?') + QUrl::toPercentEncoding(q[i].first) + '=' + QUrl::toPercentEncoding(q[i].second);
    return Http::get(QUrl::fromEncoded(url), {{"User-Agent", kUserAgent}});
}

QJsonDocument parse(const QByteArray& body)
{
    // Changelogs sometimes contain raw control characters, which strict JSON rejects.
    QJsonParseError pe;
    QJsonDocument doc = QJsonDocument::fromJson(body, &pe);
    if (pe.error == QJsonParseError::NoError)
        return doc;
    QByteArray clean = body;
    for (char& c : clean)
        if (uchar(c) < 0x20)
            c = ' ';
    return QJsonDocument::fromJson(clean);
}

Modrinth::Project projectFromJson(const QJsonObject& o)
{
    Modrinth::Project p;
    p.id = o["project_id"].toString(o["id"].toString());
    p.slug = o["slug"].toString();
    p.title = o["title"].toString();
    p.author = o["author"].toString();
    p.description = o["description"].toString();
    p.iconUrl = o["icon_url"].toString();
    p.downloads = qint64(o["downloads"].toDouble());
    p.follows = qint64(o["follows"].toDouble(o["followers"].toDouble()));
    for (const auto& c : o["categories"].toArray())
        p.categories << c.toString();
    return p;
}

} // namespace

bool Modrinth::search(const QString& query, const QString& mcVersion, Sort sort, int offset,
                      QList<Project>& out, int& totalHits, QString& err)
{
    static const char* indexes[] = {"relevance", "downloads", "follows", "newest", "updated"};
    const Query q = {
        {"query", query},
        {"facets", QStringLiteral(R"([["project_type:mod"],["categories:fabric"],["versions:%1"]])").arg(mcVersion)},
        {"index", indexes[int(sort)]},
        {"offset", QString::number(offset)},
        {"limit", "20"},
    };
    HttpResponse r = apiGet("/search", q);
    if (!r.ok()) {
        err = "Modrinth search failed: " + r.errorText();
        return false;
    }
    const QJsonObject o = parse(r.body).object();
    totalHits = o["total_hits"].toInt();
    for (const auto& h : o["hits"].toArray())
        out << projectFromJson(h.toObject());
    return true;
}

bool Modrinth::projects(const QStringList& ids, QList<Project>& out, QString& err)
{
    const Query q = {{"ids", QString::fromUtf8(QJsonDocument(QJsonArray::fromStringList(ids)).toJson(QJsonDocument::Compact))}};
    HttpResponse r = apiGet("/projects", q);
    if (!r.ok()) {
        err = r.errorText();
        return false;
    }
    for (const auto& v : parse(r.body).array()) {
        const QJsonObject o = v.toObject();
        Project p = projectFromJson(o);
        p.id = o["id"].toString();
        out << p;
    }
    return true;
}

bool Modrinth::latestVersion(const QString& project, const QString& mcVersion, VersionFile& out, QString& err,
                             bool* noneCompatible)
{
    if (noneCompatible)
        *noneCompatible = false;
    const Query q = {{"loaders", R"(["fabric"])"}, {"game_versions", QStringLiteral(R"(["%1"])").arg(mcVersion)}};
    HttpResponse r = apiGet("/project/" + project + "/version", q);
    if (!r.ok()) {
        err = QStringLiteral("Could not query %1 on Modrinth: %2").arg(project, r.errorText());
        return false;
    }
    const QJsonArray versions = parse(r.body).array();
    // Prefer the newest release, then beta, then alpha (the list is newest first).
    QJsonObject pick;
    for (const char* type : {"release", "beta", "alpha"}) {
        for (const auto& v : versions)
            if (v.toObject()["version_type"].toString() == type) {
                pick = v.toObject();
                break;
            }
        if (!pick.isEmpty())
            break;
    }
    if (pick.isEmpty()) {
        err = QStringLiteral("%1 has no Fabric build for Minecraft %2").arg(project, mcVersion);
        if (noneCompatible)
            *noneCompatible = true;
        return false;
    }
    const QJsonArray files = pick["files"].toArray();
    QJsonObject file = files.isEmpty() ? QJsonObject() : files.first().toObject();
    for (const auto& f : files)
        if (f.toObject()["primary"].toBool())
            file = f.toObject();

    out.versionId = pick["id"].toString();
    out.projectId = pick["project_id"].toString();
    out.versionNumber = pick["version_number"].toString();
    out.filename = file["filename"].toString();
    out.url = file["url"].toString();
    out.sha1 = file["hashes"].toObject()["sha1"].toString();
    out.size = qint64(file["size"].toDouble(-1));
    out.requiredDeps.clear();
    for (const auto& d : pick["dependencies"].toArray()) {
        const QJsonObject dep = d.toObject();
        if (dep["dependency_type"].toString() == "required" && !dep["project_id"].toString().isEmpty())
            out.requiredDeps << dep["project_id"].toString();
    }
    if (out.url.isEmpty() || !out.filename.endsWith(".jar")) {
        err = project + ": version has no jar file";
        return false;
    }
    return true;
}

static bool installResolved(Instance& inst, const Modrinth::VersionFile& vf, bool managed, const Modrinth::LogFn& log,
                            QString& err, const std::atomic_bool* cancel, QSet<QString>& visited)
{
    if (visited.contains(vf.projectId))
        return true;
    visited.insert(vf.projectId);
    if (cancel && *cancel) {
        err = "Cancelled";
        return false;
    }

    const QString modsDir = inst.modsDir();
    QDir().mkpath(modsDir);
    TrackedMod tracked = inst.mods.value(vf.projectId);
    const bool wasDisabled = !tracked.file.isEmpty() && QFileInfo::exists(modsDir + "/" + tracked.file + ".disabled");
    const bool present = !tracked.file.isEmpty()
                         && (QFileInfo::exists(modsDir + "/" + tracked.file) || wasDisabled);

    if (!present || tracked.file != vf.filename) {
        const QString target = modsDir + "/" + vf.filename + (wasDisabled ? ".disabled" : "");
        if (log)
            log(QStringLiteral("Downloading %1 (%2)").arg(vf.filename, vf.versionNumber));
        QString dlErr;
        if (!Downloader::run({DownloadTask{vf.url, target, vf.sha1, vf.size}}, {}, dlErr, cancel)) {
            err = dlErr;
            return false;
        }
        if (present && tracked.file != vf.filename) { // remove the old version
            QFile::remove(modsDir + "/" + tracked.file);
            QFile::remove(modsDir + "/" + tracked.file + ".disabled");
        }
    }
    tracked.file = vf.filename;
    tracked.versionId = vf.versionId;
    tracked.managed = tracked.managed || managed;
    inst.mods.insert(vf.projectId, tracked);

    for (const QString& dep : vf.requiredDeps) {
        const TrackedMod d = inst.mods.value(dep);
        if (!d.file.isEmpty() && !managed
            && (QFileInfo::exists(modsDir + "/" + d.file) || QFileInfo::exists(modsDir + "/" + d.file + ".disabled")))
            continue; // already have it
        Modrinth::VersionFile dvf;
        if (!Modrinth::latestVersion(dep, inst.mcVersion, dvf, err))
            return false;
        if (!installResolved(inst, dvf, managed, log, err, cancel, visited))
            return false;
    }
    return true;
}

bool Modrinth::install(Instance& inst, const QString& project, bool managed, const LogFn& log, QString& err,
                       const std::atomic_bool* cancel)
{
    VersionFile vf;
    if (!latestVersion(project, inst.mcVersion, vf, err))
        return false;
    QSet<QString> visited;
    return installResolved(inst, vf, managed, log, err, cancel, visited);
}

bool Modrinth::syncObsidianMods(Instance& inst, const LogFn& log, QString& err, const std::atomic_bool* cancel)
{
    QSet<QString> visited;
    for (const auto& m : obsidianMods()) {
        VersionFile vf;
        bool none = false;
        QString e;
        if (!latestVersion(m.slug, inst.mcVersion, vf, e, &none)) {
            if (none) {
                log(m.title + " is not available for " + inst.mcVersion + " yet, skipping.");
                continue;
            }
            // Offline or Modrinth down: fine if the set was installed before.
            log("Could not check " + m.title + " for updates: " + e);
            bool haveSet = false;
            for (const auto& t : inst.mods)
                haveSet = haveSet || t.managed;
            if (!haveSet) {
                err = e;
                return false;
            }
            continue;
        }
        if (!installResolved(inst, vf, true, log, err, cancel, visited))
            return false;
    }
    return true;
}

// ----------------------------------------------------------------- Fabric

QStringList Fabric::gameVersions(bool stableOnly, QString& err)
{
    HttpResponse r = Http::get(QUrl(kFabricMeta + "/versions/game"));
    if (!r.ok()) {
        err = r.errorText();
        return {};
    }
    QStringList out;
    for (const auto& v : QJsonDocument::fromJson(r.body).array())
        if (!stableOnly || v.toObject()["stable"].toBool())
            out << v.toObject()["version"].toString();
    return out;
}

bool Fabric::ensureProfile(const QString& root, Instance& inst, bool updateLoader, QString& versionId, QString& err)
{
    if (inst.loaderVersion.isEmpty() || updateLoader) {
        HttpResponse r = Http::get(QUrl(kFabricMeta + "/versions/loader/" + inst.mcVersion));
        if (r.ok()) {
            const QJsonArray arr = QJsonDocument::fromJson(r.body).array();
            QString pick;
            for (const auto& v : arr)
                if (v.toObject()["loader"].toObject()["stable"].toBool()) {
                    pick = v.toObject()["loader"].toObject()["version"].toString();
                    break;
                }
            if (pick.isEmpty() && !arr.isEmpty())
                pick = arr.first().toObject()["loader"].toObject()["version"].toString();
            if (pick.isEmpty() && inst.loaderVersion.isEmpty()) {
                err = "Fabric does not support Minecraft " + inst.mcVersion + " yet.";
                return false;
            }
            if (!pick.isEmpty())
                inst.loaderVersion = pick;
        } else if (inst.loaderVersion.isEmpty()) {
            err = "Could not reach Fabric's servers: " + r.errorText();
            return false;
        }
    }

    versionId = QStringLiteral("fabric-loader-%1-%2").arg(inst.loaderVersion, inst.mcVersion);
    const QString path = root + "/versions/" + versionId + "/" + versionId + ".json";
    if (QFileInfo::exists(path))
        return true;

    HttpResponse r = Http::get(QUrl(QStringLiteral("%1/versions/loader/%2/%3/profile/json")
                                        .arg(kFabricMeta, inst.mcVersion, inst.loaderVersion)));
    if (!r.ok() || !QJsonDocument::fromJson(r.body).isObject()) {
        err = "Could not download the Fabric profile: " + r.errorText();
        return false;
    }
    QDir().mkpath(QFileInfo(path).absolutePath());
    QSaveFile f(path);
    if (!f.open(QIODevice::WriteOnly) || f.write(r.body) != r.body.size() || !f.commit()) {
        err = "Cannot write " + path;
        return false;
    }
    return true;
}
