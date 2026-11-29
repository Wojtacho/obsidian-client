#include "AppCore.h"
#include "Common.h"
#include "MicrosoftAuth.h"
#include "MsLoginDialog.h"
#include "Pages.h"
#include "Theme.h"
#include "Widgets.h"

#include <QCheckBox>
#include <QComboBox>
#include <QDateTime>
#include <QHBoxLayout>
#include <QInputDialog>
#include <QLabel>
#include <QLineEdit>
#include <QMessageBox>
#include <QPushButton>
#include <QVBoxLayout>

static QString avatarUrl(const Account& a)
{
    return QStringLiteral("https://crafatar.com/avatars/%1?size=64&overlay").arg(a.uuid);
}

// ------------------------------------------------------------ AccountsDialog

AccountsDialog::AccountsDialog(AppCore* core, QWidget* parent) : QDialog(parent), m_core(core)
{
    setWindowTitle("Accounts");
    setMinimumWidth(500);
    auto* lay = new QVBoxLayout(this);
    lay->setContentsMargins(24, 22, 24, 22);
    lay->setSpacing(14);
    lay->addWidget(Ui::label("Accounts", "h2"));
    lay->addWidget(Ui::label("Pick who you play as. Microsoft accounts can join online servers.", "muted"));

    auto* listBox = new QWidget;
    m_list = new QVBoxLayout(listBox);
    m_list->setContentsMargins(0, 0, 0, 0);
    m_list->setSpacing(8);
    lay->addWidget(listBox);

    auto* btns = new QHBoxLayout;
    auto* ms = Ui::button("Add Microsoft account", "microsoft", "primary");
    ms->setIcon(Theme::icon("microsoft", Theme::Text, 18));
    auto* off = Ui::button("Add offline account", "user");
    connect(ms, &QPushButton::clicked, this, &AccountsDialog::addMicrosoft);
    connect(off, &QPushButton::clicked, this, &AccountsDialog::addOffline);
    btns->addWidget(ms);
    btns->addWidget(off);
    btns->addStretch();
    auto* close = Ui::button("Done");
    connect(close, &QPushButton::clicked, this, &QDialog::accept);
    btns->addWidget(close);
    lay->addSpacing(6);
    lay->addLayout(btns);

    connect(core, &AppCore::accountsChanged, this, &AccountsDialog::rebuild);
    rebuild();
}

void AccountsDialog::rebuild()
{
    while (QLayoutItem* item = m_list->takeAt(0)) {
        if (QWidget* w = item->widget()) {
            w->hide();
            w->deleteLater();
        }
        delete item;
    }
    auto& accs = m_core->accounts.accounts;
    if (accs.isEmpty()) {
        auto* empty = Ui::label("No accounts yet. Add one below to start playing.", "muted");
        empty->setAlignment(Qt::AlignCenter);
        empty->setMinimumHeight(70);
        m_list->addWidget(empty);
    }
    for (int i = 0; i < accs.size(); ++i) {
        const Account& a = accs[i];
        const bool active = i == m_core->accounts.selected;
        auto* row = Ui::card();
        if (active)
            row->setStyleSheet("QFrame { border-color: #6b45b8; background: #1d1630; }");
        auto* rl = new QHBoxLayout(row);
        rl->setContentsMargins(14, 10, 12, 10);
        rl->setSpacing(12);

        auto* av = new QLabel;
        av->setFixedSize(40, 40);
        av->setPixmap(Theme::rounded(Theme::iconPixmap("user", Theme::Muted, 40), 40, 8));
        ImageCache::instance()->load(avatarUrl(a), av, [av](const QPixmap& pm) { av->setPixmap(Theme::rounded(pm, 40, 8)); });
        rl->addWidget(av);

        auto* text = new QVBoxLayout;
        text->setSpacing(1);
        text->addWidget(Ui::label(a.username, "h3"));
        text->addWidget(Ui::label(a.isMicrosoft() ? "Microsoft account" : "Offline account", "muted"));
        rl->addLayout(text, 1);

        if (active) {
            rl->addWidget(Ui::label("ACTIVE", "badge"));
        } else {
            auto* use = Ui::button("Use");
            connect(use, &QPushButton::clicked, this, [this, i] {
                m_core->accounts.selected = i;
                m_core->saveAccounts();
            });
            rl->addWidget(use);
        }
        auto* edit = Ui::iconButton("edit", a.isMicrosoft() ? "Change Minecraft name" : "Change username");
        connect(edit, &QPushButton::clicked, this, [this, i] { rename(i); });
        rl->addWidget(edit);
        auto* del = Ui::iconButton("trash", "Remove account");
        connect(del, &QPushButton::clicked, this, [this, i] {
            auto& list = m_core->accounts.accounts;
            if (i >= list.size())
                return;
            if (QMessageBox::question(this, "Remove account", "Remove " + list[i].username + " from Obsidian Client?")
                != QMessageBox::Yes)
                return;
            list.removeAt(i);
            int& sel = m_core->accounts.selected;
            if (sel == i)
                sel = list.isEmpty() ? -1 : 0;
            else if (sel > i)
                --sel;
            m_core->saveAccounts();
        });
        rl->addWidget(del);
        m_list->addWidget(row);
    }
}

static void storeAccount(AppCore* core, const Account& acc, int index = -1)
{
    auto& list = core->accounts.accounts;
    int target = index;
    if (target < 0)
        for (int i = 0; i < list.size(); ++i)
            if (list[i].type == acc.type && list[i].uuid == acc.uuid)
                target = i;
    if (target >= 0 && target < list.size()) {
        list[target] = acc;
    } else {
        list << acc;
        target = int(list.size()) - 1;
    }
    core->accounts.selected = target;
    core->saveAccounts();
}

void AccountsDialog::addMicrosoft()
{
    if (m_core->settings.clientId.isEmpty()) {
        QMessageBox::information(this, "Azure client ID needed",
                                 "Microsoft login needs an Azure application (client) ID.\n\n"
                                 "Paste it in Settings → Microsoft login, then try again.");
        return;
    }
    MsLoginDialog dlg(m_core->settings.clientId, this);
    if (dlg.exec() == QDialog::Accepted) {
        storeAccount(m_core, dlg.account());
        emit m_core->notice("Signed in as " + dlg.account().username);
    }
}

void AccountsDialog::addOffline()
{
    bool ok = false;
    const QString name = QInputDialog::getText(this, "Offline account", "Username (3–16 letters, digits or _):",
                                               QLineEdit::Normal, "Player", &ok).trimmed();
    if (!ok)
        return;
    if (!Account::isValidName(name)) {
        QMessageBox::warning(this, "Invalid username", "Use 3–16 characters: letters, digits and underscore.");
        return;
    }
    storeAccount(m_core, Account::makeOffline(name));
}

void AccountsDialog::rename(int index)
{
    auto& list = m_core->accounts.accounts;
    if (index < 0 || index >= list.size())
        return;
    Account acc = list[index];
    bool ok = false;

    if (!acc.isMicrosoft()) {
        const QString name = QInputDialog::getText(this, "Change username",
            "New username.\nNote: offline worlds identify you by name, so a new name starts with a fresh inventory.",
            QLineEdit::Normal, acc.username, &ok).trimmed();
        if (!ok || name == acc.username)
            return;
        if (!Account::isValidName(name)) {
            QMessageBox::warning(this, "Invalid username", "Use 3–16 characters: letters, digits and underscore.");
            return;
        }
        storeAccount(m_core, Account::makeOffline(name), index);
        return;
    }

    const QString name = QInputDialog::getText(this, "Change Minecraft name",
        "New Minecraft: Java Edition name.\nThis changes your real Mojang profile and is allowed once every 30 days.",
        QLineEdit::Normal, acc.username, &ok).trimmed();
    if (!ok || name == acc.username)
        return;
    if (!Account::isValidName(name)) {
        QMessageBox::warning(this, "Invalid name", "Use 3–16 characters: letters, digits and underscore.");
        return;
    }
    if (QMessageBox::warning(this, "Confirm name change",
                             QStringLiteral("Change your Minecraft name from %1 to %2?").arg(acc.username, name),
                             QMessageBox::Yes | QMessageBox::No) != QMessageBox::Yes)
        return;

    AppCore* core = m_core;
    const QString clientId = core->settings.clientId;
    emit core->notice("Changing name…");
    runInBackground([core, acc, name, index, clientId]() mutable {
        QString err;
        bool ok = true;
        if (acc.expiresAt < QDateTime::currentSecsSinceEpoch() + 300)
            ok = MsAuth::refreshAccount(clientId, acc, err);
        if (ok)
            ok = MsAuth::changeProfileName(acc, name, err);
        runOnMain([core, acc, ok, err, index] {
            if (!ok) {
                emit core->error("Name change failed", err);
                return;
            }
            storeAccount(core, acc, index);
            emit core->notice("Your Minecraft name is now " + acc.username);
        });
    });
}

// ------------------------------------------------------ CreateInstanceDialog

CreateInstanceDialog::CreateInstanceDialog(AppCore* core, QWidget* parent) : QDialog(parent), m_core(core)
{
    setWindowTitle("New instance");
    setMinimumWidth(460);
    auto* lay = new QVBoxLayout(this);
    lay->setContentsMargins(24, 22, 24, 22);
    lay->setSpacing(10);
    lay->addWidget(Ui::label("Create an instance", "h2"));
    lay->addWidget(Ui::label("A separate Minecraft with its own worlds, settings and mods.", "muted"));
    lay->addSpacing(8);

    lay->addWidget(Ui::label("Name", "h3"));
    m_name = new QLineEdit;
    connect(m_name, &QLineEdit::textEdited, this, [this] { m_nameEdited = !m_name->text().isEmpty(); });
    lay->addWidget(m_name);

    lay->addSpacing(4);
    lay->addWidget(Ui::label("Loader", "h3"));
    auto* loaders = new QHBoxLayout;
    m_fabric = Ui::button("Fabric", "box", "pill");
    m_vanilla = Ui::button("Vanilla", "cpu", "pill");
    for (auto* b : {m_fabric, m_vanilla}) {
        b->setCheckable(true);
        b->setAutoExclusive(true);
        loaders->addWidget(b);
        connect(b, &QPushButton::toggled, this, [this](bool on) {
            if (on)
                refillVersions();
        });
    }
    loaders->addStretch();
    lay->addLayout(loaders);
    m_hint = Ui::label("", "faint");
    lay->addWidget(m_hint);

    lay->addSpacing(4);
    lay->addWidget(Ui::label("Minecraft version", "h3"));
    auto* vrow = new QHBoxLayout;
    m_version = new QComboBox;
    m_version->setMaxVisibleItems(16);
    m_snapshots = new QCheckBox("Show snapshots");
    vrow->addWidget(m_version, 1);
    vrow->addWidget(m_snapshots);
    lay->addLayout(vrow);
    connect(m_version, &QComboBox::currentIndexChanged, this, &CreateInstanceDialog::autoName);
    connect(m_snapshots, &QCheckBox::toggled, this, &CreateInstanceDialog::refillVersions);
    connect(core, &AppCore::versionsLoaded, this, &CreateInstanceDialog::refillVersions);

    lay->addSpacing(14);
    auto* btns = new QHBoxLayout;
    btns->addStretch();
    auto* cancel = Ui::button("Cancel");
    auto* create = Ui::button("Create", "plus", "primary");
    create->setDefault(true);
    connect(cancel, &QPushButton::clicked, this, &QDialog::reject);
    connect(create, &QPushButton::clicked, this, [this] {
        const QString version = m_version->currentData().toString();
        const QString name = m_name->text().trimmed();
        if (version.isEmpty()) {
            QMessageBox::information(this, "No version", "Pick a Minecraft version (the list may still be loading).");
            return;
        }
        if (name.isEmpty()) {
            QMessageBox::information(this, "No name", "Give your instance a name.");
            return;
        }
        m_created = m_core->createInstance(name, version, m_fabric->isChecked() ? "fabric" : "vanilla");
        accept();
    });
    btns->addWidget(cancel);
    btns->addWidget(create);
    lay->addLayout(btns);

    m_fabric->setChecked(true);
}

void CreateInstanceDialog::refillVersions()
{
    const bool fabric = m_fabric->isChecked();
    m_hint->setText(fabric ? "Lets you add mods from Modrinth or your own .jar files."
                           : "Plain Minecraft exactly as Mojang ships it, no mods.");
    const QString keep = m_version->currentData().toString();
    QSignalBlocker block(m_version);
    m_version->clear();
    if (m_core->versions.isEmpty()) {
        m_version->addItem("Loading versions…");
        m_version->setEnabled(false);
        return;
    }
    m_version->setEnabled(true);
    for (const auto& v : m_core->versions) {
        const bool release = v.type == "release";
        if (!release && !(m_snapshots->isChecked() && v.type == "snapshot"))
            continue;
        if (fabric && !m_core->fabricVersions.isEmpty() && !m_core->fabricVersions.contains(v.id))
            continue;
        m_version->addItem(release ? v.id : v.id + "  (snapshot)", v.id);
    }
    const int i = m_version->findData(keep);
    m_version->setCurrentIndex(i >= 0 ? i : 0);
    autoName();
}

void CreateInstanceDialog::autoName()
{
    if (m_nameEdited)
        return;
    const QString v = m_version->currentData().toString();
    if (!v.isEmpty())
        m_name->setText((m_fabric->isChecked() ? "Fabric " : "Vanilla ") + v);
}
