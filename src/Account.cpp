#include "Account.h"
#include "Common.h"

#include <QCryptographicHash>
#include <QFile>
#include <QJsonArray>
#include <QRegularExpression>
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

void AccountStore::load()
{
    accounts.clear();
    QJsonObject root = readJsonFile(filePath());
    for (const auto& v : root["accounts"].toArray())
        accounts.push_back(Account::fromJson(v.toObject()));
    selected = root["selected"].toInt(accounts.isEmpty() ? -1 : 0);
    if (selected >= accounts.size())
        selected = accounts.isEmpty() ? -1 : 0;
}

void AccountStore::save() const
{
    QJsonArray arr;
    for (const auto& a : accounts)
        arr.append(a.toJson());
    writeJsonFile(filePath(), {{"accounts", arr}, {"selected", selected}});
    // Tokens live in this file: keep it private to the user.
    QFile::setPermissions(filePath(), QFile::ReadOwner | QFile::WriteOwner);
}
