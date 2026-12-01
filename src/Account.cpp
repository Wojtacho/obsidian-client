#include "Account.h"
#include "Common.h"

#include <QCryptographicHash>
#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QRegularExpression>
#include <QSaveFile>
#include <QStandardPaths>

QString Account::displayName() const
{
    return QStringLiteral("%1  (%2)").arg(username, isMicrosoft() ? "Microsoft" : "Offline");
}

QJsonObject Account::toJson() const
{
    return {
        {"type", type},
        {"username", username},
        {"uuid", uuid},
        {"accessToken", accessToken},
        {"refreshToken", refreshToken},
        {"xuid", xuid},
        {"expiresAt", double(expiresAt)},
    };
}

Account Account::fromJson(const QJsonObject& o)
{
    Account a;
    a.type = o["type"].toString("offline");
    a.username = o["username"].toString();
    a.uuid = o["uuid"].toString();
    a.accessToken = o["accessToken"].toString();
    a.refreshToken = o["refreshToken"].toString();
    a.xuid = o["xuid"].toString();
    a.expiresAt = qint64(o["expiresAt"].toDouble());
    return a;
}

// Same algorithm as Java's UUID.nameUUIDFromBytes("OfflinePlayer:" + name), used by vanilla servers.
QString Account::offlineUuid(const QString& name)
{
    QByteArray h = QCryptographicHash::hash(("OfflinePlayer:" + name).toUtf8(), QCryptographicHash::Md5);
    h[6] = char((h[6] & 0x0f) | 0x30);
    h[8] = char((h[8] & 0x3f) | 0x80);
    return QString::fromLatin1(h.toHex());
}

Account Account::makeOffline(const QString& name)
{
    Account a;
    a.type = "offline";
    a.username = name;
    a.uuid = offlineUuid(name);
    return a;
}

bool Account::isValidName(const QString& name)
{
    static const QRegularExpression re("^[A-Za-z0-9_]{3,16}$");
    return re.match(name).hasMatch();
}

QString AccountStore::filePath()
{
    return QStandardPaths::writableLocation(QStandardPaths::AppDataLocation) + "/accounts.json";
}

QString AccountStore::backupPath()
{
    return filePath() + ".bak";
}

void AccountStore::load()
{
    accounts.clear();
    bool ok = false;
    QJsonObject root = readJsonFile(filePath(), &ok);
    ok = ok && root["accounts"].isArray();
    m_damaged = !ok && QFileInfo::exists(filePath());
    if (!ok) {
        root = readJsonFile(backupPath(), &ok);
        if (!ok || !root["accounts"].isArray())
            root = {};
    }
    for (const auto& v : root["accounts"].toArray())
        accounts.push_back(Account::fromJson(v.toObject()));
    selected = root["selected"].toInt(accounts.isEmpty() ? -1 : 0);
    if (selected >= accounts.size())
        selected = accounts.isEmpty() ? -1 : 0;
}

// Tokens live in these files: they are private to the user from the moment they exist.
static bool writePrivate(const QString& path, const QByteArray& data)
{
    QDir().mkpath(QFileInfo(path).absolutePath());
    QSaveFile f(path);
    return f.open(QIODevice::WriteOnly) && f.setPermissions(QFile::ReadOwner | QFile::WriteOwner)
           && f.write(data) == data.size() && f.commit();
}

bool AccountStore::save() const
{
    QJsonArray arr;
    for (const auto& a : accounts)
        arr.append(a.toJson());
    const QByteArray data = QJsonDocument(QJsonObject{{"accounts", arr}, {"selected", selected}}).toJson();
    if (m_damaged) {
        const QString base = filePath() + ".damaged-" + QDateTime::currentDateTime().toString("yyyyMMdd-HHmmss");
        QString aside = base;
        for (int n = 2; QFileInfo::exists(aside); ++n)
            aside = base + "-" + QString::number(n);
        if (!QFile::rename(filePath(), aside))
            return false; // never overwrite what may still be recoverable
        QFile::setPermissions(aside, QFile::ReadOwner | QFile::WriteOwner);
        m_damaged = false;
    }
    if (!writePrivate(filePath(), data))
        return false;
    writePrivate(backupPath(), data);
    return true;
}
