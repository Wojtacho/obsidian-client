#include "AppCore.h"
#include "Common.h"
#include "Pages.h"
#include "Theme.h"
#include "Widgets.h"

#include <QComboBox>
#include <QDesktopServices>
#include <QDir>
#include <QFileDialog>
#include <QFormLayout>
#include <QHBoxLayout>
#include <QLabel>
#include <QLineEdit>
#include <QPushButton>
#include <QScrollArea>
#include <QSlider>
#include <QTimer>
#include <QUrl>
#include <QVBoxLayout>

#include <unistd.h>

// ---------------------------------------------------------------- BrowsePage

BrowsePage::BrowsePage(AppCore* core, QWidget* parent) : QWidget(parent), m_core(core)
{
    auto* lay = new QVBoxLayout(this);
    lay->setContentsMargins(32, 28, 32, 16);
    lay->setSpacing(14);

    auto* header = new QHBoxLayout;
    auto* titles = new QVBoxLayout;
    titles->addWidget(Ui::label("Browse mods", "h1"));
    titles->addWidget(Ui::label("Thousands of Fabric mods from Modrinth, filtered to the instance's version", "muted"));
    header->addLayout(titles);
    header->addStretch();
    header->addWidget(Ui::label("Install to", "muted"));
    m_targetBox = new QComboBox;
    m_targetBox->setMinimumWidth(220);
    header->addWidget(m_targetBox);
    lay->addLayout(header);

    auto* bar = new QHBoxLayout;
    m_query = new QLineEdit;
    m_query->setPlaceholderText("Search mods…");
    m_query->addAction(Theme::icon("search", Theme::Muted, 16), QLineEdit::LeadingPosition);
    m_query->setClearButtonEnabled(true);
    m_sort = new QComboBox;
    m_sort->addItems({"Relevance", "Downloads", "Follows", "Newest", "Recently updated"});
    bar->addWidget(m_query, 1);
    bar->addWidget(Ui::label("Sort by", "muted"));
    bar->addWidget(m_sort);
    lay->addLayout(bar);

    m_count = Ui::label("", "faint");
    lay->addWidget(m_count);

    auto* scroll = new QScrollArea;
    scroll->setWidgetResizable(true);
    scroll->setFrameShape(QFrame::NoFrame);
    auto* box = new QWidget;
    m_results = new QVBoxLayout(box);
    m_results->setContentsMargins(0, 0, 6, 0);
    m_results->setSpacing(10);
    m_more = Ui::button("Load more", "chevron-down");
    m_more->hide();
    connect(m_more, &QPushButton::clicked, this, [this] { search(true); });
    m_results->addWidget(m_more, 0, Qt::AlignHCenter);
    m_results->addStretch();
    scroll->setWidget(box);
    lay->addWidget(scroll, 1);

    m_debounce = new QTimer(this);
    m_debounce->setSingleShot(true);
    m_debounce->setInterval(350);
    connect(m_debounce, &QTimer::timeout, this, [this] { search(false); });
    connect(m_query, &QLineEdit::textChanged, m_debounce, qOverload<>(&QTimer::start));
    connect(m_sort, &QComboBox::currentIndexChanged, this, [this] { search(false); });
    connect(m_targetBox, &QComboBox::activated, this, [this] { search(false); });
    connect(core, &AppCore::instancesChanged, this, &BrowsePage::refreshTargets);
    connect(core, &AppCore::modsChanged, this, &BrowsePage::updateRows);

    refreshTargets();
    search(false);
}

QString BrowsePage::target() const
{
    return m_targetBox->currentData().toString();
}

void BrowsePage::refreshTargets()
{
    const QString keep = target().isEmpty() ? kObsidianInstanceId : target();
    QSignalBlocker block(m_targetBox);
    m_targetBox->clear();
    for (const auto& inst : m_core->instances.all())
        if (inst.isFabric())
            m_targetBox->addItem(QIcon(Theme::instanceTile(inst.name, inst.managed, 20)),
                                 inst.name + "  ·  " + inst.mcVersion, inst.id);
    const int i = m_targetBox->findData(keep);
    m_targetBox->setCurrentIndex(i >= 0 ? i : 0);
}

void BrowsePage::setTarget(const QString& instanceId)
{
    const int i = m_targetBox->findData(instanceId);
    if (i >= 0 && i != m_targetBox->currentIndex()) {
        m_targetBox->setCurrentIndex(i);
        search(false);
    }
}

void BrowsePage::search(bool append)
{
    Instance* inst = m_core->instance(target());
    if (!inst)
        return;
    const int gen = ++m_generation;
    if (!append)
        m_offset = 0;
    const QString query = m_query->text().trimmed();
    const QString mc = inst->mcVersion;
    const auto sort = Modrinth::Sort(m_sort->currentIndex());
    const int offset = m_offset;
    m_count->setText("Searching…");
    m_more->setEnabled(false);

    runInBackground([this, gen, query, mc, sort, offset, append] {
        QList<Modrinth::Project> hits;
        int total = 0;
        QString err;
        const bool ok = Modrinth::search(query, mc, sort, offset, hits, total, err);
        runOnMain([this, gen, hits, total, ok, err, append, mc] {
            if (gen != m_generation)
                return; // a newer search started meanwhile
            m_more->setEnabled(true);
            if (!ok) {
                m_count->setText(err);
                return;
            }
            if (!append) {
                for (QWidget* w : m_rows) {
                    w->hide();
                    w->deleteLater();
                }
                m_rows.clear();
            }
            for (const auto& p : hits) {
                auto* row = new ClickableCard;
                row->setProperty("projectId", p.id);
                const QString slug = p.slug;
                connect(row, &ClickableCard::clicked, this, [slug] {
                    QDesktopServices::openUrl(QUrl("https://modrinth.com/mod/" + slug));
                });
                auto* rl = new QHBoxLayout(row);
                rl->setContentsMargins(16, 14, 16, 14);
                rl->setSpacing(16);

                auto* icon = new QLabel;
                icon->setFixedSize(64, 64);
                icon->setPixmap(Theme::rounded(Theme::iconPixmap("box", Theme::Faint, 64), 64, 14));
                ImageCache::instance()->load(p.iconUrl, icon, [icon](const QPixmap& pm) {
                    icon->setPixmap(Theme::rounded(pm, 64, 14));
                });
                rl->addWidget(icon, 0, Qt::AlignTop);

                auto* text = new QVBoxLayout;
                text->setSpacing(4);
                auto* titleRow = new QHBoxLayout;
                titleRow->setSpacing(8);
                titleRow->addWidget(Ui::label(p.title, "h3"));
                titleRow->addWidget(Ui::label("by " + p.author, "faint"));
                titleRow->addStretch();
                text->addLayout(titleRow);
                auto* desc = Ui::label(p.description, "muted");
                desc->setWordWrap(true);
                text->addWidget(desc);
                auto* chips = new QHBoxLayout;
                chips->setSpacing(6);
                auto* dl = Ui::label("↓ " + Theme::formatCount(p.downloads), "chip");
                dl->setToolTip("Downloads");
                chips->addWidget(dl);
                auto* fol = Ui::label("♥ " + Theme::formatCount(p.follows), "chip");
                fol->setToolTip("Followers");
                chips->addWidget(fol);
                int shownCats = 0;
                for (const QString& c : p.categories) {
                    if (c == "fabric" || c == "forge" || c == "neoforge" || c == "quilt" || shownCats >= 3)
                        continue;
                    chips->addWidget(Ui::label(c, "chip"));
                    ++shownCats;
                }
                chips->addStretch();
                text->addLayout(chips);
                rl->addLayout(text, 1);

                auto* install = Ui::button("Install", "download", "primary");
                install->setObjectName("install");
                install->setMinimumWidth(120);
                connect(install, &QPushButton::clicked, this, [this, p] {
                    if (!target().isEmpty())
                        m_core->installMod(target(), p);
                });
                rl->addWidget(install, 0, Qt::AlignVCenter);

                m_results->insertWidget(m_results->indexOf(m_more), row);
                m_rows << row;
            }
            m_offset += int(hits.size());
            m_more->setVisible(m_offset < total);
            m_count->setText(total == 0 ? "No mods found for Minecraft " + mc
                                        : QStringLiteral("%1 mods for Minecraft %2").arg(Theme::formatCount(total), mc));
            updateRows();
        });
    });
}

void BrowsePage::updateRows()
{
    const QString t = target();
    for (QWidget* row : m_rows) {
        auto* b = row->findChild<QPushButton*>("install");
        if (!b)
            continue;
        const QString pid = row->property("projectId").toString();
        if (m_core->isInstalling(t, pid)) {
            b->setText("Installing…");
            b->setEnabled(false);
            b->setIcon(Theme::icon("download", QColor("#ffffff"), 18));
            Ui::setVariant(b, "primary");
        } else if (m_core->hasProject(t, pid)) {
            b->setText("Installed");
            b->setEnabled(false);
            b->setIcon(Theme::icon("check", Theme::Success, 18));
            Ui::setVariant(b, "");
        } else {
            b->setText("Install");
            b->setEnabled(true);
            b->setIcon(Theme::icon("download", QColor("#ffffff"), 18));
            Ui::setVariant(b, "primary");
        }
    }
}

// -------------------------------------------------------------- SettingsPage

static QFrame* section(const QString& icon, const QString& title, const QString& subtitle, QFormLayout*& form)
{
    auto* c = Ui::card();
    auto* l = new QVBoxLayout(c);
    l->setContentsMargins(22, 18, 22, 20);
    l->setSpacing(12);
    auto* head = new QHBoxLayout;
    auto* ic = new QLabel;
    ic->setPixmap(Theme::iconPixmap(icon, Theme::Accent, 22));
    head->addWidget(ic);
    auto* t = new QVBoxLayout;
    t->setSpacing(0);
    t->addWidget(Ui::label(title, "h3"));
    if (!subtitle.isEmpty())
        t->addWidget(Ui::label(subtitle, "muted"));
    head->addLayout(t, 1);
    l->addLayout(head);
    form = new QFormLayout;
    form->setHorizontalSpacing(18);
    form->setVerticalSpacing(12);
    form->setLabelAlignment(Qt::AlignLeft | Qt::AlignVCenter);
    l->addLayout(form);
    return c;
}

SettingsPage::SettingsPage(AppCore* core, QWidget* parent) : QWidget(parent), m_core(core)
{
    auto* scroll = new QScrollArea;
    scroll->setWidgetResizable(true);
    scroll->setFrameShape(QFrame::NoFrame);
    auto* content = new QWidget;
    scroll->setWidget(content);
    auto* outer = new QVBoxLayout(this);
    outer->setContentsMargins(0, 0, 0, 0);
    outer->addWidget(scroll);

    auto* lay = new QVBoxLayout(content);
    lay->setContentsMargins(32, 28, 32, 32);
    lay->setSpacing(16);
    lay->addWidget(Ui::label("Settings", "h1"));

    const LauncherSettings& s = core->settings;

    // Java & memory
    QFormLayout* form = nullptr;
    lay->addWidget(section("cpu", "Java & memory", "Applies to every instance", form));
    const qint64 physMb = qint64(sysconf(_SC_PHYS_PAGES)) * sysconf(_SC_PAGESIZE) / (1024 * 1024);
    m_memory = new QSlider(Qt::Horizontal);
    m_memory->setRange(2, int(qBound(qint64(4), (physMb - 1024) / 512, qint64(64)))); // in 512 MB steps
    m_memory->setValue(qBound(m_memory->minimum(), s.memoryMb / 512, m_memory->maximum()));
    m_memoryLabel = Ui::label("", "h3");
    m_memoryLabel->setMinimumWidth(70);
    auto* memRow = new QHBoxLayout;
    memRow->addWidget(m_memory, 1);
    memRow->addWidget(m_memoryLabel);
    auto updateMem = [this, physMb] {
        m_memoryLabel->setText(QStringLiteral("%1 GB").arg(m_memory->value() * 512 / 1024.0, 0, 'f', 1));
        m_memoryLabel->setToolTip(QStringLiteral("%1 MB of %2 MB installed").arg(m_memory->value() * 512).arg(physMb));
    };
    updateMem();
    connect(m_memory, &QSlider::valueChanged, this, [this, updateMem] {
        updateMem();
        save();
    });
    form->addRow("Maximum memory", memRow);

    m_java = new QLineEdit(s.javaPath);
    m_java->setPlaceholderText("Automatic: downloads the right Java for each version");
    auto* javaBrowse = Ui::button("Browse…");
    connect(javaBrowse, &QPushButton::clicked, this, [this] {
        const QString f = QFileDialog::getOpenFileName(this, "Java executable", "/usr/lib/jvm");
        if (!f.isEmpty()) {
            m_java->setText(f);
            save();
        }
    });
    auto* javaRow = new QHBoxLayout;
    javaRow->addWidget(m_java, 1);
    javaRow->addWidget(javaBrowse);
    form->addRow("Java executable", javaRow);

    m_jvmArgs = new QLineEdit(s.extraJvmArgs);
    m_jvmArgs->setPlaceholderText("e.g. -XX:+UseZGC");
    form->addRow("Extra JVM arguments", m_jvmArgs);

    // Microsoft
    QFrame* msCard = section("shield", "Microsoft login", "Needed for Microsoft accounts and online servers", form);
    lay->addWidget(msCard);
    m_clientId = new QLineEdit(s.clientId);
    m_clientId->setPlaceholderText("xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx");
    form->addRow("Azure client ID", m_clientId);
    auto* help = new QLabel(
        "Register a free app in the <a style='color:#b48aff' href=\"https://portal.azure.com/#view/Microsoft_AAD_RegisteredApps/ApplicationsListBlade\">Azure portal</a> "
        "(personal Microsoft accounts, <i>Allow public client flows</i> on), then request Minecraft API access with "
        "<a style='color:#b48aff' href=\"https://aka.ms/mce-reviewappid\">this form</a>. Offline accounts work without it.");
    help->setProperty("role", "muted");
    help->setWordWrap(true);
    help->setOpenExternalLinks(true);
    msCard->layout()->addWidget(help);

    // Storage
    lay->addWidget(section("folder", "Storage", "Game versions, libraries, assets and Java are shared by all instances", form));
    m_gameDir = new QLineEdit(s.gameDir);
    auto* dirBrowse = Ui::button("Browse…");
    connect(dirBrowse, &QPushButton::clicked, this, [this] {
        const QString d = QFileDialog::getExistingDirectory(this, "Shared game files", m_gameDir->text());
        if (!d.isEmpty()) {
            m_gameDir->setText(d);
            save();
        }
    });
    auto* dirRow = new QHBoxLayout;
    dirRow->addWidget(m_gameDir, 1);
    dirRow->addWidget(dirBrowse);
    form->addRow("Shared files", dirRow);
    auto* openInst = Ui::button("Open instances folder", "folder");
    connect(openInst, &QPushButton::clicked, this, [] {
        QDir().mkpath(LauncherSettings::instancesDir());
        QDesktopServices::openUrl(QUrl::fromLocalFile(LauncherSettings::instancesDir()));
    });
    auto* instRow = new QHBoxLayout;
    instRow->addWidget(openInst);
    instRow->addStretch();
    form->addRow("Instances", instRow);

    // About
    auto* about = Ui::card();
    auto* al = new QHBoxLayout(about);
    al->setContentsMargins(22, 18, 22, 18);
    al->setSpacing(16);
    auto* logo = new QLabel;
    logo->setPixmap(Theme::logo(52));
    al->addWidget(logo);
    auto* at = new QVBoxLayout;
    at->setSpacing(2);
    at->addWidget(Ui::label("Obsidian Client 2.0", "h3"));
    auto* link = new QLabel("Free and open source · <a style='color:#b48aff' href=\"https://github.com/Wojtacho/obsidian-client\">GitHub</a> · "
                            "Not affiliated with Mojang or Microsoft");
    link->setProperty("role", "muted");
    link->setOpenExternalLinks(true);
    at->addWidget(link);
    al->addLayout(at, 1);
    lay->addWidget(about);
    lay->addStretch();

    for (auto* e : {m_java, m_jvmArgs, m_clientId, m_gameDir})
        connect(e, &QLineEdit::editingFinished, this, &SettingsPage::save);
}

void SettingsPage::save()
{
    LauncherSettings& s = m_core->settings;
    s.memoryMb = m_memory->value() * 512;
    s.javaPath = m_java->text().trimmed();
    s.extraJvmArgs = m_jvmArgs->text().trimmed();
    s.clientId = m_clientId->text().trimmed();
    s.gameDir = m_gameDir->text().trimmed().isEmpty() ? LauncherSettings::defaultGameDir() : m_gameDir->text().trimmed();
    m_core->saveSettings();
}
