#include "Accounts.h"
#include "Account.h"
#include "MicrosoftAuth.h"
#include "Settings.h"

#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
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
        store.save();
        emitJson({{"ok", true}});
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
        store.save();
        emitJson({{"ok", true}, {"account", publicJson(a)}});
        return 0;
    }

    if (cmd == "microsoft") {
        LauncherSettings settings;
        settings.load();
        if (settings.clientId.isEmpty())
            return error("Microsoft login is not set up yet: it needs an approved Azure app ID "
                         "(run: ObsidianClient --set-client-id <id>).");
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
        store.save();
        emitJson({{"event", "done"}, {"account", publicJson(a)}});
        return 0;
    }

    return error("Unknown account command: " + cmd);
}
