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
    updated.loaderVersion = inst.loaderVersion;
    mgr.save(updated);
    return true;
}

struct Change {
    Modrinth::VersionFile to;
    bool managed = false;
    bool automatic = false;
};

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

} // namespace

bool ModUpdates::run(Instance& inst, const LauncherSettings& settings, QString& err, const std::atomic_bool* cancel)
{
    QDir(stagingDir(inst)).removeRecursively();
    QList<Change> changes;
    if (!findChanges(inst, changes, err, cancel))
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
        tasks << DownloadTask{c.to.url, stagingDir(inst) + "/" + c.to.filename, c.to.sha1, c.to.size};
    QDir().mkpath(stagingDir(inst));
    if (!Downloader::run(tasks, {}, err, cancel) || isCancelled(cancel)
        || !Worlds::backUp(inst, settings.worldBackups, true, err, cancel)) {
        QDir(stagingDir(inst)).removeRecursively();
        return false; // no update without a way back
    }

    // Keep what is replaced.
    QDir(previousDir(inst)).removeRecursively();
    QDir().mkpath(previousDir(inst));
    QDir().mkpath(inst.modsDir());
    QJsonArray list;
    for (const Change& c : std::as_const(changes)) {
        const TrackedMod old = inst.mods.value(c.to.projectId);
        const QString jar = inst.jarOf(old);
        if (!jar.isEmpty() && !QFile::copy(jar, previousDir(inst) + "/" + old.file)) {
            err = "Could not keep " + jar;
            QDir(stagingDir(inst)).removeRecursively();
            return false;
        }
        QJsonObject o{{"project", c.to.projectId}, {"newFile", c.to.filename}, {"newVersion", c.to.versionId},
                      {"newNumber", c.to.versionNumber}};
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
        TrackedMod t = inst.mods.value(c.to.projectId);
        const QString jar = inst.jarOf(t);
        const QString target = inst.modsDir() + "/" + c.to.filename + (jar.endsWith(".disabled") ? ".disabled" : "");
        if (!jar.isEmpty())
            QFile::remove(jar);
        QFile::remove(target); // a stray copy
        if (!QFile::rename(stagingDir(inst) + "/" + c.to.filename, target)) {
            QStringList undone;
            QString ignored;
            undo(inst, undone, ignored);
            err = "Could not install " + target;
            return false;
        }
        t.file = c.to.filename;
        t.versionId = c.to.versionId;
        t.managed = t.managed || c.managed;
        t.automatic = c.automatic;
        t.deps = c.to.requiredIds();
        inst.mods.insert(c.to.projectId, t);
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
        const TrackedMod now = inst.mods.value(project);
        // Removed or replaced by the player since: theirs stays. (A half-done update isn't in the list yet.)
        if (!half && now.versionId != c["newVersion"].toString())
            continue;
        const QString target = inst.modsDir() + "/" + newFile;
        const bool off = QFileInfo::exists(target + ".disabled")
                         || (hadOld && QFileInfo::exists(inst.modsDir() + "/" + old.file + ".disabled"));
        if (hadOld) {
            const QString kept = previousDir(inst) + "/" + old.file;
            if (!QFileInfo::exists(kept)) {
                ok = false;
                err = "The previous " + old.file + " is missing.";
                continue;
            }
            // The old file is in place before the new one goes.
            const QString back = inst.modsDir() + "/" + old.file + (off ? ".disabled" : "");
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
            inst.mods.insert(project, old);
        } else {
            QFile::remove(target);
            QFile::remove(target + ".disabled");
            inst.mods.remove(project);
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
