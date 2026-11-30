#include "ModsCli.h"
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
    return !t.file.isEmpty()
           && (QFileInfo::exists(inst.modsDir() + "/" + t.file) || QFileInfo::exists(inst.modsDir() + "/" + t.file + ".disabled"));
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
            if (cmd == "remove") {
                if (!QFile::remove(m.path))
                    return error("Could not delete " + m.baseName);
                for (auto it = inst.mods.begin(); it != inst.mods.end();)
                    it = it->file == file ? inst.mods.erase(it) : std::next(it);
                saveMods(inst);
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
