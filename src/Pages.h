#pragma once

#include "Instance.h"
#include "Modrinth.h"
#include "Widgets.h"

#include <QDialog>
#include <QWidget>

class AppCore;
class FlowLayout;
class QButtonGroup;
class QCheckBox;
class QComboBox;
class QLabel;
class QLineEdit;
class QPlainTextEdit;
class QProgressBar;
class QPushButton;
class QScrollArea;
class QSlider;
class QStackedWidget;
class QTimer;
class QVBoxLayout;

namespace PlayUi {
// Puts a Play / Cancel / Stop button into the right state for an instance.
void update(QPushButton* b, AppCore* core, const QString& instanceId, bool compact = false);
// What clicking that button should do.
void click(AppCore* core, const QString& instanceId);
}

// Art card with a Play button, used in the Library grid.
class InstanceCard : public ArtCard {
    Q_OBJECT
public:
    InstanceCard(AppCore* core, const Instance& inst, QWidget* parent = nullptr);
signals:
    void open(const QString& id);
};

// Full-bleed launch screen: the selected instance over its art, with a row of
// instance cards along the bottom.
class HomePage : public QWidget {
    Q_OBJECT
public:
    explicit HomePage(AppCore* core, QWidget* parent = nullptr);
    QImage backdrop() const { return m_backdrop; }
signals:
    void openInstance(const QString& id);
    void createInstance();
    void showLibrary();
    void backdropChanged();

protected:
    void resizeEvent(QResizeEvent* e) override;

private:
    void select(const QString& id);
    void refreshState();
    void rebuildCards();
    AppCore* m_core;
    QString m_selected;
    QImage m_backdrop;
    QLabel* m_title;
    QLabel* m_subtitle;
    QPushButton* m_play;
    QProgressBar* m_progress;
    QLabel* m_status;
    QHBoxLayout* m_cardRow;
    QList<QWidget*> m_cards;
    int m_lastCardCount = -1;
};

class LibraryPage : public QWidget {
    Q_OBJECT
public:
    explicit LibraryPage(AppCore* core, QWidget* parent = nullptr);
signals:
    void openInstance(const QString& id);
    void createInstance();

private:
    void rebuild();
    AppCore* m_core;
    QLineEdit* m_filter;
    FlowLayout* m_flow;
    QLabel* m_empty;
};

class InstancePage : public QWidget {
    Q_OBJECT
public:
    explicit InstancePage(AppCore* core, QWidget* parent = nullptr);
    void setInstance(const QString& id);
    QString instanceId() const { return m_id; }
signals:
    void back();
    void browse(const QString& instanceId);
    void deleted();

protected:
    void dragEnterEvent(QDragEnterEvent* e) override;
    void dropEvent(QDropEvent* e) override;

private:
    void refreshHeader();
    void refreshMods();
    void reloadLog();
    void showMenu();
    AppCore* m_core;
    QString m_id;
    QLabel* m_tile;
    QLabel* m_name;
    QLabel* m_meta;
    QPushButton* m_play;
    QWidget* m_progressRow;
    QLabel* m_stage;
    QProgressBar* m_progress;
    QStackedWidget* m_tabs;
    QPushButton* m_tabContent;
    QPushButton* m_tabLogs;
    QWidget* m_modsToolbar;
    QLineEdit* m_modFilter;
    QVBoxLayout* m_modList;
    QLabel* m_modsEmpty;
    QPlainTextEdit* m_log;
};

class BrowsePage : public QWidget {
    Q_OBJECT
public:
    explicit BrowsePage(AppCore* core, QWidget* parent = nullptr);
    void setTarget(const QString& instanceId);

private:
    void refreshTargets();
    void search(bool append);
    void updateRows();
    QString target() const;
    AppCore* m_core;
    QComboBox* m_targetBox;
    QLineEdit* m_query;
    QComboBox* m_sort;
    QLabel* m_count;
    QVBoxLayout* m_results;
    QPushButton* m_more;
    QTimer* m_debounce;
    int m_offset = 0;
    int m_generation = 0;
    QList<QWidget*> m_rows;
};

class SettingsPage : public QWidget {
    Q_OBJECT
public:
    explicit SettingsPage(AppCore* core, QWidget* parent = nullptr);

private:
    void save();
    AppCore* m_core;
    QLineEdit* m_clientId;
    QLineEdit* m_java;
    QSlider* m_memory;
    QLabel* m_memoryLabel;
    QLineEdit* m_jvmArgs;
    QLineEdit* m_gameDir;
};

class AccountsDialog : public QDialog {
    Q_OBJECT
public:
    explicit AccountsDialog(AppCore* core, QWidget* parent = nullptr);

private:
    void rebuild();
    void addMicrosoft();
    void addOffline();
    void rename(int index);
    AppCore* m_core;
    QVBoxLayout* m_list;
};

class CreateInstanceDialog : public QDialog {
    Q_OBJECT
public:
    explicit CreateInstanceDialog(AppCore* core, QWidget* parent = nullptr);
    QString createdId() const { return m_created; }

private:
    void refillVersions();
    void autoName();
    AppCore* m_core;
    QLineEdit* m_name;
    QPushButton* m_vanilla;
    QPushButton* m_fabric;
    QComboBox* m_version;
    QCheckBox* m_snapshots;
    QLabel* m_hint;
    bool m_nameEdited = false;
    QString m_created;
};
