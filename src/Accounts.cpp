#include "Accounts.h"
#include "Account.h"
#include "MicrosoftAuth.h"
#include "Settings.h"

#include <QDateTime>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QRegularExpression>
#include <atomic>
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

QJsonObject publicJson(const Account& a)
{
    return {{"type", a.type}, {"username", a.username}, {"uuid", a.uuid}};
}

int indexOf(const AccountStore& store, const QString& uuid)
{
    for (int i = 0; i < store.accounts.size(); ++i)
        if (store.accounts[i].uuid == uuid)
            return i;
    return -1;
}

} // namespace

int Accounts::cli(const QStringList& args)
{
    const QString cmd = args.value(0);
    AccountStore store;
    store.load();

    if (cmd == "list") {
        QJsonArray list;
        for (const Account& a : std::as_const(store.accounts))
            list.append(publicJson(a));
        const QString selected = store.selected >= 0 && store.selected < store.accounts.size()
                                     ? store.accounts[store.selected].uuid
                                     : QString();
        emitJson({{"selected", selected}, {"accounts", list}});
        return 0;
    }

    if (cmd == "select" || cmd == "remove") {
        const int i = indexOf(store, args.value(1));
        if (i < 0)
            return error("No such account.");
        if (cmd == "select") {
            store.selected = i;
        } else {
            const QString selectedUuid = store.selected >= 0 ? store.accounts[store.selected].uuid : QString();
            store.accounts.removeAt(i);
            store.selected = indexOf(store, selectedUuid);
            if (store.selected < 0 && !store.accounts.isEmpty())
                store.selected = 0;
        }
        if (!store.save())
            return error("The accounts could not be saved.");
        emitJson({{"ok", true}});
        return 0;
    }

    if (cmd == "session") {
        // Switch accounts inside the running game: select the account and give the game its session.
        // This is the one command that prints a token, and only to the game that runs it (a pipe);
        // the game was already given the same kind of token on its command line at start.
        const int i = indexOf(store, args.value(1));
        if (i < 0)
            return error("No such account.");
        Account a = store.accounts[i];
        if (a.isMicrosoft() && a.expiresAt < QDateTime::currentSecsSinceEpoch() + 300) {
            LauncherSettings settings;
            settings.load();
            QString err;
            if (!MsAuth::refreshAccount(settings.clientId, a, err)) {
                if (a.expiresAt < QDateTime::currentSecsSinceEpoch())
                    return error(err);
                // Still valid for a few minutes: use it, a later switch or start refreshes it.
            }
            store.load(); // may have changed while refreshing
            const int j = indexOf(store, a.uuid);
            if (j >= 0)
                store.accounts[j] = a;
        }
        store.selected = indexOf(store, a.uuid);
        if (!store.save())
            return error("The accounts could not be saved.");
        emitJson({{"ok", true},
                  {"session",
                   QJsonObject{{"type", a.type},
                               {"username", a.username},
                               {"uuid", a.uuid},
                               {"accessToken", a.isMicrosoft() ? a.accessToken : QStringLiteral("0")},
                               {"xuid", a.isMicrosoft() ? a.xuid : QString()}}}});
        return 0;
    }

    if (cmd == "add-offline") {
        const QString name = args.value(1).trimmed();
        if (!Account::isValidName(name))
            return error("Use 3 to 16 letters, numbers or underscores.");
        const Account a = Account::makeOffline(name);
        int i = indexOf(store, a.uuid);
        if (i < 0) {
            store.accounts << a;
            i = int(store.accounts.size()) - 1;
        }
        store.selected = i;
        if (!store.save())
            return error("The accounts could not be saved.");
        emitJson({{"ok", true}, {"account", publicJson(a)}});
        return 0;
    }

    if (cmd == "client-id") {
        LauncherSettings settings;
        settings.load();
        emitJson({{"clientId", settings.clientId}});
        return 0;
    }

    if (cmd == "set-client-id") {
        const QString id = args.value(1).trimmed();
        // Azure "Application (client) ID": a GUID. Empty clears it.
        static const QRegularExpression guid("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
        if (!id.isEmpty() && !guid.match(id).hasMatch())
            return error("That isn't an Application (client) ID. It looks like 12345678-abcd-1234-abcd-1234567890ab.");
        LauncherSettings settings;
        settings.load();
        settings.clientId = id.toLower();
        settings.save();
        emitJson({{"ok", true}});
        return 0;
    }

    if (cmd == "microsoft") {
        LauncherSettings settings;
        settings.load();
        if (settings.clientId.isEmpty())
            return error("Microsoft login needs your Azure app ID first (Account > Microsoft app ID).");
        MsAuth::DeviceCode dc;
        QString err;
        if (!MsAuth::requestDeviceCode(settings.clientId, dc, err)) {
            emitJson({{"event", "error"}, {"message", err}});
            return 1;
        }
        emitJson({{"event", "code"}, {"code", dc.userCode}, {"url", dc.verificationUri}});
        std::atomic_bool cancel{false}; // the game cancels by killing this process
        QString msAccess, msRefresh;
        Account a;
        a.type = "msa";
        if (!MsAuth::pollForToken(settings.clientId, dc, cancel, msAccess, msRefresh, err)
            || !MsAuth::loginMinecraft(msAccess, a, err)) {
            emitJson({{"event", "error"}, {"message", err}});
            return 1;
        }
        a.refreshToken = msRefresh;
        store.load(); // may have changed while waiting
        int i = indexOf(store, a.uuid);
        if (i < 0) {
            store.accounts << a;
            i = int(store.accounts.size()) - 1;
        } else {
            store.accounts[i] = a;
        }
        store.selected = i;
        if (!store.save())
            return error("The accounts could not be saved.");
        emitJson({{"event", "done"}, {"account", publicJson(a)}});
        return 0;
    }

    return error("Unknown account command: " + cmd);
}
