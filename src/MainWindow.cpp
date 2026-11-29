#include "MainWindow.h"
#include "Common.h"
#include "MicrosoftAuth.h"
#include "MsLoginDialog.h"

#include <QCheckBox>
#include <QCloseEvent>
#include <QComboBox>
#include <QDateTime>
#include <QDesktopServices>
#include <QDir>
#include <QFileDialog>
#include <QFormLayout>
#include <QGroupBox>
#include <QHBoxLayout>
#include <QInputDialog>
#include <QLabel>
#include <QLineEdit>
#include <QMessageBox>
#include <QPlainTextEdit>
#include <QProcess>
#include <QProgressBar>
#include <QPushButton>
#include <QRegularExpression>
#include <QSpinBox>
#include <QTabWidget>
#include <QUrl>
#include <QVBoxLayout>

MainWindow::MainWindow(QWidget* parent) : QMainWindow(parent)
{
    m_settings.load();
    m_accounts.load();

    setWindowTitle("Obsidian Client");
    resize(820, 620);

    auto* tabs = new QTabWidget;
    tabs->addTab(buildPlayTab(), "Play");
    tabs->addTab(buildSettingsTab(), "Settings");
    setCentralWidget(tabs);

    refreshAccountsUi();
    refreshVersions();
}

MainWindow::~MainWindow()
{
    m_cancel = true;
}

// ---------------------------------------------------------------------------
// UI construction

QWidget* MainWindow::buildPlayTab()
{
    auto* page = new QWidget;

    // Account
    auto* accGroup = new QGroupBox("Account");
    m_accountBox = new QComboBox;
    m_accountBox->setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
    auto* addMs = new QPushButton("Add Microsoft…");
    auto* addOff = new QPushButton("Add offline…");
    m_removeBtn = new QPushButton("Remove");
    m_usernameEdit = new QLineEdit;
    m_usernameEdit->setMaxLength(16);
    m_usernameEdit->setPlaceholderText("3–16 characters: letters, digits, _");
    m_usernameBtn = new QPushButton("Change username");
    m_accountInfo = new QLabel;
    m_accountInfo->setWordWrap(true);
    m_accountInfo->setStyleSheet("color: gray;");

    auto* accRow = new QHBoxLayout;
    accRow->addWidget(m_accountBox, 1);
    accRow->addWidget(addMs);
    accRow->addWidget(addOff);
    accRow->addWidget(m_removeBtn);
    auto* nameRow = new QHBoxLayout;
    nameRow->addWidget(new QLabel("Username:"));
    nameRow->addWidget(m_usernameEdit, 1);
    nameRow->addWidget(m_usernameBtn);
    auto* accLay = new QVBoxLayout(accGroup);
    accLay->addLayout(accRow);
    accLay->addLayout(nameRow);
    accLay->addWidget(m_accountInfo);

    connect(m_accountBox, &QComboBox::currentIndexChanged, this, &MainWindow::onAccountSelected);
    connect(addMs, &QPushButton::clicked, this, &MainWindow::addMicrosoftAccount);
    connect(addOff, &QPushButton::clicked, this, &MainWindow::addOfflineAccount);
    connect(m_removeBtn, &QPushButton::clicked, this, &MainWindow::removeAccount);
    connect(m_usernameBtn, &QPushButton::clicked, this, [this] {
        const int i = m_accountBox->currentIndex();
        if (i >= 0 && m_accounts.accounts[i].isMicrosoft())
            changeMicrosoftName();
        else
            applyUsername();
    });
    connect(m_usernameEdit, &QLineEdit::returnPressed, m_usernameBtn, &QPushButton::click);

    // Version
    auto* verGroup = new QGroupBox("Version");
    m_versionBox = new QComboBox;
    m_versionBox->setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
    m_versionBox->setMaxVisibleItems(20);
    auto* refreshBtn = new QPushButton("Refresh");
    m_cbReleases = new QCheckBox("Releases");
    m_cbSnapshots = new QCheckBox("Snapshots");
    m_cbOld = new QCheckBox("Old beta/alpha");
    m_cbInstalled = new QCheckBox("Installed / modded");
    m_cbReleases->setChecked(m_settings.showReleases);
    m_cbSnapshots->setChecked(m_settings.showSnapshots);
    m_cbOld->setChecked(m_settings.showOld);
    m_cbInstalled->setChecked(m_settings.showInstalled);

    auto* verRow = new QHBoxLayout;
    verRow->addWidget(m_versionBox, 1);
    verRow->addWidget(refreshBtn);
    auto* filterRow = new QHBoxLayout;
    for (auto* cb : {m_cbReleases, m_cbSnapshots, m_cbOld, m_cbInstalled}) {
        filterRow->addWidget(cb);
        connect(cb, &QCheckBox::toggled, this, [this] {
            saveSettingsFromUi();
            populateVersions();
        });
    }
    filterRow->addStretch();
    auto* verLay = new QVBoxLayout(verGroup);
    verLay->addLayout(verRow);
    verLay->addLayout(filterRow);
    connect(refreshBtn, &QPushButton::clicked, this, &MainWindow::refreshVersions);
    connect(m_versionBox, &QComboBox::activated, this, [this] { saveSettingsFromUi(); });

    // Log + play
    m_log = new QPlainTextEdit;
    m_log->setReadOnly(true);
    m_log->setMaximumBlockCount(5000);
    m_log->setFont(QFontDatabase::systemFont(QFontDatabase::FixedFont));
    m_status = new QLabel("Ready");
    m_progress = new QProgressBar;
    m_progress->setRange(0, 1);
    m_progress->setValue(0);
    m_playBtn = new QPushButton("PLAY");
    m_playBtn->setMinimumSize(160, 48);
    QFont pf = m_playBtn->font();
    pf.setPointSize(pf.pointSize() + 5);
    pf.setBold(true);
    m_playBtn->setFont(pf);
    connect(m_playBtn, &QPushButton::clicked, this, &MainWindow::onPlayClicked);

    auto* bottom = new QHBoxLayout;
    auto* progLay = new QVBoxLayout;
    progLay->addWidget(m_status);
    progLay->addWidget(m_progress);
    bottom->addLayout(progLay, 1);
    bottom->addWidget(m_playBtn);

    auto* lay = new QVBoxLayout(page);
    lay->addWidget(accGroup);
    lay->addWidget(verGroup);
    lay->addWidget(new QLabel("Log:"));
    lay->addWidget(m_log, 1);
    lay->addLayout(bottom);
    return page;
}

QWidget* MainWindow::buildSettingsTab()
{
    auto* page = new QWidget;
    auto* form = new QFormLayout;

    m_gameDirEdit = new QLineEdit(m_settings.gameDir);
    auto* gameDirBtn = new QPushButton("Browse…");
    auto* openDirBtn = new QPushButton("Open");
    auto* gameDirRow = new QHBoxLayout;
    gameDirRow->addWidget(m_gameDirEdit, 1);
    gameDirRow->addWidget(gameDirBtn);
    gameDirRow->addWidget(openDirBtn);
    form->addRow("Game directory:", gameDirRow);
    connect(gameDirBtn, &QPushButton::clicked, this, [this] {
        QString d = QFileDialog::getExistingDirectory(this, "Game directory", m_gameDirEdit->text());
        if (!d.isEmpty()) {
            m_gameDirEdit->setText(d);
            saveSettingsFromUi();
            refreshVersions();
        }
    });
    connect(openDirBtn, &QPushButton::clicked, this, [this] {
        QDir().mkpath(m_gameDirEdit->text());
        QDesktopServices::openUrl(QUrl::fromLocalFile(m_gameDirEdit->text()));
    });
    connect(m_gameDirEdit, &QLineEdit::editingFinished, this, [this] {
        saveSettingsFromUi();
        refreshVersions();
    });

    m_javaEdit = new QLineEdit(m_settings.javaPath);
    m_javaEdit->setPlaceholderText("Automatic (downloads the right Java for each version)");
    auto* javaBtn = new QPushButton("Browse…");
    auto* javaRow = new QHBoxLayout;
    javaRow->addWidget(m_javaEdit, 1);
    javaRow->addWidget(javaBtn);
    form->addRow("Java executable:", javaRow);
    connect(javaBtn, &QPushButton::clicked, this, [this] {
        QString f = QFileDialog::getOpenFileName(this, "Java executable", "/usr/lib/jvm");
        if (!f.isEmpty()) {
            m_javaEdit->setText(f);
            saveSettingsFromUi();
        }
    });

    m_memorySpin = new QSpinBox;
    m_memorySpin->setRange(512, 65536);
    m_memorySpin->setSingleStep(512);
    m_memorySpin->setSuffix(" MB");
    m_memorySpin->setValue(m_settings.memoryMb);
    form->addRow("Maximum memory:", m_memorySpin);

    m_jvmArgsEdit = new QLineEdit(m_settings.extraJvmArgs);
    m_jvmArgsEdit->setPlaceholderText("e.g. -XX:+UseG1GC");
    form->addRow("Extra JVM arguments:", m_jvmArgsEdit);

    m_clientIdEdit = new QLineEdit(m_settings.clientId);
    m_clientIdEdit->setPlaceholderText("xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx");
    form->addRow("Azure client ID:", m_clientIdEdit);
    auto* help = new QLabel(
        "Microsoft login needs your own Azure app registration (free): "
        "<a href=\"https://portal.azure.com/#view/Microsoft_AAD_RegisteredApps/ApplicationsListBlade\">Azure portal</a> → "
        "App registrations → New, supported accounts: <i>personal Microsoft accounts</i>, "
        "then enable <i>Allow public client flows</i> under Authentication. "
        "New apps must also be approved for the Minecraft API via "
        "<a href=\"https://aka.ms/mce-reviewappid\">this form</a>. See README.md.");
    help->setWordWrap(true);
    help->setOpenExternalLinks(true);
    form->addRow("", help);

    for (auto* e : {m_javaEdit, m_jvmArgsEdit, m_clientIdEdit})
        connect(e, &QLineEdit::editingFinished, this, &MainWindow::saveSettingsFromUi);
    connect(m_memorySpin, &QSpinBox::valueChanged, this, &MainWindow::saveSettingsFromUi);

    auto* lay = new QVBoxLayout(page);
    lay->addLayout(form);
    lay->addStretch();
    return page;
}

void MainWindow::saveSettingsFromUi()
{
    m_settings.gameDir = m_gameDirEdit->text().trimmed().isEmpty() ? LauncherSettings::defaultGameDir()
                                                                   : m_gameDirEdit->text().trimmed();
    m_settings.javaPath = m_javaEdit->text().trimmed();
    m_settings.memoryMb = m_memorySpin->value();
    m_settings.extraJvmArgs = m_jvmArgsEdit->text().trimmed();
    m_settings.clientId = m_clientIdEdit->text().trimmed();
    m_settings.showReleases = m_cbReleases->isChecked();
    m_settings.showSnapshots = m_cbSnapshots->isChecked();
    m_settings.showOld = m_cbOld->isChecked();
    m_settings.showInstalled = m_cbInstalled->isChecked();
    if (!m_versionBox->currentData().toString().isEmpty())
        m_settings.lastVersion = m_versionBox->currentData().toString();
    m_settings.save();
}

// ---------------------------------------------------------------------------
// Accounts

void MainWindow::refreshAccountsUi()
{
    QSignalBlocker block(m_accountBox);
    m_accountBox->clear();
    for (const auto& a : m_accounts.accounts)
        m_accountBox->addItem(a.displayName());
    m_accountBox->setCurrentIndex(m_accounts.selected);
    onAccountSelected(m_accounts.selected);
}

void MainWindow::onAccountSelected(int index)
{
    const bool valid = index >= 0 && index < m_accounts.accounts.size();
    m_removeBtn->setEnabled(valid);
    m_usernameEdit->setEnabled(valid);
    m_usernameBtn->setEnabled(valid);
    if (!valid) {
        m_usernameEdit->clear();
        m_accountInfo->setText("No account yet. Add a Microsoft account (online play) or an offline account (singleplayer / LAN).");
        return;
    }
    if (m_accounts.selected != index) {
        m_accounts.selected = index;
        m_accounts.save();
    }
    const Account& a = m_accounts.accounts[index];
    m_usernameEdit->setText(a.username);
    if (a.isMicrosoft()) {
        m_usernameEdit->setReadOnly(true);
        m_usernameBtn->setText("Change Minecraft name…");
        m_accountInfo->setText("Microsoft account · UUID " + a.uuid);
    } else {
        m_usernameEdit->setReadOnly(false);
        m_usernameBtn->setText("Change username");
        m_accountInfo->setText("Offline account · works in singleplayer and on offline-mode/LAN servers · UUID " + a.uuid);
    }
}

void MainWindow::storeAccount(int index, const Account& acc)
{
    // Replace an existing account with the same identity, or insert.
    int target = index;
    if (target < 0) {
        for (int i = 0; i < m_accounts.accounts.size(); ++i)
            if (m_accounts.accounts[i].type == acc.type && m_accounts.accounts[i].uuid == acc.uuid)
                target = i;
    }
    if (target >= 0 && target < m_accounts.accounts.size()) {
        m_accounts.accounts[target] = acc;
    } else {
        m_accounts.accounts.push_back(acc);
        target = m_accounts.accounts.size() - 1;
    }
    m_accounts.selected = target;
    m_accounts.save();
    refreshAccountsUi();
}

void MainWindow::addMicrosoftAccount()
{
    saveSettingsFromUi();
    if (m_settings.clientId.isEmpty()) {
        QMessageBox::information(this, "Azure client ID needed",
            "Microsoft login requires an Azure application (client) ID.\n\n"
            "Open the Settings tab, paste your client ID, and try again. "
            "README.md explains how to create one.");
        return;
    }
    MsLoginDialog dlg(m_settings.clientId, this);
    if (dlg.exec() == QDialog::Accepted) {
        storeAccount(-1, dlg.account());
        appendLog("Logged in as " + dlg.account().username);
    }
}

void MainWindow::addOfflineAccount()
{
    bool ok = false;
    const QString name = QInputDialog::getText(this, "Offline account", "Username:", QLineEdit::Normal, "Player", &ok).trimmed();
    if (!ok)
        return;
    if (!Account::isValidName(name)) {
        QMessageBox::warning(this, "Invalid username", "Use 3–16 characters: letters, digits and underscore.");
        return;
    }
    storeAccount(-1, Account::makeOffline(name));
}

void MainWindow::removeAccount()
{
    const int i = m_accountBox->currentIndex();
    if (i < 0)
        return;
    if (QMessageBox::question(this, "Remove account", "Remove " + m_accounts.accounts[i].username + " from the launcher?")
        != QMessageBox::Yes)
        return;
    m_accounts.accounts.removeAt(i);
    m_accounts.selected = m_accounts.accounts.isEmpty() ? -1 : 0;
    m_accounts.save();
    refreshAccountsUi();
}

void MainWindow::applyUsername()
{
    const int i = m_accountBox->currentIndex();
    if (i < 0)
        return;
    const QString name = m_usernameEdit->text().trimmed();
    if (!Account::isValidName(name)) {
        QMessageBox::warning(this, "Invalid username", "Use 3–16 characters: letters, digits and underscore.");
        return;
    }
    // Note: the offline UUID is derived from the name, so changing the name gives a new player identity in worlds.
    storeAccount(i, Account::makeOffline(name));
    appendLog("Offline username set to " + name);
}

void MainWindow::changeMicrosoftName()
{
    const int i = m_accountBox->currentIndex();
    if (i < 0 || m_busy)
        return;
    Account acc = m_accounts.accounts[i];
    bool ok = false;
    const QString name = QInputDialog::getText(this, "Change Minecraft name",
        "New Minecraft: Java Edition name.\nThis is a REAL change on your Mojang profile and can only be done once every 30 days.",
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

    setBusy(true);
    setStatus("Changing name…", 0, 0);
    const QString clientId = m_settings.clientId;
    runInBackground([this, i, acc, name, clientId]() mutable {
        QString err;
        bool ok = true;
        if (acc.expiresAt < QDateTime::currentSecsSinceEpoch() + 300)
            ok = MsAuth::refreshAccount(clientId, acc, err);
        if (ok)
            ok = MsAuth::changeProfileName(acc, name, err);
        runOnMain([this, i, acc, ok, err] {
            setBusy(false);
            setStatus("Ready", 0, 1);
            if (!ok) {
                QMessageBox::warning(this, "Name change failed", err);
                return;
            }
            storeAccount(i, acc);
            appendLog("Minecraft name changed to " + acc.username);
        });
    });
}

// ---------------------------------------------------------------------------
// Versions

void MainWindow::refreshVersions()
{
    m_installed = GameInstaller::scanInstalled(m_settings.gameDir);
    populateVersions();
    setStatus("Loading version list…", 0, 0);
    runInBackground([this] {
        QString err;
        QList<VersionEntry> list = GameInstaller::fetchManifest(err);
        runOnMain([this, list, err] {
            if (!m_busy)
                setStatus("Ready", 0, 1);
            if (list.isEmpty()) {
                appendLog("Could not load the version list (" + err + "). Only installed versions are shown.");
                return;
            }
            m_remote = list;
            m_manifest.clear();
            for (const auto& v : m_remote)
                m_manifest.insert(v.id, v);
            populateVersions();
        });
    });
}

void MainWindow::populateVersions()
{
    QSet<QString> installedIds;
    for (const auto& v : m_installed)
        installedIds.insert(v.id);

    QList<VersionEntry> shown;
    QSet<QString> ids;
    if (m_cbInstalled->isChecked()) {
        for (const auto& v : m_installed)
            if (!m_manifest.contains(v.id)) { // modded / custom versions
                shown << v;
                ids.insert(v.id);
            }
    }
    for (const auto& v : m_remote) {
        const bool want = (v.type == "release" && m_cbReleases->isChecked())
                          || (v.type == "snapshot" && m_cbSnapshots->isChecked())
                          || (v.type.startsWith("old_") && m_cbOld->isChecked())
                          || (installedIds.contains(v.id) && m_cbInstalled->isChecked());
        if (want && !ids.contains(v.id)) {
            shown << v;
            ids.insert(v.id);
        }
    }
    std::stable_sort(shown.begin(), shown.end(), [](const VersionEntry& a, const VersionEntry& b) {
        return a.releaseTime > b.releaseTime;
    });

    const QString keep = m_versionBox->currentData().toString().isEmpty() ? m_settings.lastVersion
                                                                          : m_versionBox->currentData().toString();
    QSignalBlocker block(m_versionBox);
    m_versionBox->clear();
    for (const auto& v : shown) {
        QString label = v.id;
        QString type = v.type;
        if (type == "old_beta") type = "beta";
        else if (type == "old_alpha") type = "alpha";
        if (type != "release")
            label += "   [" + type + "]";
        if (installedIds.contains(v.id))
            label += "   ✓ installed";
        m_versionBox->addItem(label, v.id);
    }
    const int idx = m_versionBox->findData(keep);
    m_versionBox->setCurrentIndex(idx >= 0 ? idx : 0);
}

// ---------------------------------------------------------------------------
// Launching

void MainWindow::setBusy(bool busy)
{
    m_busy = busy;
    m_playBtn->setText(busy ? "CANCEL" : "PLAY");
    m_accountBox->setEnabled(!busy);
    m_versionBox->setEnabled(!busy);
}

void MainWindow::appendLog(const QString& text)
{
    m_log->appendPlainText(text);
}

void MainWindow::setStatus(const QString& stage, int done, int total)
{
    if (total > 0) {
        m_status->setText(QStringLiteral("%1 (%2/%3)").arg(stage).arg(done).arg(total));
        m_progress->setRange(0, total);
        m_progress->setValue(done);
    } else {
        m_status->setText(stage);
        m_progress->setRange(0, 0); // busy indicator
    }
    if (stage == "Ready") {
        m_progress->setRange(0, 1);
        m_progress->setValue(done);
    }
}

void MainWindow::onPlayClicked()
{
    if (m_busy) {
        m_cancel = true;
        m_status->setText("Cancelling…");
        return;
    }
    if (m_process && m_process->state() != QProcess::NotRunning) {
        QMessageBox::information(this, "Already running", "The game is already running.");
        return;
    }
    const int ai = m_accountBox->currentIndex();
    if (ai < 0) {
        QMessageBox::information(this, "No account", "Add an account first.");
        return;
    }
    const QString versionId = m_versionBox->currentData().toString();
    if (versionId.isEmpty()) {
        QMessageBox::information(this, "No version", "Pick a version first.");
        return;
    }
    saveSettingsFromUi();

    LaunchRequest req;
    req.versionId = versionId;
    req.gameDir = m_settings.gameDir;
    req.javaPath = m_settings.javaPath;
    req.memoryMb = m_settings.memoryMb;
    req.extraJvmArgs = m_settings.extraJvmArgs;
    req.manifest = m_manifest;
    Account acc = m_accounts.accounts[ai];
    const QString clientId = m_settings.clientId;

    m_cancel = false;
    setBusy(true);
    appendLog(QStringLiteral("=== Preparing %1 for %2 ===").arg(versionId, acc.username));

    runInBackground([this, req, acc, ai, clientId]() mutable {
        auto log = [this](const QString& s) { runOnMain([this, s] { appendLog(s); }); };
        auto fail = [this](const QString& e) {
            runOnMain([this, e] {
                setBusy(false);
                setStatus("Ready", 0, 1);
                appendLog("ERROR: " + e);
                if (e != "Cancelled")
                    QMessageBox::warning(this, "Launch failed", e);
            });
        };

        QString err;
        if (acc.isMicrosoft() && acc.expiresAt < QDateTime::currentSecsSinceEpoch() + 300) {
            log("Refreshing Microsoft session…");
            runOnMain([this] { setStatus("Refreshing Microsoft session", 0, 0); });
            if (!MsAuth::refreshAccount(clientId, acc, err)) {
                fail(err);
                return;
            }
            runOnMain([this, ai, acc] { storeAccount(ai, acc); });
        }
        req.account = acc;

        // Progress updates can come thousands of times; only forward meaningful changes.
        auto lastPct = std::make_shared<int>(-1);
        auto lastStage = std::make_shared<QString>();
        auto progress = [this, lastPct, lastStage](const QString& stage, int done, int total) {
            const int pct = total > 0 ? done * 100 / total : -1;
            if (stage == *lastStage && pct == *lastPct && done != total)
                return;
            if (stage != *lastStage && total > 0)
                runOnMain([this, stage, total] { appendLog(QStringLiteral("%1: %2 file(s)").arg(stage).arg(total)); });
            *lastStage = stage;
            *lastPct = pct;
            runOnMain([this, stage, done, total] { setStatus(stage, done, total); });
        };

        GameInstaller installer(req, log, progress, &m_cancel);
        LaunchCommand cmd;
        if (!installer.prepare(cmd, err)) {
            fail(err);
            return;
        }
        runOnMain([this, cmd] { startGame(cmd); });
    });
}

void MainWindow::startGame(const LaunchCommand& cmd)
{
    if (m_cancel) {
        setBusy(false);
        setStatus("Ready", 0, 1);
        appendLog("Cancelled.");
        return;
    }

    // Log the command without leaking the access token.
    const int ai = m_accounts.selected;
    QString shown = cmd.program + " " + cmd.args.join(' ');
    if (ai >= 0 && !m_accounts.accounts[ai].accessToken.isEmpty())
        shown.replace(m_accounts.accounts[ai].accessToken, "<access token>");
    appendLog("Launching: " + shown);

    delete m_process;
    m_process = new QProcess(this);
    m_process->setProgram(cmd.program);
    m_process->setArguments(cmd.args);
    m_process->setWorkingDirectory(cmd.workDir);
    m_process->setProcessChannelMode(QProcess::MergedChannels);
    m_outBuf.clear();
    connect(m_process, &QProcess::readyRead, this, [this] {
        handleGameOutput(QString::fromLocal8Bit(m_process->readAll()));
    });
    connect(m_process, &QProcess::errorOccurred, this, [this](QProcess::ProcessError e) {
        if (e == QProcess::FailedToStart) {
            appendLog("ERROR: could not start Java: " + m_process->errorString());
            setBusy(false);
            setStatus("Ready", 0, 1);
        }
    });
    connect(m_process, &QProcess::started, this, [this] {
        setBusy(false);
        m_playBtn->setEnabled(false);
        setStatus("Game running", 1, 1);
    });
    connect(m_process, &QProcess::finished, this, [this](int code, QProcess::ExitStatus) {
        appendLog(QStringLiteral("=== Game exited with code %1 ===").arg(code));
        m_playBtn->setEnabled(true);
        setStatus("Ready", 0, 1);
        m_installed = GameInstaller::scanInstalled(m_settings.gameDir);
        populateVersions();
    });
    m_process->start();
}

// Minecraft's official logging config prints log4j XML events; turn them into readable lines.
void MainWindow::handleGameOutput(const QString& chunk)
{
    static const QRegularExpression attrRe(R"re((\w+)="([^"]*)")re");
    static const QRegularExpression cdataRe(R"re(<log4j:(Message|Throwable)><!\[CDATA\[(.*?)\]\]></log4j:\1>)re",
                                            QRegularExpression::DotMatchesEverythingOption);
    m_outBuf += chunk;
    while (!m_outBuf.isEmpty()) {
        const int evStart = m_outBuf.indexOf("<log4j:Event");
        if (evStart == 0 || (evStart > 0 && m_outBuf.left(evStart).trimmed().isEmpty())) {
            const int evEnd = m_outBuf.indexOf("</log4j:Event>", evStart);
            if (evEnd < 0)
                return; // wait for the rest of the event
            const QString ev = m_outBuf.mid(evStart, evEnd - evStart);
            m_outBuf.remove(0, evEnd + int(strlen("</log4j:Event>")));

            const QString header = ev.left(ev.indexOf('>'));
            QHash<QString, QString> attrs;
            for (auto it = attrRe.globalMatch(header); it.hasNext();) {
                auto m = it.next();
                attrs.insert(m.captured(1), m.captured(2));
            }
            const QString time = QDateTime::fromMSecsSinceEpoch(attrs.value("timestamp").toLongLong()).toString("HH:mm:ss");
            QString text;
            for (auto it = cdataRe.globalMatch(ev); it.hasNext();)
                text += (text.isEmpty() ? "" : "\n") + it.next().captured(2).trimmed();
            m_log->appendPlainText(QStringLiteral("[%1] [%2/%3]: %4")
                                       .arg(time, attrs.value("thread"), attrs.value("level"), text));
            continue;
        }
        // Plain text up to the next event (or the last complete line).
        int cut = evStart > 0 ? evStart : m_outBuf.lastIndexOf('\n') + 1;
        if (cut <= 0)
            return;
        for (QString line : m_outBuf.left(cut).split('\n', Qt::SkipEmptyParts)) {
            if (line.endsWith('\r'))
                line.chop(1);
            if (!line.trimmed().isEmpty())
                m_log->appendPlainText(line);
        }
        m_outBuf.remove(0, cut);
    }
}

void MainWindow::closeEvent(QCloseEvent* e)
{
    if (m_process && m_process->state() != QProcess::NotRunning) {
        if (QMessageBox::question(this, "Game running",
                                  "Minecraft is still running. Closing the launcher will also close the game. Quit anyway?")
            != QMessageBox::Yes) {
            e->ignore();
            return;
        }
        m_process->terminate();
        if (!m_process->waitForFinished(5000))
            m_process->kill();
    }
    m_cancel = true;
    e->accept();
}
