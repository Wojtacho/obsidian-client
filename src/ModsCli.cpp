#include "ModsCli.h"
#include "Common.h"
#include "Game.h"
#include "Http.h"
#include "Instance.h"
#include "Modrinth.h"
#include "Settings.h"

#include <QCryptographicHash>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QImage>
#include <QSet>
#include <QStandardPaths>
#include <QUrl>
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

QSet<QString> jarsIn(const QString& dir)
{
    const QStringList l = QDir(dir).entryList({"*.jar"}, QDir::Files);
    return QSet<QString>(l.begin(), l.end());
}

bool present(const Instance& inst, const TrackedMod& t)
{
    return inst.present(t);
}

// The project whose jar this is; "" for jars that don't come from Modrinth.
QString projectOf(const Instance& inst, const QString& file)
{
    for (auto it = inst.mods.begin(); it != inst.mods.end(); ++it)
        if (it->file == file)
            return it.key();
    return {};
}

// File names of enabled mods that need the project.
QStringList neededBy(const Instance& inst, const QString& project, bool enabledOnly)
{
    QStringList l;
    for (auto it = inst.mods.begin(); it != inst.mods.end(); ++it) {
        const QString jar = inst.jarOf(*it);
        if (it.key() != project && it->deps.contains(project) && !jar.isEmpty() && !(enabledOnly && jar.endsWith(".disabled")))
            l << it->file;
    }
    return l;
}

// Reads the instance again and stores only the mod list, so nothing saved meanwhile is lost.
void saveMods(const Instance& inst)
{
    InstanceManager mgr;
    mgr.setBaseDir(LauncherSettings::instancesDir());
    mgr.load();
    if (Instance* cur = mgr.find(inst.id)) {
        Instance updated = *cur;
        updated.mods = inst.mods;
        mgr.save(updated);
    }
}

} // namespace

int ModsCli::run(const QStringList& args)
{
    const QString cmd = args.value(0);
    InstanceLock lock;
    if (QStringList{"install", "remove", "enable", "disable"}.contains(cmd) && !lock.take())
        return error("Another install is still running. Try again in a moment.");
    Instance inst = Game::obsidianInstance();

    if (cmd == "search") {
        QList<Modrinth::Project> found;
        int total = 0;
        QString err;
        const QString query = args.value(1).trimmed();
        if (!Modrinth::search(query, inst.mcVersion, query.isEmpty() ? Modrinth::Sort::Downloads : Modrinth::Sort::Relevance,
                              args.value(2).toInt(), found, total, err))
            return error(err);
        QJsonArray list;
        for (const auto& p : std::as_const(found))
            list.append(QJsonObject{{"id", p.id}, {"slug", p.slug}, {"title", p.title}, {"author", p.author},
                                    {"description", p.description}, {"icon", p.iconUrl}, {"downloads", double(p.downloads)},
                                    {"installed", present(inst, inst.mods.value(p.id))}});
        emitJson({{"total", total}, {"mods", list}});
        return 0;
    }

    if (cmd == "icons") { // Minecraft only reads PNG; Modrinth's icons are mostly WebP
        const QString dir = QStandardPaths::writableLocation(QStandardPaths::GenericCacheLocation) + "/ObsidianClient/mod-icons";
        QDir().mkpath(dir);
        QJsonObject icons;
        for (const QString& url : args.mid(1)) {
            if (!url.startsWith("https://cdn.modrinth.com/"))
                continue;
            const QString file = dir + "/" + QCryptographicHash::hash(url.toUtf8(), QCryptographicHash::Sha1).toHex() + ".png";
            if (!QFileInfo::exists(file)) {
                const HttpResponse r = Http::get(QUrl(url));
                const QImage img = r.ok() ? QImage::fromData(r.body) : QImage();
                if (img.isNull()
                    || !img.convertToFormat(QImage::Format_RGBA8888)
                            .scaled(64, 64, Qt::IgnoreAspectRatio, Qt::SmoothTransformation)
                            .save(file, "PNG"))
                    continue;
            }
            icons.insert(url, file);
        }
        emitJson({{"icons", icons}});
        return 0;
    }

    if (cmd == "installed") {
        QJsonArray list;
        for (const ModFile& m : InstanceManager::listMods(inst)) {
            const bool own = m.managed || m.baseName == "obsidian-core.jar";
            list.append(QJsonObject{{"id", m.modId}, {"title", m.name}, {"version", m.version}, {"description", m.description},
                                    {"file", m.baseName}, {"enabled", m.enabled}, {"managed", own}});
        }
        emitJson({{"mods", list}});
        return 0;
    }

    if (cmd == "install") {
        const QString id = args.value(1);
        if (id.isEmpty())
            return error("No mod given.");
        if (present(inst, inst.mods.value(id)))
            return error("Already installed.");
        const QSet<QString> before = jarsIn(inst.modsDir());
        QString err;
        const bool ok = Modrinth::install(inst, id, false, [](const QString&) {}, err);
        const QSet<QString> added = jarsIn(inst.modsDir()) - before;
        if (!ok) { // don't leave half of a mod behind
            for (const QString& f : added)
                QFile::remove(inst.modsDir() + "/" + f);
            return error(err);
        }
        saveMods(inst);
        QJsonArray files;
        for (const QString& f : added)
            files.append(f);
        emitJson({{"ok", true}, {"files", files}});
        return 0;
    }

    if (cmd == "remove" || cmd == "enable" || cmd == "disable") {
        const QString file = args.value(1);
        for (const ModFile& m : InstanceManager::listMods(inst)) { // only files that really are in the mods folder
            if (m.baseName != file)
                continue;
            if (m.managed || m.baseName == "obsidian-core.jar")
                return error("This mod is part of Obsidian Client.");
            const QString project = projectOf(inst, file);
            if (cmd != "enable" && !project.isEmpty()) {
                const QStringList needed = neededBy(inst, project, cmd == "disable");
                if (!needed.isEmpty())
                    return error(m.name + " is needed by " + needed.join(", ") + ".");
            }
            if (cmd == "remove") {
                QString err;
                if (!moveToTrash(m.path, err))
                    return error(err);
                inst.mods.remove(project);
                // Mods that were only installed for it go too.
                QJsonArray also;
                for (bool again = true; again;) {
                    again = false;
                    for (auto it = inst.mods.begin(); it != inst.mods.end(); ++it) {
                        if (!it->automatic || it->managed || !neededBy(inst, it.key(), false).isEmpty())
                            continue;
                        const QString jar = inst.jarOf(*it);
                        if (!jar.isEmpty() && !moveToTrash(jar, err))
                            continue;
                        also.append(it->file);
                        inst.mods.erase(it);
                        again = true;
                        break;
                    }
                }
                saveMods(inst);
                emitJson({{"ok", true}, {"also", also}});
                return 0;
            } else {
                QString err;
                if (!InstanceManager::setModEnabled(m, cmd == "enable", err))
                    return error(err);
            }
            emitJson({{"ok", true}});
            return 0;
        }
        return error("No such mod.");
    }
    return error("Unknown mods command: " + cmd);
}
