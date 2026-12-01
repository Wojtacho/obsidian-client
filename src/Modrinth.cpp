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
                      QList<Project>& out, int& totalHits, QString& err, bool resourcePacks)
{
    static const char* indexes[] = {"relevance", "downloads", "follows", "newest", "updated"};
    const Query q = {
        {"query", query},
        {"facets", (resourcePacks ? QStringLiteral(R"([["project_type:resourcepack"],["versions:%1"]])")
                                  : QStringLiteral(R"([["project_type:mod"],["categories:fabric"],["versions:%1"]])")).arg(mcVersion)},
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

QStringList Modrinth::VersionFile::requiredIds() const
{
    QStringList l;
    for (const Dep& d : required)
        if (!d.projectId.isEmpty())
            l << d.projectId;
    return l;
}

static bool versionFromJson(const QJsonObject& pick, Modrinth::VersionFile& out)
{
    const QJsonArray files = pick["files"].toArray();
    QJsonObject file = files.isEmpty() ? QJsonObject() : files.first().toObject();
    for (const auto& f : files)
        if (f.toObject()["primary"].toBool())
            file = f.toObject();

    out = {};
    out.versionId = pick["id"].toString();
    out.projectId = pick["project_id"].toString();
    out.versionNumber = pick["version_number"].toString();
    out.filename = file["filename"].toString();
    out.url = file["url"].toString();
    out.sha1 = file["hashes"].toObject()["sha1"].toString();
    out.size = qint64(file["size"].toDouble(-1));
    for (const auto& v : pick["game_versions"].toArray())
        out.gameVersions << v.toString();
    for (const auto& v : pick["loaders"].toArray())
        out.loaders << v.toString();
    for (const auto& d : pick["dependencies"].toArray()) {
        const QJsonObject o = d.toObject();
        const Modrinth::VersionFile::Dep dep{o["project_id"].toString(), o["version_id"].toString()};
        if (dep.projectId.isEmpty() && dep.versionId.isEmpty())
            continue;
        if (o["dependency_type"].toString() == "required")
            out.required << dep;
        else if (o["dependency_type"].toString() == "incompatible")
            out.incompatible << dep;
    }
    // The file name becomes a path: nothing but a plain name is accepted.
    return !out.url.isEmpty() && !out.filename.isEmpty() && !out.filename.contains('/') && !out.filename.startsWith('.')
           && (out.filename.endsWith(".jar") || out.filename.endsWith(".zip"));
}

bool Modrinth::latestVersion(const QString& project, const QString& mcVersion, VersionFile& out, QString& err,
                             bool* noneCompatible, bool resourcePack)
{
    if (noneCompatible)
        *noneCompatible = false;
    const Query q = {{"loaders", resourcePack ? R"(["minecraft"])" : R"(["fabric"])"},
                     {"game_versions", QStringLiteral(R"(["%1"])").arg(mcVersion)}};
    HttpResponse r = apiGet("/project/" + project + "/version", q);
    if (r.status == 404 || r.status == 410) { // taken down: nothing to install, but no reason to stop everything else
        err = project + " no longer exists on Modrinth.";
        if (noneCompatible)
            *noneCompatible = true;
        return false;
    }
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
        err = QStringLiteral("%1 has no %2 for Minecraft %3").arg(project, resourcePack ? "version" : "Fabric build", mcVersion);
        if (noneCompatible)
            *noneCompatible = true;
        return false;
    }
    if (!versionFromJson(pick, out) || !out.filename.endsWith(resourcePack ? ".zip" : ".jar")) {
        err = project + ": version has no usable file";
        if (noneCompatible)
            *noneCompatible = true;
        return false;
    }
    return true;
}

bool Modrinth::versions(const QStringList& ids, QList<VersionFile>& out, QString& err)
{
    if (ids.isEmpty())
        return true;
    const Query q = {{"ids", QString::fromUtf8(QJsonDocument(QJsonArray::fromStringList(ids)).toJson(QJsonDocument::Compact))}};
    HttpResponse r = apiGet("/versions", q);
    if (!r.ok()) {
        err = r.errorText();
        return false;
    }
    for (const auto& v : parse(r.body).array()) {
        VersionFile f;
        if (versionFromJson(v.toObject(), f))
            out << f;
    }
    return true;
}

bool Modrinth::dependency(const VersionFile::Dep& dep, const QString& mcVersion, VersionFile& out, QString& err)
{
    QString project = dep.projectId;
    if (!dep.versionId.isEmpty()) {
        QList<VersionFile> l;
        if (!versions({dep.versionId}, l, err))
            return false;
        if (!l.isEmpty()) {
            if (l[0].filename.endsWith(".jar") && l[0].gameVersions.contains(mcVersion) && l[0].loaders.contains("fabric")) {
                out = l[0];
                return true;
            }
            project = l[0].projectId;
        }
    }
    if (project.isEmpty()) {
        err = "A required mod no longer exists on Modrinth.";
        return false;
    }
    return latestVersion(project, mcVersion, out, err);
}

static bool hits(const Modrinth::VersionFile::Dep& d, const QString& project, const QString& version)
{
    if (!d.versionId.isEmpty())
        return d.versionId == version;
    return d.projectId == project;
}

QString Modrinth::conflict(const Instance& inst, const QList<VersionFile>& plan, bool askInstalled)
{
    QHash<QString, QString> have; // project -> version, as it will be (disabled mods don't count)
    for (auto it = inst.mods.begin(); it != inst.mods.end(); ++it) {
        const QString jar = inst.jarOf(*it);
        if (!jar.isEmpty() && !jar.endsWith(".disabled"))
            have.insert(it.key(), it->versionId);
    }
    for (const VersionFile& v : plan)
        have.insert(v.projectId, v.versionId);

    QString a, b;
    const auto find = [&](const VersionFile& v) {
        for (const auto& d : v.incompatible)
            for (auto it = have.begin(); it != have.end(); ++it)
                if (it.key() != v.projectId && hits(d, it.key(), it.value())) {
                    a = v.projectId;
                    b = it.key();
                    return true;
                }
        return false;
    };
    bool found = false;
    QSet<QString> planned;
    for (const VersionFile& v : plan) {
        planned.insert(v.projectId);
        found = found || find(v);
    }
    if (!found && askInstalled) { // an installed mod may be the one that names the new one
        QStringList ids;
        for (auto it = have.begin(); it != have.end(); ++it)
            if (!planned.contains(it.key()) && !it.value().isEmpty() && inst.mods.value(it.key()).file != "obsidian-core.jar")
                ids << it.value();
        QList<VersionFile> installed;
        QString err;
        if (versions(ids, installed, err))
            for (const VersionFile& v : std::as_const(installed)) {
                // Only conflicts with the new ones: existing ones evidently start together.
                for (const auto& d : v.incompatible)
                    for (const VersionFile& p : plan)
                        if (!found && p.projectId != v.projectId && hits(d, p.projectId, p.versionId)) {
                            found = true;
                            a = v.projectId;
                            b = p.projectId;
                        }
            }
    }
    if (!found)
        return {};
    QList<Project> names;
    QString err;
    projects({a, b}, names, err);
    const auto name = [&](const QString& id) {
        for (const Project& p : std::as_const(names))
            if (p.id == id)
                return p.title;
        const QString f = inst.mods.value(id).file;
        return f.isEmpty() ? id : f;
    };
    return QStringLiteral("%1 does not work together with %2.").arg(name(a), name(b));
}

// Everything that has to be downloaded for vf, without downloading it. Dependencies come after what needs them.
static bool resolve(const Instance& inst, const Modrinth::VersionFile& vf, bool managed, QList<Modrinth::VersionFile>& plan,
                    QString& err, const std::atomic_bool* cancel)
{
    if (cancel && *cancel) {
        err = "Cancelled";
        return false;
    }
    for (const auto& p : std::as_const(plan))
        if (p.projectId == vf.projectId)
            return true;
    plan << vf;
    for (const auto& dep : vf.required) {
        if (!managed && !dep.projectId.isEmpty() && inst.present(inst.mods.value(dep.projectId)))
            continue; // already have it
        Modrinth::VersionFile d;
        if (!Modrinth::dependency(dep, inst.mcVersion, d, err))
            return false;
        if (!managed && inst.present(inst.mods.value(d.projectId)))
            continue; // named by its version only
        if (!resolve(inst, d, managed, plan, err, cancel))
            return false;
    }
    return true;
}

static bool installPlan(Instance& inst, const QList<Modrinth::VersionFile>& plan, bool managed, const Modrinth::LogFn& log,
                        QString& err, const std::atomic_bool* cancel)
{
    const QString modsDir = inst.modsDir();
    QDir().mkpath(modsDir);
    for (int i = 0; i < plan.size(); ++i) {
        const Modrinth::VersionFile& vf = plan[i];
        TrackedMod tracked = inst.mods.value(vf.projectId);
        const QString old = inst.jarOf(tracked);
        if (old.isEmpty() || tracked.file != vf.filename) {
            const QString target = modsDir + "/" + vf.filename + (old.endsWith(".disabled") ? ".disabled" : "");
            if (log)
                log(QStringLiteral("Downloading %1 (%2)").arg(vf.filename, vf.versionNumber));
            if (!Downloader::run({DownloadTask{vf.url, target, vf.sha1, vf.size}}, {}, err, cancel))
                return false;
            if (!old.isEmpty())
                QFile::remove(old);
        }
        if (i > 0 && old.isEmpty() && !managed)
            tracked.automatic = true;
        else if (i == 0)
            tracked.automatic = false;
        tracked.file = vf.filename;
        tracked.versionId = vf.versionId;
        tracked.managed = tracked.managed || managed;
        tracked.deps = vf.requiredIds();
        inst.mods.insert(vf.projectId, tracked);
    }
    return true;
}

bool Modrinth::install(Instance& inst, const QString& project, bool managed, const LogFn& log, QString& err,
                       const std::atomic_bool* cancel)
{
    VersionFile vf;
    if (!latestVersion(project, inst.mcVersion, vf, err))
        return false;
    QList<VersionFile> plan;
    if (!resolve(inst, vf, managed, plan, err, cancel))
        return false;
    if (!managed) {
        err = conflict(inst, plan, true);
        if (!err.isEmpty())
            return false;
    }
    return installPlan(inst, plan, managed, log, err, cancel);
}

bool Modrinth::repair(const Instance& inst, const std::function<void(int, int)>& progress, QString& err,
                      const std::atomic_bool* cancel)
{
    QHash<QString, QString> paths; // version id -> file
    for (const TrackedMod& t : inst.mods)
        if (!t.versionId.isEmpty() && t.file != "obsidian-core.jar" && inst.present(t))
            paths.insert(t.versionId, inst.jarOf(t));
    for (const TrackedMod& t : inst.packs)
        if (!t.versionId.isEmpty() && !t.file.isEmpty() && QFileInfo::exists(inst.packsDir() + "/" + t.file))
            paths.insert(t.versionId, inst.packsDir() + "/" + t.file);
    QList<VersionFile> found;
    if (!versions(paths.keys(), found, err))
        return false;
    QList<DownloadTask> tasks;
    for (const VersionFile& v : std::as_const(found))
        if (!v.sha1.isEmpty() && paths.contains(v.versionId))
            tasks << DownloadTask{v.url, paths.value(v.versionId), v.sha1, v.size};
    return Downloader::run(tasks, progress, err, cancel, 16, true);
}

bool Modrinth::syncObsidianMods(Instance& inst, const LogFn& log, QString& err, const std::atomic_bool* cancel)
{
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
        QList<VersionFile> plan;
        if (!resolve(inst, vf, true, plan, err, cancel) || !installPlan(inst, plan, true, log, err, cancel))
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
