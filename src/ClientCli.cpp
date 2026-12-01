#include "ClientCli.h"
#include "Common.h"
#include "Game.h"
#include "Http.h"
#include "ModUpdates.h"
#include "Modrinth.h"
#include "Settings.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <cstdio>

namespace {

void emitJson(const QJsonObject& o)
{
    fputs(QJsonDocument(o).toJson(QJsonDocument::Compact).constData(), stdout);
    fputc('\n', stdout);
    fflush(stdout);
}

int error(const QString& message)
{
    emitJson({{"ok", false}, {"error", message}});
    return 1;
}

int done()
{
    emitJson({{"ok", true}});
    return 0;
}

void savePacks(const Instance& inst)
{
    InstanceManager mgr;
    mgr.setBaseDir(LauncherSettings::instancesDir());
    mgr.load();
    if (Instance* cur = mgr.find(inst.id)) {
        Instance updated = *cur;
        updated.packs = inst.packs;
        mgr.save(updated);
    }
}

// Moves dir/name to the trash. Names from the game are plain names; anything else is refused.
bool toTrash(const QString& dir, const QString& name, QString& err)
{
    if (name.isEmpty() || name.contains('/') || name.startsWith('.')) {
        err = "Not a file name: " + name;
        return false;
    }
    const QString path = dir + "/" + name;
    if (!QFileInfo::exists(path) && !QFileInfo(path).isSymLink()) {
        err = name + " no longer exists.";
        return false;
    }
    return moveToTrash(path, err);
}

} // namespace

int ClientCli::textures(const QStringList& args)
{
    const QString cmd = args.value(0);
    InstanceLock lock;
    if ((cmd == "install" || cmd == "remove") && !lock.take())
        return error("Another install is still running. Try again in a moment.");
    Instance inst = Game::obsidianInstance();
    const QString dir = inst.packsDir();
    const auto present = [&](const TrackedMod& t) { return !t.file.isEmpty() && QFileInfo::exists(dir + "/" + t.file); };

    if (cmd == "search") {
        QList<Modrinth::Project> found;
        int total = 0;
        QString err;
        const QString query = args.value(1).trimmed();
        if (!Modrinth::search(query, inst.mcVersion, query.isEmpty() ? Modrinth::Sort::Downloads : Modrinth::Sort::Relevance,
                              args.value(2).toInt(), found, total, err, true))
            return error(err);
        QJsonArray list;
        for (const auto& p : std::as_const(found))
            list.append(QJsonObject{{"id", p.id}, {"title", p.title}, {"author", p.author}, {"description", p.description},
                                    {"icon", p.iconUrl}, {"downloads", double(p.downloads)},
                                    {"file", present(inst.packs.value(p.id)) ? inst.packs.value(p.id).file : QString()}});
        emitJson({{"total", total}, {"mods", list}});
        return 0;
    }

    if (cmd == "install") {
        const QString id = args.value(1);
        if (id.isEmpty())
            return error("No texture pack given.");
        TrackedMod t = inst.packs.value(id);
        if (present(t))
            return error("Already installed.");
        Modrinth::VersionFile vf;
        QString err;
        if (!Modrinth::latestVersion(id, inst.mcVersion, vf, err, nullptr, true))
            return error(err);
        if (QFileInfo::exists(dir + "/" + vf.filename))
            return error("There already is a " + vf.filename + " in the resource packs folder.");
        QDir().mkpath(dir);
        if (!Downloader::run({DownloadTask{vf.url, dir + "/" + vf.filename, vf.sha1, vf.size}}, {}, err))
            return error(err);
        t.file = vf.filename;
        t.versionId = vf.versionId;
        inst.packs.insert(vf.projectId, t);
        savePacks(inst);
        emitJson({{"ok", true}, {"file", vf.filename}});
        return 0;
    }

    if (cmd == "remove") {
        QString err;
        if (!toTrash(dir, args.value(1), err))
            return error(err);
        for (auto it = inst.packs.begin(); it != inst.packs.end();)
            it = it->file == args.value(1) ? inst.packs.erase(it) : std::next(it);
        savePacks(inst);
        return done();
    }
    return error("Unknown textures command: " + cmd);
}

int ClientCli::settings(const QStringList& args)
{
    const QString cmd = args.value(0);
    LauncherSettings s;
    s.load();
    const Instance inst = Game::obsidianInstance();

    if (cmd == "get") {
        emitJson({{"ok", true},
                  {"memory", s.memoryChoice},
                  {"memoryAuto", LauncherSettings::defaultMemoryMb()},
                  {"memoryTotal", LauncherSettings::totalMemoryMb()},
                  {"autoUpdate", s.autoUpdate},
                  {"worldBackups", s.worldBackups},
                  {"updateError", readJsonFile(inst.dir + "/.obsidian/update-status.json")["error"].toString()},
                  {"update", ModUpdates::info(inst)},
                  {"repair", readJsonFile(inst.dir + "/.obsidian/repair-status.json")}});
        return 0;
    }
    if (cmd == "set") {
        const QString key = args.value(1);
        bool ok = false;
        const int v = args.value(2).toInt(&ok);
        if (!ok)
            return error("Not a number: " + args.value(2));
        if (key == "memory") {
            if (v != 0 && (v < 1024 || (LauncherSettings::totalMemoryMb() > 0 && v > LauncherSettings::totalMemoryMb())))
                return error("This computer can't give Minecraft that much memory.");
            s.memoryChoice = v;
        } else if (key == "autoUpdate") {
            s.autoUpdate = v != 0;
        } else if (key == "worldBackups") {
            s.worldBackups = qBound(0, v, 50);
        } else {
            return error("Unknown setting: " + key);
        }
        s.save();
        return done();
    }
    if (cmd == "undo-update") {
        if (ModUpdates::info(inst).isEmpty())
            return error("There is no update to undo.");
        QFile f(ModUpdates::undoRequestFile(inst));
        return f.open(QIODevice::WriteOnly) ? done() : error("Could not write " + f.fileName());
    }
    if (cmd == "repair") { // the files are in use now: at the next start
        QFile f(Game::repairRequestFile(inst));
        return f.open(QIODevice::WriteOnly) ? done() : error("Could not write " + f.fileName());
    }
    if (cmd == "keep-update") {
        QFile::remove(ModUpdates::undoRequestFile(inst));
        return done();
    }
    return error("Unknown settings command: " + cmd);
}

int ClientCli::trash(const QStringList& args)
{
    const Instance inst = Game::obsidianInstance();
    QString err;
    bool ok = false;
    if (args.value(0) == "screenshot")
        ok = toTrash(inst.dir + "/screenshots", args.value(1), err);
    else if (args.value(0) == "backup" && !args.value(1).contains('/') && !args.value(1).startsWith('.') && !args.value(1).isEmpty())
        ok = toTrash(inst.dir + "/world-backups/" + args.value(1), args.value(2), err);
    else
        err = "Unknown trash command.";
    return ok ? done() : error(err);
}
