#pragma once

#include <QImage>
#include <QMainWindow>

class AppCore;
class Backdrop;
class BrowsePage;
class HomePage;
class InstancePage;
class LibraryPage;
class QLabel;
class QProgressBar;
class QPushButton;
class QStackedWidget;
class QTimer;
class QToolButton;
class SettingsPage;

// Frameless main window: the art backdrop fills the whole window and the title
// bar (logo, navigation, account, window buttons) is drawn by the launcher.
class MainWindow : public QMainWindow {
    Q_OBJECT
public:
    explicit MainWindow(QWidget* parent = nullptr);

protected:
    void closeEvent(QCloseEvent* e) override;
    void resizeEvent(QResizeEvent* e) override;
    void changeEvent(QEvent* e) override;

private:
    enum Page { Home, Library, Browse, Settings, InstanceView };
    void navigate(Page p);
    void openInstance(const QString& id);
    void openBrowse(const QString& instanceId);
    void createInstance();
    void openAccounts();
    void refreshTopBar();
    void refreshAvatar();
    void toggleMaximized();
    void toast(const QString& text);
    void placeToast();

    AppCore* m_core;
    Backdrop* m_backdrop;
    QStackedWidget* m_stack;
    HomePage* m_home;
    LibraryPage* m_library;
    InstancePage* m_instance;
    BrowsePage* m_browse;
    SettingsPage* m_settings;
    QList<QPushButton*> m_nav;
    QToolButton* m_avatar;
    QPushButton* m_maxButton;
    QWidget* m_taskPill;
    QLabel* m_taskLabel;
    QProgressBar* m_taskBar;
    QWidget* m_runPill;
    QLabel* m_runLabel;
    QString m_runId;
    QLabel* m_toast;
    QTimer* m_toastTimer;
};
