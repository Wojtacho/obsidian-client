#include "Worlds.h"

#include <QDateTime>
#include <QDir>
#include <QDirIterator>
#include <QFile>
#include <QFileInfo>
#include <QRegularExpression>
#include <QStorageInfo>

namespace {

const QString kFormat = QStringLiteral("yyyy-MM-dd_HH-mm-ss");

struct Tree {
    QStringList files; // relative
    QDateTime newest;
    qint64 size = 0;
};

Tree scan(const QString& dir)
{
    Tree t;
    QDirIterator it(dir, QDir::Files | QDir::Hidden | QDir::NoSymLinks, QDirIterator::Subdirectories);
    const QDir base(dir);
    while (it.hasNext()) {
        it.next();
        const QFileInfo fi = it.fileInfo();
        if (fi.fileName() == "session.lock")
            continue;
        t.files << base.relativeFilePath(fi.filePath());
        t.size += fi.size();
        if (!t.newest.isValid() || fi.lastModified() > t.newest)
            t.newest = fi.lastModified();
    }
    return t;
}

// Oldest first. Only folders this code (or a restore) made.
QStringList backupsIn(const QString& dir)
{
    static const QRegularExpression re("^\\d{4}-\\d\\d-\\d\\d_\\d\\d-\\d\\d-\\d\\d$");
    return QDir(dir).entryList(QDir::Dirs | QDir::NoDotAndDotDot | QDir::NoSymLinks, QDir::Name).filter(re);
}

bool copyTree(const QString& from, const QString& to, const Tree& t, QString& err, const std::atomic_bool* cancel)
{
    for (const QString& f : t.files) {
        if (cancel && *cancel) {
            err = "Cancelled";
            return false;
        }
        const QString target = to + "/" + f;
        if (!QDir().mkpath(QFileInfo(target).path()) || !QFile::copy(from + "/" + f, target)) { // clones on btrfs
            err = "Could not back up " + from + "/" + f;
            return false;
        }
    }
    return true;
}

} // namespace

bool Worlds::backUp(const Instance& inst, int keep, bool force, QString& err, const std::atomic_bool* cancel)
{
    if (keep <= 0)
        return true;
    bool ok = true;
    const QString saves = inst.dir + "/saves", backups = inst.dir + "/world-backups";
    for (const QString& world : QDir(saves).entryList(QDir::Dirs | QDir::NoDotAndDotDot)) {
        const QString from = saves + "/" + world, dir = backups + "/" + world;
        if (!QFileInfo::exists(from + "/level.dat"))
            continue;
        const QStringList have = backupsIn(dir);
        const Tree t = scan(from);
        if (!have.isEmpty()) {
            // A backup's files are written after the world's, so a newer level.dat means nothing changed since.
            const QDateTime last = QFileInfo(dir + "/" + have.last() + "/level.dat").lastModified();
            if (last.isValid() && last > t.newest)
                continue;
            const QDateTime when = QDateTime::fromString(have.last(), kFormat);
            if (!force && when.isValid() && when.secsTo(QDateTime::currentDateTime()) < 20 * 3600)
                continue;
        }
        const QStorageInfo disk(inst.dir);
        if (disk.isValid() && disk.fileSystemType() != "btrfs" && disk.bytesAvailable() < t.size + (1LL << 30)) {
            err = "Not enough disk space to back up " + world;
            ok = false;
            continue;
        }
        // A hidden folder until it is complete.
        const QString partial = dir + "/.partial";
        QDir(partial).removeRecursively();
        QString e;
        QDir().mkpath(partial);
        const QString name = QDateTime::currentDateTime().toString(kFormat);
        if (!copyTree(from, partial, t, e, cancel) || !QDir().rename(partial, dir + "/" + name)) {
            QDir(partial).removeRecursively();
            err = e.isEmpty() ? "Could not back up " + world : e;
            if (cancel && *cancel)
                return false;
            ok = false;
            continue;
        }
        QStringList all = backupsIn(dir);
        while (all.size() > keep)
            QDir(dir + "/" + all.takeFirst()).removeRecursively();
    }
    return ok;
}
