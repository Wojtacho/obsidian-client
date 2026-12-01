#pragma once

// Microsoft -> Xbox Live -> XSTS -> Minecraft authentication chain.
// All functions are blocking; call them from a background thread.

#include "Account.h"

#include <QString>
#include <atomic>

namespace MsAuth {

struct DeviceCode {
    QString deviceCode;
    QString userCode;
    QString verificationUri;
    QString message;
    int interval = 5;
    int expiresIn = 900;
};

bool requestDeviceCode(const QString& clientId, DeviceCode& out, QString& err);

// Polls until the user finishes signing in in the browser (or cancel is set).
bool pollForToken(const QString& clientId, const DeviceCode& dc, const std::atomic_bool& cancel,
                  QString& msAccessToken, QString& msRefreshToken, QString& err);

// Turns a Microsoft access token into a Minecraft session and fills username/uuid/token in acc.
bool loginMinecraft(const QString& msAccessToken, Account& acc, QString& err);

// Uses the stored refresh token to get a fresh Minecraft token.
bool refreshAccount(const QString& clientId, Account& acc, QString& err, bool* signIn = nullptr);

// Changes the Minecraft: Java Edition profile name (real, account-wide change!).
bool changeProfileName(Account& acc, const QString& newName, QString& err);

}
