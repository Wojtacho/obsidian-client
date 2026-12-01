#pragma once

#include <QJsonObject>
#include <QList>
#include <QString>

struct Account {
    QString type; // "msa" or "offline"
    QString username;
    QString uuid;          // without dashes
    QString accessToken;   // Minecraft access token (msa only)
    QString refreshToken;  // Microsoft OAuth refresh token (msa only)
    QString xuid;
    qint64 expiresAt = 0;  // unix seconds when accessToken expires

    bool isMicrosoft() const { return type == QLatin1String("msa"); }
    QString displayName() const;

    QJsonObject toJson() const;
    static Account fromJson(const QJsonObject& o);
    static Account makeOffline(const QString& name);
    static QString offlineUuid(const QString& name);
    static bool isValidName(const QString& name);
};

class AccountStore {
public:
    QList<Account> accounts;
    int selected = -1;

    void load();
    bool save() const;
    static QString filePath();
    static QString backupPath(); // a second copy of the last saved state

private:
    mutable bool m_damaged = false; // the file was there but could not be read: kept aside, never overwritten
};
