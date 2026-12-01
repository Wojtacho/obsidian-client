#include "GameInstaller.h"
#include "Common.h"
#include "Http.h"

#include <QDir>
#include <QDirIterator>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QProcess>
#include <QSaveFile>
#include <QSet>
#include <QSysInfo>

#include <unistd.h>
#include <zip.h>

namespace {

const QString kManifestUrl = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
const QString kRuntimeIndexUrl =
    "https://launchermeta.mojang.com/v1/products/java-runtime/2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json";
const QString kResourcesUrl = "https://resources.download.minecraft.net/";
const QString kLibrariesUrl = "https://libraries.minecraft.net/";

using Features = QHash<QString, bool>;

QString osArch()
{
    const QString a = QSysInfo::currentCpuArchitecture();
    if (a == "i386") return "x86";
    return a; // x86_64, arm64, ...
}

bool ruleMatches(const QJsonObject& rule, const Features& features)
{
    if (rule.contains("os")) {
        const QJsonObject os = rule["os"].toObject();
        if (os.contains("name") && os["name"].toString() != "linux")
            return false;
        if (os.contains("arch") && os["arch"].toString() != osArch())
            return false;
    }
    if (rule.contains("features")) {
        const QJsonObject f = rule["features"].toObject();
        for (auto it = f.begin(); it != f.end(); ++it)
            if (features.value(it.key(), false) != it.value().toBool())
                return false;
    }
    return true;
}

bool rulesAllow(const QJsonValue& rules, const Features& features)
{
    if (!rules.isArray())
        return true;
    bool allowed = false;
    for (const auto& r : rules.toArray()) {
        const QJsonObject rule = r.toObject();
        if (ruleMatches(rule, features))
            allowed = rule["action"].toString() == "allow";
    }
    return allowed;
}

// "group:artifact:version[:classifier][@ext]" -> "group/path/artifact/version/artifact-version[-classifier].ext"
QString mavenPath(const QString& name)
{
    QString n = name, ext = "jar";
    const int at = n.indexOf('@');
    if (at >= 0) {
        ext = n.mid(at + 1);
        n = n.left(at);
    }
    const QStringList p = n.split(':');
    if (p.size() < 3)
        return {};
    QString file = p[1] + "-" + p[2];
    if (p.size() >= 4)
        file += "-" + p[3];
    return QString(p[0]).replace('.', '/') + "/" + p[1] + "/" + p[2] + "/" + file + "." + ext;
}

QStringList flattenArgs(const QJsonArray& arr, const Features& features)
{
    QStringList out;
    for (const auto& v : arr) {
        if (v.isString()) {
            out << v.toString();
            continue;
        }
        const QJsonObject o = v.toObject();
        if (!rulesAllow(o["rules"], features))
            continue;
        const QJsonValue val = o["value"];
        if (val.isString())
            out << val.toString();
        else
            for (const auto& s : val.toArray())
                out << s.toString();
    }
    return out;
}

QJsonObject mergeVersions(const QJsonObject& parent, const QJsonObject& child)
{
    QJsonObject m = parent;
    for (auto it = child.begin(); it != child.end(); ++it) {
        if (it.key() == "libraries") {
            QJsonArray libs = it.value().toArray(); // child libraries take priority
            for (const auto& l : parent["libraries"].toArray())
                libs.append(l);
            m["libraries"] = libs;
        } else if (it.key() == "arguments") {
            QJsonObject pa = parent["arguments"].toObject(), ca = it.value().toObject(), ma = pa;
            for (const QString k : {"game", "jvm"}) {
                QJsonArray a = pa[k].toArray();
                for (const auto& x : ca[k].toArray())
                    a.append(x);
                ma[k] = a;
            }
            m["arguments"] = ma;
        } else {
            m[it.key()] = it.value();
        }
    }
    m.remove("inheritsFrom");
    return m;
}

bool extractNatives(const QString& jar, const QString& dest, const QStringList& excludes, QString& err)
{
    int zerr = 0;
    zip_t* z = zip_open(QFile::encodeName(jar).constData(), ZIP_RDONLY, &zerr);
    if (!z) {
        err = "Cannot open " + jar;
        return false;
    }
    const zip_int64_t n = zip_get_num_entries(z, 0);
    for (zip_int64_t i = 0; i < n; ++i) {
        const QString name = QString::fromUtf8(zip_get_name(z, i, 0));
        if (name.isEmpty() || name.endsWith('/') || name.contains(".."))
            continue;
        bool skip = false;
        for (const auto& ex : excludes)
            if (name.startsWith(ex))
                skip = true;
        if (skip)
            continue;

        zip_stat_t st;
        if (zip_stat_index(z, i, 0, &st) != 0)
            continue;
        zip_file_t* f = zip_fopen_index(z, i, 0);
        if (!f)
            continue;
        QByteArray data(qsizetype(st.size), Qt::Uninitialized);
        const zip_int64_t got = zip_fread(f, data.data(), st.size);
        zip_fclose(f);
        if (got != zip_int64_t(st.size))
            continue;

        const QString out = dest + "/" + name;
        QDir().mkpath(QFileInfo(out).absolutePath());
        QSaveFile sf(out);
        if (sf.open(QIODevice::WriteOnly)) {
            sf.write(data);
            sf.commit();
        }
    }
    zip_close(z);
    return true;
}

} // namespace

// ---------------------------------------------------------------------------

GameInstaller::GameInstaller(LaunchRequest req, LogFn log, ProgressFn progress, const std::atomic_bool* cancel)
    : m_req(std::move(req)), m_root(m_req.rootDir.isEmpty() ? m_req.gameDir : m_req.rootDir), m_log(std::move(log)),
      m_progress(std::move(progress)), m_cancel(cancel)
{
}

QList<VersionEntry> GameInstaller::fetchManifest(QString& err)
{
    HttpResponse r = Http::get(QUrl(kManifestUrl));
    if (!r.ok()) {
        err = r.errorText();
        return {};
    }
    QList<VersionEntry> out;
    for (const auto& v : r.json()["versions"].toArray()) {
        const QJsonObject o = v.toObject();
        VersionEntry e;
        e.id = o["id"].toString();
        e.type = o["type"].toString();
        e.url = o["url"].toString();
        e.sha1 = o["sha1"].toString();
        e.releaseTime = QDateTime::fromString(o["releaseTime"].toString(), Qt::ISODate);
        out << e;
    }
    return out;
}

QList<VersionEntry> GameInstaller::scanInstalled(const QString& gameDir)
{
    QList<VersionEntry> out;
    QDir dir(gameDir + "/versions");
    for (const QString& name : dir.entryList(QDir::Dirs | QDir::NoDotAndDotDot)) {
        bool ok = false;
        const QJsonObject o = readJsonFile(dir.filePath(name + "/" + name + ".json"), &ok);
        if (!ok)
            continue;
        VersionEntry e;
        e.id = o["id"].toString(name);
        e.type = o["type"].toString("release");
        e.releaseTime = QDateTime::fromString(o["releaseTime"].toString(), Qt::ISODate);
        e.installed = true;
        out << e;
    }
    return out;
}

bool GameInstaller::download(const QString& stage, const QList<DownloadTask>& tasks, QString& err)
{
    if (cancelled()) {
        err = "Cancelled";
        return false;
    }
    const QString label = m_req.verify ? QString(stage).replace("Downloading", "Checking") : stage;
    return Downloader::run(tasks, [&](int done, int total) { m_progress(label, done, total); }, err, m_cancel, 16, m_req.verify);
}

bool GameInstaller::resolveVersion(const QString& id, QJsonObject& out, QString& err, int depth)
{
    if (depth > 8) {
        err = "inheritsFrom chain is too deep";
        return false;
    }
    const QString dir = versionsDir() + "/" + id;
    const QString path = dir + "/" + id + ".json";
    if (m_req.manifest.isEmpty() && !QFileInfo::exists(path)) {
        QString e;
        for (const auto& v : fetchManifest(e))
            m_req.manifest.insert(v.id, v);
    }
    const VersionEntry entry = m_req.manifest.value(id);

    bool need = !QFileInfo::exists(path);
    if (!need && !entry.sha1.isEmpty() && sha1OfFile(path) != entry.sha1)
        need = true; // Mojang updated this version's metadata
    if (need) {
        if (entry.url.isEmpty()) {
            err = QStringLiteral("Version %1 is not installed and was not found in the version manifest.").arg(id);
            return false;
        }
        m_log("Downloading metadata for " + id);
        HttpResponse r = Http::get(QUrl(entry.url));
        if (!r.ok()) {
            err = "Could not download version metadata: " + r.errorText();
            return false;
        }
        if (!entry.sha1.isEmpty() && sha1Hex(r.body) != entry.sha1) {
            err = "Version metadata checksum mismatch";
            return false;
        }
        QDir().mkpath(dir);
        QSaveFile f(path);
        if (!f.open(QIODevice::WriteOnly) || f.write(r.body) != r.body.size() || !f.commit()) {
            err = "Cannot write " + path;
            return false;
        }
    }

    bool ok = false;
    QJsonObject v = readJsonFile(path, &ok);
    if (!ok) {
        err = "Invalid version json: " + path;
        return false;
    }

    QString jarId = v.contains("jar") ? v["jar"].toString() : id;
    if (v.contains("inheritsFrom")) {
        QJsonObject parent;
        if (!resolveVersion(v["inheritsFrom"].toString(), parent, err, depth + 1))
            return false;
        const bool ownJar = v.contains("jar") || v.value("downloads").toObject().contains("client")
                            || QFileInfo::exists(dir + "/" + id + ".jar");
        if (!ownJar)
            jarId = parent["_jarId"].toString();
        v = mergeVersions(parent, v);
    }
    v["_jarId"] = jarId;
    out = v;
    return true;
}

bool GameInstaller::ensureJava(const QJsonObject& v, QString& java, QString& err)
{
    if (!m_req.javaPath.trimmed().isEmpty()) {
        java = m_req.javaPath.trimmed();
        m_log("Using custom Java: " + java);
        return true;
    }

    const QJsonObject jv = v["javaVersion"].toObject();
    const QString component = jv["component"].toString("jre-legacy");
    const int major = jv["majorVersion"].toInt(8);
    const QString base = m_root + "/runtime/" + component;
    const QString bundled = base + "/bin/java";

    QString platform;
    if (osArch() == "x86_64") platform = "linux";
    else if (osArch() == "x86") platform = "linux-i386";
    if (platform.isEmpty()) {
        m_log("No Mojang Java runtime for this CPU; using 'java' from PATH (needs Java " + QString::number(major) + ").");
        java = "java";
        return true;
    }

    m_progress("Checking Java " + QString::number(major), 0, 0);
    HttpResponse idx = Http::get(QUrl(kRuntimeIndexUrl));
    if (!idx.ok()) {
        if (QFileInfo(bundled).isExecutable()) {
            m_log("Could not check Java runtime updates (offline?), using installed runtime.");
            java = bundled;
            return true;
        }
        err = "Could not download the Java runtime index: " + idx.errorText();
        return false;
    }
    const QJsonArray entries = idx.json()[platform].toObject()[component].toArray();
    if (entries.isEmpty()) {
        m_log("Mojang has no '" + component + "' runtime for Linux; using 'java' from PATH.");
        java = "java";
        return true;
    }

    HttpResponse man = Http::get(QUrl(entries.first().toObject()["manifest"].toObject()["url"].toString()));
    if (!man.ok()) {
        err = "Could not download the Java runtime manifest: " + man.errorText();
        return false;
    }

    QList<DownloadTask> tasks;
    QList<QPair<QString, QString>> links;
    const QJsonObject files = man.json()["files"].toObject();
    for (auto it = files.begin(); it != files.end(); ++it) {
        const QString path = base + "/" + it.key();
        const QJsonObject info = it.value().toObject();
        const QString type = info["type"].toString();
        if (type == "directory") {
            QDir().mkpath(path);
        } else if (type == "file") {
            const QJsonObject raw = info["downloads"].toObject()["raw"].toObject();
            tasks << DownloadTask{raw["url"].toString(), path, raw["sha1"].toString(),
                                  qint64(raw["size"].toDouble(-1)), info["executable"].toBool()};
        } else if (type == "link") {
            links << qMakePair(path, info["target"].toString());
        }
    }
    if (!download("Downloading Java " + QString::number(major), tasks, err))
        return false;

    for (const auto& l : links) {
        QFileInfo fi(l.first);
        if (fi.exists() || fi.isSymLink())
            continue;
        QDir().mkpath(fi.absolutePath());
        if (::symlink(QFile::encodeName(l.second).constData(), QFile::encodeName(l.first).constData()) != 0)
            m_log("Warning: could not create symlink " + l.first);
    }

    if (!QFileInfo(bundled).isExecutable()) {
        err = "Java runtime installation looks broken: " + bundled + " missing";
        return false;
    }
    java = bundled;
    return true;
}

bool GameInstaller::installAssets(const QJsonObject& v, QString& indexName, QString& gameAssets, QString& err)
{
    const QJsonObject ai = v["assetIndex"].toObject();
    indexName = ai["id"].toString(v["assets"].toString("legacy"));
    const QString idxPath = assetsDir() + "/indexes/" + indexName + ".json";
    gameAssets = assetsDir();

    if (!ai.isEmpty()) {
        const QList<DownloadTask> idxTask{DownloadTask{ai["url"].toString(), idxPath, ai["sha1"].toString(),
                                                       qint64(ai["size"].toDouble(-1))}};
        if (!download("Downloading asset index", idxTask, err))
            return false;
    }

    bool ok = false;
    const QJsonObject idx = readJsonFile(idxPath, &ok);
    if (!ok) {
        err = "Asset index missing or invalid: " + idxPath;
        return false;
    }

    const QJsonObject objects = idx["objects"].toObject();
    QList<DownloadTask> tasks;
    for (auto it = objects.begin(); it != objects.end(); ++it) {
        const QJsonObject o = it.value().toObject();
        const QString hash = o["hash"].toString();
        const QString sub = hash.left(2);
        tasks << DownloadTask{kResourcesUrl + sub + "/" + hash, assetsDir() + "/objects/" + sub + "/" + hash,
                              hash, qint64(o["size"].toDouble(-1))};
    }
    if (!download("Downloading assets", tasks, err))
        return false;

    const bool isVirtual = idx["virtual"].toBool();
    const bool mapToResources = idx["map_to_resources"].toBool();
    if (isVirtual || mapToResources) {
        // Very old versions read assets by file name instead of by hash.
        const QString target = isVirtual ? assetsDir() + "/virtual/" + indexName : m_req.gameDir + "/resources";
        m_progress("Preparing legacy assets", 0, 0);
        for (auto it = objects.begin(); it != objects.end(); ++it) {
            const QString hash = it.value().toObject()["hash"].toString();
            const QString dst = target + "/" + it.key();
            if (QFileInfo::exists(dst))
                continue;
            QDir().mkpath(QFileInfo(dst).absolutePath());
            QFile::copy(assetsDir() + "/objects/" + hash.left(2) + "/" + hash, dst);
        }
        gameAssets = target;
    }
    return true;
}

bool GameInstaller::prepare(LaunchCommand& out, QString& err)
{
    QDir().mkpath(m_root);
    QDir().mkpath(m_req.gameDir);
    // Forge/NeoForge installers refuse to run without this file.
    const QString profiles = m_root + "/launcher_profiles.json";
    if (!QFileInfo::exists(profiles))
        writeJsonFile(profiles, {{"profiles", QJsonObject()}});

    // 1. Version metadata
    m_progress("Resolving version " + m_req.versionId, 0, 0);
    QJsonObject v;
    if (!resolveVersion(m_req.versionId, v, err))
        return false;

    // 2. Java
    QString java;
    if (!ensureJava(v, java, err))
        return false;

    const Features features; // all features (demo, custom resolution, quick play) off

    // 3. Libraries, client jar, logging config
    QList<DownloadTask> tasks;
    QStringList classpath;
    QList<QPair<QString, QStringList>> natives; // jar, exclude prefixes
    QSet<QString> seen;

    for (const auto& lv : v["libraries"].toArray()) {
        const QJsonObject lib = lv.toObject();
        if (!rulesAllow(lib["rules"], features))
            continue;
        const QString name = lib["name"].toString();
        const QStringList parts = name.split(':');
        const QString key = parts.value(0) + ":" + parts.value(1) + ":" + parts.value(3);
        const QJsonObject dl = lib["downloads"].toObject();
        QString baseUrl = lib["url"].toString(kLibrariesUrl);
        if (!baseUrl.endsWith('/'))
            baseUrl += '/';

        if (dl.contains("artifact")) {
            const QJsonObject a = dl["artifact"].toObject();
            QString rel = a["path"].toString();
            if (rel.isEmpty())
                rel = mavenPath(name);
            if (!seen.contains(key) && !rel.isEmpty()) {
                seen.insert(key);
                const QString path = librariesDir() + "/" + rel;
                classpath << path;
                if (!a["url"].toString().isEmpty())
                    tasks << DownloadTask{a["url"].toString(), path, a["sha1"].toString(), qint64(a["size"].toDouble(-1))};
            }
        } else if (!lib.contains("natives") && !seen.contains(key)) {
            // Maven-style entry (Fabric, Quilt, ...)
            seen.insert(key);
            const QString rel = mavenPath(name);
            if (!rel.isEmpty()) {
                const QString path = librariesDir() + "/" + rel;
                classpath << path;
                tasks << DownloadTask{baseUrl + rel, path, lib["sha1"].toString(), qint64(lib["size"].toDouble(-1))};
            }
        }

        if (lib.contains("natives")) {
            const QJsonObject nat = lib["natives"].toObject();
            if (!nat.contains("linux"))
                continue;
            QString cls = nat["linux"].toString();
            cls.replace("${arch}", QSysInfo::WordSize == 64 ? "64" : "32");
            const QJsonObject c = dl["classifiers"].toObject()[cls].toObject();
            DownloadTask t;
            if (!c.isEmpty()) {
                t = DownloadTask{c["url"].toString(), librariesDir() + "/" + c["path"].toString(),
                                 c["sha1"].toString(), qint64(c["size"].toDouble(-1))};
            } else {
                const QString rel = mavenPath(name + ":" + cls);
                t = DownloadTask{baseUrl + rel, librariesDir() + "/" + rel, {}, -1};
            }
            tasks << t;
            QStringList excludes;
            for (const auto& e : lib["extract"].toObject()["exclude"].toArray())
                excludes << e.toString();
            natives << qMakePair(t.path, excludes);
        }
    }

    const QString jarId = v["_jarId"].toString();
    const QString clientJar = versionsDir() + "/" + jarId + "/" + jarId + ".jar";
    const QJsonObject client = v["downloads"].toObject()["client"].toObject();
    if (!client.isEmpty())
        tasks << DownloadTask{client["url"].toString(), clientJar, client["sha1"].toString(),
                              qint64(client["size"].toDouble(-1))};
    classpath << clientJar;

    QString loggingArg;
    const QJsonObject logging = v["logging"].toObject()["client"].toObject();
    if (!logging.isEmpty()) {
        const QJsonObject f = logging["file"].toObject();
        const QString path = assetsDir() + "/log_configs/" + f["id"].toString();
        tasks << DownloadTask{f["url"].toString(), path, f["sha1"].toString(), qint64(f["size"].toDouble(-1))};
        loggingArg = logging["argument"].toString();
        loggingArg.replace("${path}", path);
    }

    if (!download("Downloading libraries", tasks, err))
        return false;
    if (!QFileInfo::exists(clientJar)) {
        err = "Client jar is missing: " + clientJar;
        return false;
    }

    // 4. Natives (old-style classifier jars must be unpacked)
    const QString nativesDir = versionsDir() + "/" + m_req.versionId + "/natives";
    QDir().mkpath(nativesDir);
    if (!natives.isEmpty()) {
        m_progress("Extracting natives", 0, 0);
        for (const auto& n : natives)
            if (!extractNatives(n.first, nativesDir, n.second, err))
                return false;
    }

    // 5. Assets
    QString assetIndex, gameAssets;
    if (!installAssets(v, assetIndex, gameAssets, err))
        return false;
    if (cancelled()) {
        err = "Cancelled";
        return false;
    }

    // 6. Command line
    const Account& acc = m_req.account;
    const QString token = acc.isMicrosoft() ? acc.accessToken : QStringLiteral("0");
    const QHash<QString, QString> vars = {
        {"auth_player_name", acc.username},
        {"version_name", v["id"].toString(m_req.versionId)},
        {"game_directory", m_req.gameDir},
        {"assets_root", assetsDir()},
        {"game_assets", gameAssets},
        {"assets_index_name", assetIndex},
        {"auth_uuid", acc.uuid},
        {"auth_access_token", token},
        {"auth_session", acc.isMicrosoft() ? QStringLiteral("token:%1:%2").arg(token, acc.uuid) : token},
        {"auth_xuid", acc.xuid.isEmpty() ? QStringLiteral("0") : acc.xuid},
        {"clientid", ""},
        {"user_type", acc.isMicrosoft() ? "msa" : "legacy"},
        {"user_properties", "{}"},
        {"version_type", v["type"].toString("release")},
        {"natives_directory", nativesDir},
        {"launcher_name", "ObsidianClient"},
        {"launcher_version", "2.0"},
        {"classpath", classpath.join(':')},
        {"classpath_separator", ":"},
        {"library_directory", librariesDir()},
    };
    auto subst = [&](QString s) {
        if (!s.contains("${"))
            return s;
        for (auto it = vars.begin(); it != vars.end(); ++it)
            s.replace("${" + it.key() + "}", it.value());
        return s;
    };

    const QJsonObject arguments = v["arguments"].toObject();
    QStringList jvm = flattenArgs(arguments["jvm"].toArray(), features);
    QStringList game;
    if (v.contains("minecraftArguments"))
        game = v["minecraftArguments"].toString().split(' ', Qt::SkipEmptyParts);
    game += flattenArgs(arguments["game"].toArray(), features);
    if (!jvm.join(' ').contains("${classpath}"))
        jvm = QStringList{"-Djava.library.path=${natives_directory}", "-cp", "${classpath}"} + jvm;

    QStringList args;
    args << QStringLiteral("-Xmx%1M").arg(m_req.memoryMb);
    // Java's default collector stops the game for about 13 ms at a time; ZGC's pauses are far below a frame.
    if (m_req.memoryMb >= 6144 && !m_req.extraJvmArgs.contains(QRegularExpression("-XX:\\+Use\\w+GC")))
        args << "-XX:+UseZGC";
    args << QProcess::splitCommand(m_req.extraJvmArgs);
    for (const auto& a : jvm)
        args << subst(a);
    if (!loggingArg.isEmpty())
        args << loggingArg;
    args << v["mainClass"].toString();
    for (const auto& g : game)
        args << subst(g);

    out.program = java;
    out.args = args;
    out.workDir = m_req.gameDir;
    m_progress("Ready", 1, 1);
    return true;
}
