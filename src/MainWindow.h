#pragma once

#include "Account.h"
#include "GameInstaller.h"
#include "Settings.h"

#include <QMainWindow>
#include <atomic>

class QCheckBox;
class QComboBox;
class QLabel;
class QLineEdit;
class QPlainTextEdit;
class QProcess;
class QProgressBar;
class QPushButton;
class QSpinBox;

class MainWindow : public QMainWindow {
    Q_OBJECT
public:
    explicit MainWindow(QWidget* parent = nullptr);
    ~MainWindow() override;

protected:
    void closeEvent(QCloseEvent* e) override;

private:
    QWidget* buildPlayTab();
    QWidget* buildSettingsTab();
    void saveSettingsFromUi();

    // accounts
    void refreshAccountsUi();
    void onAccountSelected(int index);
    void addMicrosoftAccount();
    void addOfflineAccount();
    void removeAccount();
    void applyUsername();
    void changeMicrosoftName();
    void storeAccount(int index, const Account& acc);

    // versions
    void refreshVersions();
    void populateVersions();

    // launching
    void onPlayClicked();
    void startGame(const LaunchCommand& cmd);
    void setBusy(bool busy);
    void appendLog(const QString& text);
    void handleGameOutput(const QString& chunk);
    void setStatus(const QString& stage, int done, int total);

    LauncherSettings m_settings;
    AccountStore m_accounts;
    QList<VersionEntry> m_remote;
    QList<VersionEntry> m_installed;
    QHash<QString, VersionEntry> m_manifest;
    std::atomic_bool m_cancel{false};
    bool m_busy = false;
    QProcess* m_process = nullptr;
    QString m_outBuf;

    // play tab
    QComboBox* m_accountBox;
    QLineEdit* m_usernameEdit;
    QPushButton* m_usernameBtn;
    QPushButton* m_removeBtn;
    QLabel* m_accountInfo;
    QComboBox* m_versionBox;
    QCheckBox* m_cbReleases;
    QCheckBox* m_cbSnapshots;
    QCheckBox* m_cbOld;
    QCheckBox* m_cbInstalled;
    QPlainTextEdit* m_log;
    QProgressBar* m_progress;
    QLabel* m_status;
    QPushButton* m_playBtn;

    // settings tab
    QLineEdit* m_gameDirEdit;
    QLineEdit* m_javaEdit;
    QSpinBox* m_memorySpin;
    QLineEdit* m_jvmArgsEdit;
    QLineEdit* m_clientIdEdit;
};
