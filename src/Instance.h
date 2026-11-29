#pragma once

#include <QHash>
#include <QImage>
#include <QJsonObject>
#include <QList>
#include <QString>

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

    bool isFabric() const { return loader == "fabric"; }
    QString loaderLabel() const { return isFabric() ? "Fabric" : "Vanilla"; }
    QString modsDir() const { return dir + "/mods"; }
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
