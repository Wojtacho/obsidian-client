#include "Common.h"

#include <QCoreApplication>
#include <QCryptographicHash>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonDocument>
#include <QSaveFile>
#include <QThread>

void runInBackground(std::function<void()> fn)
{
    QThread* t = QThread::create(std::move(fn));
    QObject::connect(t, &QThread::finished, t, &QObject::deleteLater);
    t->start();
}

void runOnMain(std::function<void()> fn)
{
    QMetaObject::invokeMethod(QCoreApplication::instance(), std::move(fn), Qt::QueuedConnection);
}

QString sha1Hex(const QByteArray& data)
{
    return QString::fromLatin1(QCryptographicHash::hash(data, QCryptographicHash::Sha1).toHex());
}

QString sha1OfFile(const QString& path)
{
    QFile f(path);
    if (!f.open(QIODevice::ReadOnly))
        return {};
    QCryptographicHash h(QCryptographicHash::Sha1);
    h.addData(&f);
    return QString::fromLatin1(h.result().toHex());
}

QJsonObject readJsonFile(const QString& path, bool* ok)
{
    if (ok) *ok = false;
    QFile f(path);
    if (!f.open(QIODevice::ReadOnly))
        return {};
    QJsonParseError pe;
    QJsonDocument doc = QJsonDocument::fromJson(f.readAll(), &pe);
    if (pe.error != QJsonParseError::NoError || !doc.isObject())
        return {};
    if (ok) *ok = true;
    return doc.object();
}

bool writeJsonFile(const QString& path, const QJsonObject& obj)
{
    QDir().mkpath(QFileInfo(path).absolutePath());
    QSaveFile f(path);
    if (!f.open(QIODevice::WriteOnly))
        return false;
    f.write(QJsonDocument(obj).toJson(QJsonDocument::Indented));
    return f.commit();
}

bool moveToTrash(const QString& path, QString& err)
{
    if (QFile::moveToTrash(path))
        return true;
    err = "Could not move " + QFileInfo(path).fileName() + " to the trash.";
    return false;
}
