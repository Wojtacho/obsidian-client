#include "MicrosoftAuth.h"
#include "Http.h"

#include <QDateTime>
#include <QJsonArray>
#include <QJsonDocument>
#include <QThread>

namespace {

const QString kScope = "XboxLive.signin offline_access";
const QUrl kDeviceCodeUrl("https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode");
const QUrl kTokenUrl("https://login.microsoftonline.com/consumers/oauth2/v2.0/token");
const QUrl kXblUrl("https://user.auth.xboxlive.com/user/authenticate");
const QUrl kXstsUrl("https://xsts.auth.xboxlive.com/xsts/authorize");
const QUrl kMcLoginUrl("https://api.minecraftservices.com/authentication/login_with_xbox");
const QString kMcProfileUrl = "https://api.minecraftservices.com/minecraft/profile";

QString oauthError(const HttpResponse& r)
{
    QJsonObject o = r.json();
    if (o.contains("error_description"))
        return o["error_description"].toString();
    if (o.contains("error"))
        return o["error"].toString();
    return r.errorText();
}

HttpHeaders bearer(const QString& token)
{
    return {{"Authorization", "Bearer " + token.toUtf8()}};
}

QString jwtClaim(const QString& jwt, const QString& claim)
{
    QStringList parts = jwt.split('.');
    if (parts.size() < 2)
        return {};
    QByteArray payload = QByteArray::fromBase64(parts[1].toLatin1(),
                                                QByteArray::Base64UrlEncoding);
    QJsonValue v = QJsonDocument::fromJson(payload).object().value(claim);
    return v.isString() ? v.toString() : (v.isDouble() ? QString::number(qint64(v.toDouble())) : QString());
}

QString xstsErrorText(qint64 xerr)
{
    switch (xerr) {
    case 2148916233LL: return "This Microsoft account has no Xbox profile. Sign in once at minecraft.net to create one.";
    case 2148916235LL: return "Xbox Live is not available in your country.";
    case 2148916236LL:
    case 2148916237LL: return "The account needs adult verification (South Korea).";
    case 2148916238LL: return "This is a child account; it must be added to a Microsoft Family by an adult.";
    default: return QStringLiteral("XSTS authorization failed (XErr %1).").arg(xerr);
    }
}

} // namespace

bool MsAuth::requestDeviceCode(const QString& clientId, DeviceCode& dc, QString& err)
{
    if (clientId.trimmed().isEmpty()) {
        err = "No Azure client ID configured (Settings tab).";
        return false;
    }
    HttpResponse r = Http::postForm(kDeviceCodeUrl, {{"client_id", clientId.trimmed()}, {"scope", kScope}});
    if (!r.ok()) {
        err = "Could not start Microsoft login: " + oauthError(r);
        return false;
    }
    QJsonObject o = r.json();
    dc.deviceCode = o["device_code"].toString();
    dc.userCode = o["user_code"].toString();
    dc.verificationUri = o["verification_uri"].toString("https://www.microsoft.com/link");
    dc.message = o["message"].toString();
    dc.interval = qMax(1, o["interval"].toInt(5));
    dc.expiresIn = o["expires_in"].toInt(900);
    return !dc.deviceCode.isEmpty();
}

bool MsAuth::pollForToken(const QString& clientId, const DeviceCode& dc, const std::atomic_bool& cancel,
                          QString& accessToken, QString& refreshToken, QString& err)
{
    int interval = dc.interval;
    const qint64 deadline = QDateTime::currentSecsSinceEpoch() + dc.expiresIn;
    while (true) {
        for (int i = 0; i < interval * 10; ++i) {
            if (cancel) {
                err = "Cancelled";
                return false;
            }
            QThread::msleep(100);
        }
        if (QDateTime::currentSecsSinceEpoch() > deadline) {
            err = "The login code expired. Please try again.";
            return false;
        }
        HttpResponse r = Http::postForm(kTokenUrl, {
            {"grant_type", "urn:ietf:params:oauth:grant-type:device_code"},
            {"client_id", clientId.trimmed()},
            {"device_code", dc.deviceCode},
        });
        QJsonObject o = r.json();
        if (r.ok()) {
            accessToken = o["access_token"].toString();
            refreshToken = o["refresh_token"].toString();
            return true;
        }
        const QString e = o["error"].toString();
        if (e == "authorization_pending")
            continue;
        if (e == "slow_down") {
            interval += 5;
            continue;
        }
        if (e.isEmpty() && r.status == 0)
            continue; // transient network error, keep trying
        err = "Microsoft login failed: " + oauthError(r);
        return false;
    }
}

bool MsAuth::loginMinecraft(const QString& msAccessToken, Account& acc, QString& err)
{
    // 1. Xbox Live user token
    HttpResponse xbl = Http::postJson(kXblUrl, {
        {"Properties", QJsonObject{
            {"AuthMethod", "RPS"},
            {"SiteName", "user.auth.xboxlive.com"},
            {"RpsTicket", "d=" + msAccessToken},
        }},
        {"RelyingParty", "http://auth.xboxlive.com"},
        {"TokenType", "JWT"},
    });
    if (!xbl.ok()) {
        err = "Xbox Live authentication failed: " + xbl.errorText();
        return false;
    }
    const QString xblToken = xbl.json()["Token"].toString();

    // 2. XSTS token for Minecraft services
    HttpResponse xsts = Http::postJson(kXstsUrl, {
        {"Properties", QJsonObject{
            {"SandboxId", "RETAIL"},
            {"UserTokens", QJsonArray{xblToken}},
        }},
        {"RelyingParty", "rp://api.minecraftservices.com/"},
        {"TokenType", "JWT"},
    });
    if (!xsts.ok()) {
        QJsonObject o = xsts.json();
        err = o.contains("XErr") ? xstsErrorText(qint64(o["XErr"].toDouble()))
                                 : "XSTS authorization failed: " + xsts.errorText();
        return false;
    }
    QJsonObject xo = xsts.json();
    const QString xstsToken = xo["Token"].toString();
    const QString uhs = xo["DisplayClaims"].toObject()["xui"].toArray().first().toObject()["uhs"].toString();

    // 3. Minecraft access token
    HttpResponse mc = Http::postJson(kMcLoginUrl, {
        {"identityToken", QStringLiteral("XBL3.0 x=%1;%2").arg(uhs, xstsToken)},
    });
    if (!mc.ok()) {
        err = "Minecraft login failed: " + mc.errorText();
        if (mc.status == 403)
            err += "\n\nYour Azure app is probably not approved for the Minecraft API yet. "
                   "See README.md (\"Microsoft login\").";
        return false;
    }
    QJsonObject mo = mc.json();
    acc.accessToken = mo["access_token"].toString();
    acc.expiresAt = QDateTime::currentSecsSinceEpoch() + mo["expires_in"].toInt(86400);
    acc.xuid = jwtClaim(acc.accessToken, "xuid");

    // 4. Profile (also proves ownership of Java Edition)
    HttpResponse prof = Http::get(QUrl(kMcProfileUrl), bearer(acc.accessToken));
    if (prof.status == 404) {
        err = "This Microsoft account does not own Minecraft: Java Edition (or has no profile name yet).";
        return false;
    }
    if (!prof.ok()) {
        err = "Could not fetch the Minecraft profile: " + prof.errorText();
        return false;
    }
    QJsonObject po = prof.json();
    acc.type = "msa";
    acc.uuid = po["id"].toString();
    acc.username = po["name"].toString();
    return true;
}

bool MsAuth::refreshAccount(const QString& clientId, Account& acc, QString& err, bool* signIn)
{
    if (signIn)
        *signIn = acc.refreshToken.isEmpty();
    if (acc.refreshToken.isEmpty()) {
        err = "No refresh token stored; please remove and re-add the account.";
        return false;
    }
    HttpResponse r = Http::postForm(kTokenUrl, {
        {"grant_type", "refresh_token"},
        {"client_id", clientId.trimmed()},
        {"refresh_token", acc.refreshToken},
        {"scope", kScope},
    });
    if (r.status == 0 || r.status >= 500) { // the account itself may be fine
        err = r.status == 0 ? QStringLiteral("Microsoft could not be reached (%1).").arg(r.errorText())
                            : QStringLiteral("Microsoft's sign-in has a problem (HTTP %1).").arg(r.status);
        return false;
    }
    if (!r.ok()) {
        if (signIn)
            *signIn = true;
        err = "Your Microsoft session expired, please log in again (" + oauthError(r) + ").";
        return false;
    }
    QJsonObject o = r.json();
    Account updated = acc;
    if (o.contains("refresh_token"))
        updated.refreshToken = o["refresh_token"].toString();
    if (!loginMinecraft(o["access_token"].toString(), updated, err))
        return false;
    acc = updated;
    return true;
}

bool MsAuth::changeProfileName(Account& acc, const QString& newName, QString& err)
{
    HttpHeaders auth = bearer(acc.accessToken);

    HttpResponse elig = Http::get(QUrl(kMcProfileUrl + "/namechange"), auth);
    if (elig.ok() && !elig.json()["nameChangeAllowed"].toBool(true)) {
        err = "Mojang does not allow a name change on this account right now (30-day cooldown).";
        return false;
    }

    HttpResponse avail = Http::get(QUrl(kMcProfileUrl + "/name/" + newName + "/available"), auth);
    if (avail.ok()) {
        const QString st = avail.json()["status"].toString();
        if (st == "DUPLICATE") { err = "That name is already taken."; return false; }
        if (st == "NOT_ALLOWED") { err = "That name is not allowed."; return false; }
    }

    HttpResponse r = Http::send("PUT", QUrl(kMcProfileUrl + "/name/" + newName), {}, auth);
    if (!r.ok()) {
        switch (r.status) {
        case 400: err = "Invalid name."; break;
        case 403: err = "Name change not allowed (cooldown or name unavailable)."; break;
        case 429: err = "Too many requests, try again later."; break;
        default: err = "Name change failed: " + r.errorText();
        }
        return false;
    }
    acc.username = r.json()["name"].toString(newName);
    return true;
}
