#include "ModUpdates.h"
#include "Common.h"
#include "Http.h"
#include "Modrinth.h"
#include "Worlds.h"

#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QSaveFile>
#include <QSet>

namespace {

const QString kCoreFile = QStringLiteral("obsidian-core.jar");

QString stateFile(const Instance& i) { return i.dir + "/.obsidian/mods-update.json"; }
QString blockedFile(const Instance& i) { return i.dir + "/.obsidian/blocked-updates.json"; }
QString previousDir(const Instance& i) { return i.dir + "/.obsidian/mods-previous"; }
QString stagingDir(const Instance& i) { return i.dir + "/.obsidian/mods-staging"; }

QSet<QString> blocked(const Instance& inst)
{
    QSet<QString> s;
    for (const auto& v : readJsonFile(blockedFile(inst))["versions"].toArray())
        s.insert(v.toString());
    return s;
}

// Stores the mods and the loader in the instance file, keeping everything else that is in it.
bool store(const Instance& inst)
{
    InstanceManager mgr;
    mgr.setBaseDir(LauncherSettings::instancesDir());
    mgr.load();
    Instance* cur = mgr.find(inst.id);
    if (!cur)
        return false;
    Instance updated = *cur;
    updated.mods = inst.mods;
    updated.packs = inst.packs;
    updated.loaderVersion = inst.loaderVersion;
    mgr.save(updated);
    return true;
}

struct Change {
    Modrinth::VersionFile to;
    bool managed = false;
    bool automatic = false;
    bool pack = false; // a resource pack
};

QHash<QString, TrackedMod>& listOf(Instance& inst, bool pack) { return pack ? inst.packs : inst.mods; }
QString folderOf(const Instance& inst, bool pack) { return pack ? inst.packsDir() : inst.modsDir(); }
QString keptIn(const Instance& inst, bool pack) { return previousDir(inst) + (pack ? "/packs" : ""); }

QString fileOf(const Instance& inst, const TrackedMod& t, bool pack)
{
    if (!pack)
        return inst.jarOf(t);
    const QString p = inst.packsDir() + "/" + t.file;
    return !t.file.isEmpty() && QFileInfo::exists(p) ? p : QString();
}

QString staged(const Instance& inst, const Change& c) { return stagingDir(inst) + (c.pack ? "/packs/" : "/") + c.to.filename; }

bool isCancelled(const std::atomic_bool* c) { return c && *c; }

// The newest version of everything installed, and what is missing for it.
bool findChanges(const Instance& inst, QList<Change>& out, QString& err, const std::atomic_bool* cancel)
{
    const QSet<QString> bad = blocked(inst);
    QHash<QString, Modrinth::VersionFile> newest;
    QSet<QString> managed;
    const auto ask = [&](const QString& project, bool isManaged) {
        Modrinth::VersionFile v;
        bool none = false;
        QString e;
        if (Modrinth::latestVersion(project, inst.mcVersion, v, e, &none)) {
            newest.insert(v.projectId, v);
            if (isManaged)
                managed.insert(v.projectId);
        } else if (!none) {
            err = e; // offline, or Modrinth has a problem
            return false;
        }
        return true;
    };
    for (const auto& m : obsidianMods()) {
        if (isCancelled(cancel) || !ask(m.slug, true))
            return false;
    }
    for (auto it = inst.mods.begin(); it != inst.mods.end(); ++it) {
        if (it->versionId.isEmpty() || it->file == kCoreFile || newest.contains(it.key()) || !inst.present(*it))
            continue; // a jar the player deleted by hand stays deleted
        if (isCancelled(cancel) || !ask(it.key(), it->managed))
            return false;
    }

    // A mod that is needed in exactly one version (and by nobody in any other) stays at that version.
    QHash<QString, QSet<QString>> pins; // project -> version ids, "" = any
    for (const auto& v : std::as_const(newest))
        for (const auto& d : v.required)
            if (!d.projectId.isEmpty())
                pins[d.projectId].insert(d.versionId);
    for (auto it = pins.begin(); it != pins.end(); ++it) {
        if (it->size() != 1 || it->contains(QString()) || !newest.contains(it.key()) || managed.contains(it.key()))
            continue;
        Modrinth::VersionFile v;
        QString e;
        if (Modrinth::dependency({it.key(), *it->begin()}, inst.mcVersion, v, e) && v.projectId == it.key())
            newest[it.key()] = v;
    }

    QSet<QString> planned;
    for (const auto& v : std::as_const(newest)) {
        const TrackedMod t = inst.mods.value(v.projectId);
        const bool present = inst.present(t);
        if (bad.contains(v.versionId) || (present && t.versionId == v.versionId))
            continue;
        // The mod and whatever it newly needs, or neither.
        QList<Change> group{{v, managed.contains(v.projectId) || t.managed, t.automatic}};
        bool ok = true;
        for (int i = 0; ok && i < group.size(); ++i)
            for (const auto& d : group[i].to.required) {
                if (inst.present(inst.mods.value(d.projectId)) || planned.contains(d.projectId))
                    continue;
                bool inGroup = false;
                for (const Change& c : std::as_const(group))
                    inGroup = inGroup || c.to.projectId == d.projectId;
                if (inGroup)
                    continue;
                Modrinth::VersionFile dv;
                QString e;
                if (isCancelled(cancel))
                    return false;
                if (!Modrinth::dependency(d, inst.mcVersion, dv, e) || bad.contains(dv.versionId)) {
                    ok = false;
                    break;
                }
                if (!inst.present(inst.mods.value(dv.projectId)))
                    group << Change{dv, group[0].managed, !group[0].managed};
            }
        QList<Modrinth::VersionFile> files;
        for (const Change& c : std::as_const(group))
            files << c.to;
        const QString jar = inst.jarOf(t);
        if (!ok || (!jar.endsWith(".disabled") && !Modrinth::conflict(inst, files, false).isEmpty()))
            continue;
        for (const Change& c : std::as_const(group))
            if (!planned.contains(c.to.projectId)) {
                planned.insert(c.to.projectId);
                out << c;
            }
    }
    return true;
}

bool findPackChanges(const Instance& inst, QList<Change>& out, QString& err, const std::atomic_bool* cancel)
{
    const QSet<QString> bad = blocked(inst);
    for (auto it = inst.packs.begin(); it != inst.packs.end(); ++it) {
        if (it->versionId.isEmpty() || fileOf(inst, *it, true).isEmpty())
            continue;
        if (isCancelled(cancel))
            return false;
        Modrinth::VersionFile v;
        bool none = false;
        QString e;
        if (!Modrinth::latestVersion(it.key(), inst.mcVersion, v, e, &none, true)) {
            if (none)
                continue;
            err = e;
            return false;
        }
        if (v.versionId == it->versionId || bad.contains(v.versionId)
            || (v.filename != it->file && QFileInfo::exists(inst.packsDir() + "/" + v.filename))) // someone else's file
            continue;
        out << Change{v, false, false, true};
    }
    return true;
}

} // namespace

bool ModUpdates::renamePackInOptions(const QString& optionsFile, const QString& from, const QString& to)
{
    if (from == to)
        return true;
    QFile f(optionsFile);
    if (!f.open(QIODevice::ReadOnly))
        return !f.exists();
    QList<QByteArray> lines = f.readAll().split('\n');
    f.close();
    bool changed = false;
    for (QByteArray& line : lines)
        for (const QByteArray& key : {QByteArray("resourcePacks:"), QByteArray("incompatibleResourcePacks:")}) {
            if (!line.startsWith(key))
                continue;
            QJsonArray l = QJsonDocument::fromJson(line.mid(key.size())).array();
            bool hit = false;
            for (int i = 0; i < l.size(); ++i)
                if (l[i].toString() == "file/" + from) {
                    l[i] = "file/" + to;
                    hit = true;
                }
            if (hit)
                line = key + QJsonDocument(l).toJson(QJsonDocument::Compact);
            changed = changed || hit;
        }
    if (!changed)
        return true;
    const QByteArray data = lines.join('\n');
    QSaveFile out(optionsFile);
    return out.open(QIODevice::WriteOnly) && out.write(data) == data.size() && out.commit();
}

bool ModUpdates::run(Instance& inst, const LauncherSettings& settings, QString& err, const std::atomic_bool* cancel)
{
    QDir(stagingDir(inst)).removeRecursively();
    QList<Change> changes;
    if (!findChanges(inst, changes, err, cancel) || !findPackChanges(inst, changes, err, cancel))
        return false;

    Instance withLoader = inst; // a new Fabric only gets its profile downloaded here
    QString versionId;
    QString e;
    if (!Fabric::ensureProfile(settings.gameDir, withLoader, true, versionId, e)
        || blocked(inst).contains("fabric-" + withLoader.loaderVersion))
        withLoader.loaderVersion = inst.loaderVersion;
    const bool newLoader = withLoader.loaderVersion != inst.loaderVersion;
    if (changes.isEmpty() && !newLoader)
        return true;

    QList<DownloadTask> tasks;
    for (const Change& c : std::as_const(changes))
        tasks << DownloadTask{c.to.url, staged(inst, c), c.to.sha1, c.to.size};
    QDir().mkpath(stagingDir(inst));
    if (!Downloader::run(tasks, {}, err, cancel) || isCancelled(cancel)
        || !Worlds::backUp(inst, settings.worldBackups, true, err, cancel)) {
        QDir(stagingDir(inst)).removeRecursively();
        return false; // no update without a way back
    }

    // Keep what is replaced.
    QDir(previousDir(inst)).removeRecursively();
    QDir().mkpath(keptIn(inst, true));
    QDir().mkpath(inst.modsDir());
    QDir().mkpath(inst.packsDir());
    QJsonArray list;
    for (const Change& c : std::as_const(changes)) {
        const TrackedMod old = listOf(inst, c.pack).value(c.to.projectId);
        const QString jar = fileOf(inst, old, c.pack);
        if (!jar.isEmpty() && !QFile::copy(jar, keptIn(inst, c.pack) + "/" + old.file)) {
            err = "Could not keep " + jar;
            QDir(stagingDir(inst)).removeRecursively();
            return false;
        }
        QJsonObject o{{"project", c.to.projectId}, {"newFile", c.to.filename}, {"newVersion", c.to.versionId},
                      {"newNumber", c.to.versionNumber}, {"pack", c.pack}};
        if (!jar.isEmpty())
            o["old"] = old.toJson();
        list.append(o);
    }
    QJsonObject state{{"status", "applying"},
                      {"time", double(QDateTime::currentSecsSinceEpoch())},
                      {"oldLoader", inst.loaderVersion},
                      {"newLoader", withLoader.loaderVersion},
                      {"changes", list}};
    if (!writeJsonFile(stateFile(inst), state)) {
        err = "Could not write " + stateFile(inst);
        QDir(stagingDir(inst)).removeRecursively();
        return false;
    }

    // From here on it either completes or is undone, so it isn't cancelled any more (only renames are left).
    for (const Change& c : std::as_const(changes)) {
        TrackedMod t = listOf(inst, c.pack).value(c.to.projectId);
        const QString jar = fileOf(inst, t, c.pack);
        const QString target = folderOf(inst, c.pack) + "/" + c.to.filename + (jar.endsWith(".disabled") ? ".disabled" : "");
        if (!jar.isEmpty())
            QFile::remove(jar);
        QFile::remove(target); // a stray copy
        if (!QFile::rename(staged(inst, c), target)) {
            QStringList undone;
            QString ignored;
            undo(inst, undone, ignored);
            err = "Could not install " + target;
            return false;
        }
        if (c.pack)
            renamePackInOptions(inst.dir + "/options.txt", t.file, c.to.filename);
        t.file = c.to.filename;
        t.versionId = c.to.versionId;
        t.managed = t.managed || c.managed;
        t.automatic = c.automatic;
        t.deps = c.to.requiredIds();
        listOf(inst, c.pack).insert(c.to.projectId, t);
    }
    inst.loaderVersion = withLoader.loaderVersion;
    store(inst);
    state["status"] = "untested";
    writeJsonFile(stateFile(inst), state);
    QDir(stagingDir(inst)).removeRecursively();
    return true;
}

bool ModUpdates::undo(Instance& inst, QStringList& changed, QString& err)
{
    const QJsonObject state = readJsonFile(stateFile(inst));
    if (state.isEmpty()) {
        err = "There is no update to undo.";
        return false;
    }
    const bool half = state["status"].toString() == "applying";
    QSet<QString> bad = blocked(inst);
    bool ok = true;
    for (const auto& v : state["changes"].toArray()) {
        const QJsonObject c = v.toObject();
        const QString project = c["project"].toString(), newFile = c["newFile"].toString();
        const bool hadOld = c.contains("old");
        const TrackedMod old = TrackedMod::fromJson(c["old"].toObject());
        const bool pack = c["pack"].toBool();
        const QString folder = folderOf(inst, pack);
        QHash<QString, TrackedMod>& tracked = listOf(inst, pack);
        const TrackedMod now = tracked.value(project);
        // Removed or replaced by the player since: theirs stays. (A half-done update isn't in the list yet.)
        if (!half && now.versionId != c["newVersion"].toString())
            continue;
        const QString target = folder + "/" + newFile;
        const bool off = QFileInfo::exists(target + ".disabled")
                         || (hadOld && QFileInfo::exists(folder + "/" + old.file + ".disabled"));
        if (hadOld) {
            const QString kept = keptIn(inst, pack) + "/" + old.file;
            if (!QFileInfo::exists(kept)) {
                ok = false;
                err = "The previous " + old.file + " is missing.";
                continue;
            }
            // The old file is in place before the new one goes.
            const QString back = folder + "/" + old.file + (off ? ".disabled" : "");
            QFile::remove(back + ".tmp");
            if (!QFile::copy(kept, back + ".tmp")) {
                ok = false;
                err = "Could not restore " + back;
                continue;
            }
            QFile::remove(target);
            QFile::remove(target + ".disabled");
            QFile::remove(back);
            QFile::rename(back + ".tmp", back);
            tracked.insert(project, old);
            if (pack)
                renamePackInOptions(inst.dir + "/options.txt", newFile, old.file);
        } else {
            QFile::remove(target);
            QFile::remove(target + ".disabled");
            tracked.remove(project);
        }
        if (!half) {
            bad.insert(c["newVersion"].toString());
            changed << (hadOld ? old.file : newFile);
        }
    }
    const QString oldLoader = state["oldLoader"].toString(), newLoader = state["newLoader"].toString();
    if (oldLoader != newLoader && !oldLoader.isEmpty() && (half || inst.loaderVersion == newLoader)) {
        inst.loaderVersion = oldLoader;
        if (!half) {
            bad.insert("fabric-" + newLoader);
            changed << "Fabric " + oldLoader;
        }
    }
    store(inst);
    writeJsonFile(blockedFile(inst), {{"versions", QJsonArray::fromStringList(QStringList(bad.begin(), bad.end()))}});
    if (ok) {
        QFile::remove(stateFile(inst));
        QDir(previousDir(inst)).removeRecursively();
    }
    QDir(stagingDir(inst)).removeRecursively();
    return ok;
}

bool ModUpdates::interrupted(const Instance& inst)
{
    return readJsonFile(stateFile(inst))["status"].toString() == "applying";
}

bool ModUpdates::untested(const Instance& inst)
{
    return readJsonFile(stateFile(inst))["status"].toString() == "untested";
}

void ModUpdates::confirm(const Instance& inst)
{
    QJsonObject o = readJsonFile(stateFile(inst));
    if (o["status"].toString() != "untested")
        return;
    o["status"] = "good";
    writeJsonFile(stateFile(inst), o);
}

QJsonObject ModUpdates::info(const Instance& inst)
{
    const QJsonObject o = readJsonFile(stateFile(inst));
    if (o.isEmpty())
        return {};
    QJsonArray mods;
    for (const auto& c : o["changes"].toArray())
        mods.append(c.toObject()["newFile"].toString());
    if (o["oldLoader"] != o["newLoader"])
        mods.append("Fabric " + o["newLoader"].toString());
    return {{"time", o["time"]}, {"mods", mods}, {"requested", QFileInfo::exists(undoRequestFile(inst))}};
}

QString ModUpdates::undoRequestFile(const Instance& inst)
{
    return inst.dir + "/.obsidian/undo-update";
}
