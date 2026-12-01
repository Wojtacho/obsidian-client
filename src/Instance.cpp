#include "Instance.h"
#include "Common.h"
#include "Settings.h"

#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QRegularExpression>
#include <QSet>
#include <algorithm>

#include <zip.h>

static const QString kMetaFile = "obsidian-instance.json";

const QList<OptimizationMod>& obsidianMods()
{
    static const QList<OptimizationMod> list = {
        {"sodium", "Sodium", "Modern rendering engine, often 2-3x more FPS"},
        {"lithium", "Lithium", "Faster game logic, physics and mob AI"},
        {"ferrite-core", "FerriteCore", "Greatly reduces memory usage"},
        {"immediatelyfast", "ImmediatelyFast", "Speeds up HUD, text and entity rendering"},
        {"entityculling", "Entity Culling", "Skips rendering things you can't see"},
        {"krypton", "Krypton", "Optimized networking stack"},
        {"badoptimizations", "BadOptimizations", "Dozens of small client-side optimizations"},
        {"zfastnoise", "Fast Noise", "Faster terrain generation"},
        {"structure-layout-optimizer", "Structure Layout Optimizer", "Faster villages and other structures"},
        {"scalablelux", "ScalableLux", "Faster lighting on several cores"},
        {"c2me-fabric", "C2ME", "Generates and loads chunks on several cores"},
        {"modmenu", "Mod Menu", "Browse and configure your mods in game"},
    };
    return list;
}

// ------------------------------------------------------------------ Instance

QJsonObject TrackedMod::toJson() const
{
    QJsonObject o{{"file", file}, {"versionId", versionId}, {"managed", managed}};
    if (automatic)
        o["automatic"] = true;
    if (!deps.isEmpty())
        o["deps"] = QJsonArray::fromStringList(deps);
    return o;
}

TrackedMod TrackedMod::fromJson(const QJsonObject& o)
{
    TrackedMod t;
    t.file = o["file"].toString();
    t.versionId = o["versionId"].toString();
    t.managed = o["managed"].toBool();
    t.automatic = o["automatic"].toBool();
    for (const auto& d : o["deps"].toArray())
        t.deps << d.toString();
    return t;
}

QString Instance::jarOf(const TrackedMod& t) const
{
    if (t.file.isEmpty())
        return {};
    const QString p = modsDir() + "/" + t.file;
    return QFileInfo::exists(p) ? p : QFileInfo::exists(p + ".disabled") ? p + ".disabled" : QString();
}

static QJsonObject trackedToJson(const QHash<QString, TrackedMod>& h)
{
    QJsonObject o;
    for (auto it = h.begin(); it != h.end(); ++it)
        o[it.key()] = it->toJson();
    return o;
}

static QHash<QString, TrackedMod> trackedFromJson(const QJsonObject& o)
{
    QHash<QString, TrackedMod> h;
    for (auto it = o.begin(); it != o.end(); ++it)
        h.insert(it.key(), TrackedMod::fromJson(it.value().toObject()));
    return h;
}

QJsonObject Instance::toJson() const
{
    return {
        {"name", name},
        {"mcVersion", mcVersion},
        {"loader", loader},
        {"loaderVersion", loaderVersion},
        {"managed", managed},
        {"created", double(created)},
        {"lastPlayed", double(lastPlayed)},
        {"playSeconds", double(playSeconds)},
        {"mods", trackedToJson(mods)},
        {"packs", trackedToJson(packs)},
    };
}

Instance Instance::fromJson(const QJsonObject& o)
{
    Instance i;
    i.name = o["name"].toString();
    i.mcVersion = o["mcVersion"].toString();
    i.loader = o["loader"].toString("vanilla");
    i.loaderVersion = o["loaderVersion"].toString();
    i.managed = o["managed"].toBool();
    i.created = qint64(o["created"].toDouble());
    i.lastPlayed = qint64(o["lastPlayed"].toDouble());
    i.playSeconds = qint64(o["playSeconds"].toDouble());
    i.mods = trackedFromJson(o["mods"].toObject());
    i.packs = trackedFromJson(o["packs"].toObject());
    return i;
}

// ----------------------------------------------------------- InstanceManager

void InstanceManager::load()
{
    m_list.clear();
    QDir base(m_base);
    for (const QString& name : base.entryList(QDir::Dirs | QDir::NoDotAndDotDot)) {
        bool ok = false;
        const QJsonObject o = readJsonFile(base.filePath(name + "/" + kMetaFile), &ok);
        if (!ok)
            continue;
        Instance inst = Instance::fromJson(o);
        inst.id = name;
        inst.dir = base.filePath(name);
        m_list << inst;
    }
    std::sort(m_list.begin(), m_list.end(), [](const Instance& a, const Instance& b) {
        if (a.managed != b.managed)
            return a.managed;
        return qMax(a.lastPlayed, a.created) > qMax(b.lastPlayed, b.created);
    });
}

Instance* InstanceManager::find(const QString& id)
{
    for (auto& i : m_list)
        if (i.id == id)
            return &i;
    return nullptr;
}

void InstanceManager::save(const Instance& inst)
{
    QDir().mkpath(inst.dir);
    writeJsonFile(inst.dir + "/" + kMetaFile, inst.toJson());
    if (Instance* existing = find(inst.id))
        *existing = inst;
    else
        m_list << inst;
}

Instance InstanceManager::create(const QString& name, const QString& mcVersion, const QString& loader)
{
    QString slug = name.toLower();
    slug.replace(QRegularExpression("[^a-z0-9]+"), "-");
    slug.remove(QRegularExpression("^-+|-+$"));
    if (slug.isEmpty())
        slug = "instance";
    QString id = slug;
    for (int n = 2; QFileInfo::exists(m_base + "/" + id); ++n)
        id = slug + "-" + QString::number(n);

    Instance inst;
    inst.id = id;
    inst.dir = m_base + "/" + id;
    inst.name = name;
    inst.mcVersion = mcVersion;
    inst.loader = loader;
    inst.created = QDateTime::currentSecsSinceEpoch();
    if (inst.isFabric())
        QDir().mkpath(inst.modsDir());
    save(inst);
    return inst;
}

bool InstanceManager::remove(const QString& id, QString& err)
{
    Instance* inst = find(id);
    if (!inst) {
        err = "Instance not found";
        return false;
    }
    if (!QDir(inst->dir).removeRecursively()) {
        err = "Could not delete " + inst->dir;
        return false;
    }
    m_list.removeIf([&](const Instance& i) { return i.id == id; });
    return true;
}

static QString lockPath()
{
    const QString dir = LauncherSettings::instancesDir() + "/" + kObsidianInstanceId + "/.obsidian";
    QDir().mkpath(dir);
    return dir + "/changes.lock";
}

InstanceLock::InstanceLock() : m_lock(lockPath())
{
    m_lock.setStaleLockTime(0); // only the lock of a process that is gone is ignored
}

bool InstanceLock::take(int waitMs)
{
    return m_lock.tryLock(waitMs);
}

void InstanceManager::ensureObsidian()
{
    Instance* existing = find(kObsidianInstanceId);
    Instance inst = existing ? *existing : Instance{};
    if (!existing) {
        inst.id = kObsidianInstanceId;
        inst.dir = m_base + "/" + kObsidianInstanceId;
        inst.created = QDateTime::currentSecsSinceEpoch();
    }
    inst.name = "Obsidian " + kObsidianMcVersion;
    if (inst.mcVersion != kObsidianMcVersion)
        inst.loaderVersion.clear(); // new Minecraft version needs a matching loader
    inst.mcVersion = kObsidianMcVersion;
    inst.loader = "fabric";
    inst.managed = true;
    QDir().mkpath(inst.modsDir());
    if (!existing || existing->toJson() != inst.toJson()) // most calls only read: they must not undo another's change
        save(inst);
    // keep the Obsidian instance first in the list
    std::stable_sort(m_list.begin(), m_list.end(), [](const Instance& a, const Instance& b) {
        return a.managed && !b.managed;
    });
}

// ----------------------------------------------------------------- mod files

static QByteArray readZipEntry(zip_t* z, const QString& name)
{
    zip_stat_t st;
    if (zip_stat(z, name.toUtf8().constData(), 0, &st) != 0 || st.size > 8 * 1024 * 1024)
        return {};
    zip_file_t* f = zip_fopen(z, name.toUtf8().constData(), 0);
    if (!f)
        return {};
    QByteArray data(qsizetype(st.size), Qt::Uninitialized);
    const zip_int64_t got = zip_fread(f, data.data(), st.size);
    zip_fclose(f);
    return got == zip_int64_t(st.size) ? data : QByteArray();
}

static QJsonObject parseLenient(QByteArray data)
{
    QJsonParseError pe;
    QJsonDocument doc = QJsonDocument::fromJson(data, &pe);
    if (pe.error != QJsonParseError::NoError) {
        // Many fabric.mod.json files contain raw newlines/tabs inside strings.
        for (char& c : data)
            if (c == '\n' || c == '\r' || c == '\t')
                c = ' ';
        doc = QJsonDocument::fromJson(data);
    }
    return doc.object();
}

static void readFabricMeta(ModFile& m)
{
    int zerr = 0;
    zip_t* z = zip_open(QFile::encodeName(m.path).constData(), ZIP_RDONLY, &zerr);
    if (!z)
        return;
    const QJsonObject o = parseLenient(readZipEntry(z, "fabric.mod.json"));
    if (!o.isEmpty()) {
        m.modId = o["id"].toString();
        m.name = o["name"].toString(m.modId);
        m.version = o["version"].toString();
        m.description = o["description"].toString().simplified();
        QStringList authors;
        for (const auto& a : o["authors"].toArray())
            authors << (a.isString() ? a.toString() : a.toObject()["name"].toString());
        m.authors = authors.join(", ");

        QString iconPath;
        const QJsonValue icon = o["icon"];
        if (icon.isString()) {
            iconPath = icon.toString();
        } else if (icon.isObject()) {
            // pick the size closest to 64px
            int best = -1;
            const QJsonObject sizes = icon.toObject();
            for (auto it = sizes.begin(); it != sizes.end(); ++it) {
                const int s = it.key().toInt();
                if (best < 0 || qAbs(s - 64) < qAbs(best - 64)) {
                    best = s;
                    iconPath = it.value().toString();
                }
            }
        }
        if (!iconPath.isEmpty())
            m.icon.loadFromData(readZipEntry(z, iconPath));
    }
    zip_close(z);
}

QList<ModFile> InstanceManager::listMods(const Instance& inst)
{
    QList<ModFile> out;
    QSet<QString> managedFiles;
    for (const auto& t : inst.mods)
        if (t.managed)
            managedFiles.insert(t.file);

    QDir dir(inst.modsDir());
    for (const QFileInfo& fi : dir.entryInfoList({"*.jar", "*.jar.disabled"}, QDir::Files)) {
        ModFile m;
        m.path = fi.absoluteFilePath();
        m.enabled = !fi.fileName().endsWith(".disabled");
        m.baseName = m.enabled ? fi.fileName() : fi.fileName().chopped(int(strlen(".disabled")));
        m.managed = managedFiles.contains(m.baseName);
        readFabricMeta(m);
        if (m.name.isEmpty())
            m.name = m.baseName.chopped(4);
        out << m;
    }
    std::sort(out.begin(), out.end(), [](const ModFile& a, const ModFile& b) {
        return a.name.compare(b.name, Qt::CaseInsensitive) < 0;
    });
    return out;
}

bool InstanceManager::setModEnabled(const ModFile& mod, bool enabled, QString& err)
{
    const QString dir = QFileInfo(mod.path).absolutePath();
    const QString target = dir + "/" + mod.baseName + (enabled ? "" : ".disabled");
    if (target == mod.path)
        return true;
    if (!QFile::rename(mod.path, target)) {
        err = "Could not rename " + mod.path;
        return false;
    }
    return true;
}
