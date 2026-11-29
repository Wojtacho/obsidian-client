#include "AppCore.h"
#include "QuickPlay.h"
#include "Art.h"
#include "GameSession.h"
#include "Pages.h"
#include "Theme.h"
#include "Widgets.h"

#include <QApplication>
#include <QClipboard>
#include <QDateTime>
#include <QDesktopServices>
#include <QDir>
#include <QDragEnterEvent>
#include <QFileDialog>
#include <QHBoxLayout>
#include <QInputDialog>
#include <QLabel>
#include <QLineEdit>
#include <QMenu>
#include <QMessageBox>
#include <QMimeData>
#include <QPlainTextEdit>
#include <QProgressBar>
#include <QPushButton>
#include <QScrollArea>
#include <QScrollBar>
#include <QStackedWidget>
#include <QUrl>
#include <QVBoxLayout>

InstancePage::InstancePage(AppCore* core, QWidget* parent) : QWidget(parent), m_core(core)
{
    setAcceptDrops(true);
    auto* lay = new QVBoxLayout(this);
    lay->setContentsMargins(32, 20, 32, 24);
    lay->setSpacing(14);

    auto* backBtn = Ui::button("Library", "back", "ghost");
    connect(backBtn, &QPushButton::clicked, this, &InstancePage::back);
    lay->addWidget(backBtn, 0, Qt::AlignLeft);

    // Header
    auto* header = Ui::card();
    auto* hl = new QHBoxLayout(header);
    hl->setContentsMargins(20, 18, 20, 18);
    hl->setSpacing(18);
    m_tile = new QLabel;
    m_tile->setFixedSize(84, 84);
    hl->addWidget(m_tile);
    auto* titles = new QVBoxLayout;
    titles->setSpacing(4);
    m_name = Ui::label("", "h1");
    m_meta = Ui::label("", "muted");
    titles->addStretch();
    titles->addWidget(m_name);
    titles->addWidget(m_meta);
    titles->addStretch();
    hl->addLayout(titles, 1);
    m_play = new QPushButton;
    m_play->setMinimumWidth(130);
    connect(m_play, &QPushButton::clicked, this, [this] { PlayUi::click(m_core, m_id); });
    auto* folder = Ui::iconButton("folder", "Open folder");
    connect(folder, &QPushButton::clicked, this, [this] {
        if (Instance* i = m_core->instance(m_id))
            QDesktopServices::openUrl(QUrl::fromLocalFile(i->dir));
    });
    auto* more = Ui::iconButton("more", "More");
    connect(more, &QPushButton::clicked, this, &InstancePage::showMenu);
    hl->addWidget(m_play);
    hl->addWidget(folder);
    hl->addWidget(more);
    lay->addWidget(header);

    // Progress while preparing
    m_progressRow = new QWidget;
    auto* pl = new QHBoxLayout(m_progressRow);
    pl->setContentsMargins(4, 0, 4, 0);
    m_stage = Ui::label("", "muted");
    m_progress = new QProgressBar;
    m_progress->setTextVisible(false);
    pl->addWidget(m_stage);
    pl->addWidget(m_progress, 1);
    lay->addWidget(m_progressRow);

    // Tabs
    auto* tabs = new QHBoxLayout;
    tabs->setSpacing(4);
    m_tabContent = Ui::button("Content", "box", "pill");
    m_tabLogs = Ui::button("Logs", "terminal", "pill");
    for (auto* b : {m_tabContent, m_tabLogs}) {
        b->setCheckable(true);
        b->setAutoExclusive(true);
        tabs->addWidget(b);
    }
    tabs->addStretch();
    lay->addLayout(tabs);

    m_tabs = new QStackedWidget;
    lay->addWidget(m_tabs, 1);

    // Content tab
    auto* contentPage = new QWidget;
    auto* cl = new QVBoxLayout(contentPage);
    cl->setContentsMargins(0, 0, 0, 0);
    cl->setSpacing(12);
    m_modsToolbar = new QWidget;
    auto* tl = new QHBoxLayout(m_modsToolbar);
    tl->setContentsMargins(0, 0, 0, 0);
    m_modFilter = new QLineEdit;
    m_modFilter->setPlaceholderText("Search installed mods…");
    m_modFilter->addAction(Theme::icon("search", Theme::Muted, 16), QLineEdit::LeadingPosition);
    m_modFilter->setMaximumWidth(300);
    connect(m_modFilter, &QLineEdit::textChanged, this, &InstancePage::refreshMods);
    auto* addFile = Ui::button("Add from file", "file-plus");
    connect(addFile, &QPushButton::clicked, this, [this] {
        const QStringList files = QFileDialog::getOpenFileNames(this, "Add mods", QDir::homePath(), "Mods (*.jar)");
        if (!files.isEmpty())
            m_core->addModFiles(m_id, files);
    });
    auto* browseBtn = Ui::button("Browse mods", "compass", "primary");
    connect(browseBtn, &QPushButton::clicked, this, [this] { emit browse(m_id); });
    tl->addWidget(m_modFilter, 1);
    tl->addStretch();
    tl->addWidget(addFile);
    tl->addWidget(browseBtn);
    cl->addWidget(m_modsToolbar);

    auto* scroll = new QScrollArea;
    scroll->setWidgetResizable(true);
    scroll->setFrameShape(QFrame::NoFrame);
    auto* listBox = new QWidget;
    m_modList = new QVBoxLayout(listBox);
    m_modList->setContentsMargins(0, 0, 6, 0);
    m_modList->setSpacing(8);
    scroll->setWidget(listBox);
    m_modsEmpty = Ui::label("", "muted");
    m_modsEmpty->setWordWrap(true);
    m_modsEmpty->setAlignment(Qt::AlignCenter);
    cl->addWidget(m_modsEmpty);
    cl->addWidget(scroll, 1);
    m_tabs->addWidget(contentPage);

    // Logs tab
    auto* logPage = new QWidget;
    auto* ll = new QVBoxLayout(logPage);
    ll->setContentsMargins(0, 0, 0, 0);
    auto* logBar = new QHBoxLayout;
    auto* copy = Ui::button("Copy", "copy");
    connect(copy, &QPushButton::clicked, this, [this] { QApplication::clipboard()->setText(m_log->toPlainText()); });
    auto* openLogs = Ui::button("Open logs folder", "folder");
    connect(openLogs, &QPushButton::clicked, this, [this] {
        if (Instance* i = m_core->instance(m_id)) {
            QDir().mkpath(i->dir + "/logs");
            QDesktopServices::openUrl(QUrl::fromLocalFile(i->dir + "/logs"));
        }
    });
    logBar->addStretch();
    logBar->addWidget(copy);
    logBar->addWidget(openLogs);
    ll->addLayout(logBar);
    m_log = new QPlainTextEdit;
    m_log->setObjectName("LogView");
    m_log->setReadOnly(true);
    m_log->setMaximumBlockCount(8000);
    m_log->setPlaceholderText("Press Play to see the game log here.");
    ll->addWidget(m_log, 1);
    m_tabs->addWidget(logPage);

    connect(m_tabContent, &QPushButton::clicked, this, [this] { m_tabs->setCurrentIndex(0); });
    connect(m_tabLogs, &QPushButton::clicked, this, [this] { m_tabs->setCurrentIndex(1); });
    m_tabContent->setChecked(true);

    connect(core, &AppCore::taskChanged, this, &InstancePage::refreshHeader);
    connect(core, &AppCore::sessionsChanged, this, [this] {
        refreshHeader();
        reloadLog();
    });
    connect(core, &AppCore::instancesChanged, this, &InstancePage::refreshHeader);
    connect(core, &AppCore::modsChanged, this, [this](const QString& id) {
        if (id == m_id) {
            refreshMods();
            refreshHeader();
        }
    });
    connect(core, &AppCore::sessionLine, this, [this](const QString& id, const QString& line) {
        if (id != m_id)
            return;
        QScrollBar* sb = m_log->verticalScrollBar();
        const bool atBottom = sb->value() >= sb->maximum() - 4;
        m_log->appendPlainText(line);
        if (atBottom)
            sb->setValue(sb->maximum());
    });
}

void InstancePage::setInstance(const QString& id)
{
    const bool changed = id != m_id;
    m_id = id;
    if (changed) {
        m_modFilter->clear();
        m_tabContent->setChecked(true);
        m_tabs->setCurrentIndex(0);
    }
    refreshHeader();
    refreshMods();
    reloadLog();
}

void InstancePage::refreshHeader()
{
    Instance* inst = m_core->instance(m_id);
    if (!inst)
        return;
    m_tile->setPixmap(Art::thumb(Art::forInstance(*inst), 84, 16));
    m_name->setText(inst->name);
    QStringList meta;
    meta << inst->loaderLabel() + " " + inst->mcVersion;
    if (inst->isFabric() && !inst->loaderVersion.isEmpty())
        meta << "Loader " + inst->loaderVersion;
    meta << (inst->playSeconds > 0 ? "Played " + Theme::formatDuration(inst->playSeconds) : "Never played");
    if (inst->managed)
        meta << "Optimizations kept up to date";
    m_meta->setText(meta.join("  ·  "));
    PlayUi::update(m_play, m_core, m_id);

    const bool preparing = m_core->isPreparing(m_id);
    m_progressRow->setVisible(preparing);
    if (preparing) {
        m_progress->setRange(0, qMax(0, m_core->taskTotal()));
        m_progress->setValue(m_core->taskDone());
        QString s = m_core->taskStage();
        if (m_core->taskTotal() > 0)
            s += QStringLiteral("  %1 / %2").arg(m_core->taskDone()).arg(m_core->taskTotal());
        m_stage->setText(s);
    }
}

void InstancePage::refreshMods()
{
    while (QLayoutItem* item = m_modList->takeAt(0)) {
        if (QWidget* w = item->widget()) {
            w->hide();
            w->deleteLater();
        }
        delete item;
    }
    Instance* inst = m_core->instance(m_id);
    if (!inst)
        return;

    if (!inst->isFabric()) {
        m_modsToolbar->hide();
        m_modsEmpty->setText("This is a Vanilla instance, so it can't load mods.\n"
                             "Create a Fabric instance to use mods.");
        m_modsEmpty->show();
        return;
    }
    m_modsToolbar->show();

    const QString f = m_modFilter->text().trimmed();
    const QList<ModFile> mods = InstanceManager::listMods(*inst);
    int shown = 0;
    for (const ModFile& mod : mods) {
        if (!f.isEmpty() && !mod.name.contains(f, Qt::CaseInsensitive) && !mod.baseName.contains(f, Qt::CaseInsensitive))
            continue;
        ++shown;
        auto* row = Ui::card();
        auto* rl = new QHBoxLayout(row);
        rl->setContentsMargins(14, 10, 14, 10);
        rl->setSpacing(14);

        auto* icon = new QLabel;
        icon->setFixedSize(40, 40);
        icon->setPixmap(mod.icon.isNull() ? Theme::rounded(Theme::iconPixmap("box", Theme::Muted, 40), 40, 9)
                                          : Theme::rounded(QPixmap::fromImage(mod.icon), 40, 9));
        rl->addWidget(icon);

        auto* text = new QVBoxLayout;
        text->setSpacing(2);
        auto* nameRow = new QHBoxLayout;
        nameRow->setSpacing(8);
        auto* name = Ui::label(mod.name, "h3");
        nameRow->addWidget(name);
        if (mod.managed)
            nameRow->addWidget(Ui::label("OBSIDIAN", "badge"));
        nameRow->addStretch();
        text->addLayout(nameRow);
        QStringList sub;
        if (!mod.version.isEmpty())
            sub << mod.version;
        if (!mod.authors.isEmpty())
            sub << "by " + mod.authors;
        if (sub.isEmpty())
            sub << mod.baseName;
        auto* subLabel = Ui::label(sub.join("  ·  "), "faint");
        subLabel->setToolTip(mod.description.isEmpty() ? mod.baseName : mod.description + "\n\n" + mod.baseName);
        text->addWidget(subLabel);
        rl->addLayout(text, 1);
        if (!mod.enabled)
            name->setStyleSheet("color: #6d6580;");

        auto* toggle = new ToggleSwitch;
        toggle->setChecked(mod.enabled);
        toggle->setToolTip(mod.enabled ? "Enabled" : "Disabled");
        connect(toggle, &ToggleSwitch::toggled, this, [this, mod](bool on) { m_core->setModEnabled(m_id, mod, on); });
        rl->addWidget(toggle);

        auto* trash = Ui::iconButton("trash", "Remove");
        QSizePolicy keep = trash->sizePolicy();
        keep.setRetainSizeWhenHidden(true);
        trash->setSizePolicy(keep);
        trash->setVisible(!mod.managed); // managed mods can be disabled, not removed
        connect(trash, &QPushButton::clicked, this, [this, mod] {
            if (QMessageBox::question(this, "Remove mod", "Remove " + mod.name + "?") == QMessageBox::Yes)
                m_core->removeMod(m_id, mod);
        });
        rl->addWidget(trash);
        m_modList->addWidget(row);
    }
    m_modList->addStretch();

    if (mods.isEmpty())
        m_modsEmpty->setText(inst->managed ? "Optimization mods are installed the first time you press Play."
                                           : "No mods yet. Browse Modrinth or drop .jar files here.");
    else if (shown == 0)
        m_modsEmpty->setText("No mods match your search.");
    m_modsEmpty->setVisible(mods.isEmpty() || shown == 0);
}

void InstancePage::reloadLog()
{
    m_log->clear();
    if (GameSession* s = m_core->session(m_id))
        m_log->setPlainText(s->lines().join('\n'));
    m_log->verticalScrollBar()->setValue(m_log->verticalScrollBar()->maximum());
}

void InstancePage::showMenu()
{
    Instance* inst = m_core->instance(m_id);
    if (!inst)
        return;
    QMenu menu(this);
    QAction* rename = menu.addAction(Theme::icon("edit", Theme::Text, 16), "Rename");
    QAction* open = menu.addAction(Theme::icon("folder", Theme::Text, 16), "Open folder");
    QAction* shortcut = menu.addAction(Theme::icon("play", Theme::Text, 16), "Create desktop shortcut");
    QAction* del = nullptr;
    if (!inst->managed) {
        menu.addSeparator();
        del = menu.addAction(Theme::icon("trash", Theme::Danger, 16), "Delete instance");
    }
    QAction* chosen = menu.exec(QCursor::pos());
    if (!chosen)
        return;
    if (chosen == rename) {
        bool ok = false;
        const QString name = QInputDialog::getText(this, "Rename instance", "Name:", QLineEdit::Normal, inst->name, &ok).trimmed();
        if (ok && !name.isEmpty())
            m_core->renameInstance(m_id, name);
    } else if (chosen == open) {
        QDesktopServices::openUrl(QUrl::fromLocalFile(inst->dir));
    } else if (chosen == shortcut) {
        QString err, path;
        if (QuickPlay::createShortcut(*inst, err, &path))
            QMessageBox::information(this, "Shortcut created",
                                     "Double-click \"" + inst->name + "\" on your desktop (or find it in your app menu) "
                                     "to start the game directly, without this window.\n\n" + path);
        else
            QMessageBox::warning(this, "Could not create shortcut", err);
    } else if (chosen == del) {
        if (QMessageBox::warning(this, "Delete instance",
                                 "Delete \"" + inst->name + "\"?\n\nIts worlds, mods and settings will be removed permanently.",
                                 QMessageBox::Yes | QMessageBox::No) != QMessageBox::Yes)
            return;
        QString err;
        if (!m_core->deleteInstance(m_id, err))
            QMessageBox::warning(this, "Could not delete", err);
        else
            emit deleted();
    }
}

void InstancePage::dragEnterEvent(QDragEnterEvent* e)
{
    Instance* inst = m_core->instance(m_id);
    if (!inst || !inst->isFabric() || !e->mimeData()->hasUrls())
        return;
    for (const QUrl& u : e->mimeData()->urls())
        if (u.isLocalFile() && u.toLocalFile().endsWith(".jar")) {
            e->acceptProposedAction();
            return;
        }
}

void InstancePage::dropEvent(QDropEvent* e)
{
    QStringList files;
    for (const QUrl& u : e->mimeData()->urls())
        if (u.isLocalFile() && u.toLocalFile().endsWith(".jar"))
            files << u.toLocalFile();
    if (!files.isEmpty())
        m_core->addModFiles(m_id, files);
}
