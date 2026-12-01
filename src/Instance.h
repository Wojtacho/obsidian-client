#pragma once

#include <QHash>
#include <QImage>
#include <QJsonObject>
#include <QList>
#include <QLockFile>
#include <QString>
#include <QStringList>

// The one Minecraft version the optimized Obsidian instance runs.
inline const QString kObsidianMcVersion = "26.3";
inline const QString kObsidianInstanceId = "obsidian";

struct OptimizationMod {
    QString slug;
    QString title;
    QString blurb;
};
const QList<OptimizationMod>& obsidianMods();

struct TrackedMod {          // a mod installed from Modrinth
    QString file;            // jar file name (without ".disabled")
    QString versionId;
    bool managed = false;    // part of the Obsidian optimization set
    bool automatic = false;  // only here because another mod needs it
    QStringList deps;        // project ids it needs

    QJsonObject toJson() const;
    static TrackedMod fromJson(const QJsonObject& o);
};

struct Instance {
    QString id;              // folder name
    QString dir;             // absolute path; also the game directory
    QString name;
    QString mcVersion;
    QString loader = "vanilla"; // "vanilla" or "fabric"
    QString loaderVersion;
    bool managed = false;    // the Obsidian optimized instance
    qint64 created = 0;
    qint64 lastPlayed = 0;
    qint64 playSeconds = 0;
    QHash<QString, TrackedMod> mods; // Modrinth project id -> file
    QHash<QString, TrackedMod> packs; // the same for resource packs

    bool isFabric() const { return loader == "fabric"; }
    QString loaderLabel() const { return isFabric() ? "Fabric" : "Vanilla"; }
    QString modsDir() const { return dir + "/mods"; }
    QString packsDir() const { return dir + "/resourcepacks"; }
    // Where a tracked mod's jar is ("" when it isn't there); disabled mods end in ".disabled".
    QString jarOf(const TrackedMod& t) const;
    bool present(const TrackedMod& t) const { return !jarOf(t).isEmpty(); }
    QJsonObject toJson() const;
    static Instance fromJson(const QJsonObject& o);
};

struct ModFile {
    QString path;            // full path on disk
    QString baseName;        // file name without ".disabled"
    bool enabled = true;
    QString modId, name, version, description, authors;
    QImage icon;
    bool managed = false;    // filled by the caller from Instance::mods
};

// Held while a command changes the instance's mods or packs, so commands that run at the same time don't
// overwrite each other's changes. Read the instance after taking it.
class InstanceLock {
public:
    InstanceLock();
    bool take(int waitMs = 5 * 60 * 1000);

private:
    QLockFile m_lock;
};

class InstanceManager {
public:
    void setBaseDir(const QString& dir) { m_base = dir; }
    QString baseDir() const { return m_base; }

    void load();
    const QList<Instance>& all() const { return m_list; }
    Instance* find(const QString& id);
    void save(const Instance& inst);          // insert or update + write to disk
    Instance create(const QString& name, const QString& mcVersion, const QString& loader);
    bool remove(const QString& id, QString& err);
    void ensureObsidian();

    static QList<ModFile> listMods(const Instance& inst);
    static bool setModEnabled(const ModFile& mod, bool enabled, QString& err);

private:
    QString m_base;
    QList<Instance> m_list;
};
