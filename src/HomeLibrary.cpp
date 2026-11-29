#include "AppCore.h"
#include "Art.h"
#include "GameSession.h"
#include "Pages.h"
#include "Theme.h"
#include "Widgets.h"

#include <QGraphicsDropShadowEffect>
#include <QDir>
#include <QHBoxLayout>
#include <QLabel>
#include <QLineEdit>
#include <QProgressBar>
#include <QPushButton>
#include <QScrollArea>
#include <QVBoxLayout>

// ------------------------------------------------------------------ PlayUi

void PlayUi::update(QPushButton* b, AppCore* core, const QString& id, bool compact)
{
    QString variant = "play", text = "Launch", icon = "play";
    bool enabled = true;
    if (core->isRunning(id)) {
        variant = "stop";
        text = "Stop";
        icon = "stop";
    } else if (core->isPreparing(id)) {
        variant = "";
        text = "Cancel";
        icon = "x";
    } else if (core->busy()) {
        enabled = false;
    }
    const bool light = variant == "play" || variant == "stop";
    b->setIcon(Theme::icon(icon, light ? QColor("#ffffff") : Theme::Text, 20));
    b->setIconSize(compact ? QSize(16, 16) : QSize(18, 18));
    b->setText(compact ? QString() : text);
    b->setToolTip(text);
    b->setEnabled(enabled);
    b->setCursor(Qt::PointingHandCursor);
    b->setProperty("compact", compact);
    Ui::setVariant(b, variant);
}

void PlayUi::click(AppCore* core, const QString& id)
{
    if (core->isRunning(id))
        core->stop(id);
    else if (core->isPreparing(id))
        core->cancelTask();
    else
        core->play(id);
}

static int modCount(const Instance& inst)
{
    if (!inst.isFabric())
        return 0;
    return int(QDir(inst.modsDir()).entryList({"*.jar"}, QDir::Files).size());
}

static QString metaLine(const Instance& inst)
{
    QString s = inst.loaderLabel() + " " + inst.mcVersion;
    if (inst.isFabric()) {
        const int n = modCount(inst);
        s += QStringLiteral(" · %1 mod%2").arg(n).arg(n == 1 ? "" : "s");
    }
    return s;
}

static void applyBadge(ArtCard* card, AppCore* core, const Instance& inst)
{
    if (core->isRunning(inst.id))
        card->setBadge("● PLAYING", QColor("#1f9d5a"));
    else if (core->isPreparing(inst.id))
        card->setBadge("INSTALLING", Theme::Accent.darker(120));
    else if (inst.managed)
        card->setBadge("OPTIMIZED", QColor("#5b2fc0"));
    else
        card->setBadge({}, {});
}

static QPushButton* tileButton(const QString& icon, const QString& text, const QString& tooltip)
{
    auto* b = new QPushButton(text);
    b->setProperty("variant", "tile");
    b->setIcon(Theme::icon(icon, Theme::Text, 30));
    b->setIconSize(QSize(28, 28));
    b->setToolTip(tooltip);
    b->setCursor(Qt::PointingHandCursor);
    return b;
}

static QScrollArea* scrollPage(QWidget* page, QWidget*& content)
{
    auto* scroll = new QScrollArea;
    scroll->setWidgetResizable(true);
    scroll->setFrameShape(QFrame::NoFrame);
    scroll->viewport()->setAutoFillBackground(false);
    content = new QWidget;
    scroll->setWidget(content);
    auto* outer = new QVBoxLayout(page);
    outer->setContentsMargins(0, 0, 0, 0);
    outer->addWidget(scroll);
    return scroll;
}

// ------------------------------------------------------------ InstanceCard

InstanceCard::InstanceCard(AppCore* core, const Instance& inst, QWidget* parent) : ArtCard(parent)
{
    setFixedSize(272, 176);
    setArt(Art::forInstance(inst));
    setTitle(inst.name);
    setSubtitle(inst.playSeconds > 0 ? metaLine(inst) + "  ·  " + Theme::formatDuration(inst.playSeconds) : metaLine(inst));
    setTitleSize(15);
    applyBadge(this, core, inst);
    const QString id = inst.id;
    connect(this, &ArtCard::clicked, this, [this, id] { emit open(id); });

    auto* play = new QPushButton;
    PlayUi::update(play, core, id, true);
    connect(play, &QPushButton::clicked, this, [core, id] { PlayUi::click(core, id); });
    auto* lay = new QVBoxLayout(this);
    lay->setContentsMargins(12, 12, 12, 12);
    lay->addWidget(play, 0, Qt::AlignRight | Qt::AlignTop);
    lay->addStretch();
}

// ---------------------------------------------------------------- HomePage

static int cardSlots(int width)
{
    return qBound(2, (width - 96 - 140) / 300, 5);
}

HomePage::HomePage(AppCore* core, QWidget* parent) : QWidget(parent), m_core(core)
{
    auto* lay = new QVBoxLayout(this);
    lay->setContentsMargins(56, 0, 40, 36);
    lay->setSpacing(0);
    lay->addStretch(1);

    auto shadow = [](QWidget* w) {
        auto* fx = new QGraphicsDropShadowEffect(w);
        fx->setBlurRadius(24);
        fx->setOffset(0, 2);
        fx->setColor(QColor(0, 0, 0, 170));
        w->setGraphicsEffect(fx);
    };
    m_title = Ui::label("", "display");
    shadow(m_title);
    lay->addWidget(m_title);
    m_subtitle = Ui::label("", "heroSub");
    shadow(m_subtitle);
    lay->addWidget(m_subtitle);
    lay->addSpacing(18);

    m_play = new QPushButton;
    m_play->setMinimumWidth(150);
    connect(m_play, &QPushButton::clicked, this, [this] { PlayUi::click(m_core, m_selected); });
    auto* manage = Ui::iconButton("settings", "Manage instance");
    manage->setIcon(Theme::icon("settings", Theme::Text, 22));
    manage->setIconSize(QSize(22, 22));
    manage->setFixedSize(48, 48);
    connect(manage, &QPushButton::clicked, this, [this] { emit openInstance(m_selected); });

    auto* statusBox = new QVBoxLayout;
    statusBox->setSpacing(6);
    m_status = Ui::label("", "heroStatus");
    m_progress = new QProgressBar;
    m_progress->setTextVisible(false);
    m_progress->setFixedWidth(300);
    statusBox->addStretch();
    statusBox->addWidget(m_status);
    statusBox->addWidget(m_progress);
    statusBox->addStretch();

    auto* actions = new QHBoxLayout;
    actions->setSpacing(10);
    actions->addWidget(m_play);
    actions->addWidget(manage);
    actions->addSpacing(14);
    actions->addLayout(statusBox);
    actions->addStretch();
    lay->addLayout(actions);
    lay->addSpacing(40);

    m_cardRow = new QHBoxLayout;
    m_cardRow->setSpacing(18);
    lay->addLayout(m_cardRow);

    // Start on the most recently played instance.
    qint64 newest = 0;
    m_selected = kObsidianInstanceId;
    for (const auto& inst : core->instances.all())
        if (inst.lastPlayed > newest) {
            newest = inst.lastPlayed;
            m_selected = inst.id;
        }

    connect(core, &AppCore::taskChanged, this, &HomePage::refreshState);
    connect(core, &AppCore::sessionsChanged, this, &HomePage::rebuildCards);
    connect(core, &AppCore::instancesChanged, this, &HomePage::rebuildCards);
    rebuildCards();
}

void HomePage::resizeEvent(QResizeEvent* e)
{
    QWidget::resizeEvent(e);
    if (cardSlots(width()) != m_lastCardCount)
        rebuildCards();
}

void HomePage::select(const QString& id)
{
    m_selected = id;
    for (QWidget* w : std::as_const(m_cards))
        if (auto* c = qobject_cast<ArtCard*>(w))
            c->setSelected(c->property("instanceId").toString() == id);
    if (const Instance* inst = m_core->instance(id)) {
        const QImage art = Art::forInstance(*inst);
        if (art.cacheKey() != m_backdrop.cacheKey()) {
            m_backdrop = art;
            emit backdropChanged();
        }
    }
    refreshState();
}

void HomePage::refreshState()
{
    const Instance* inst = m_core->instance(m_selected);
    if (!inst)
        return;
    m_title->setText(inst->name);
    QStringList sub;
    if (inst->managed) {
        sub << "Obsidian Client";
        sub << (inst->loaderVersion.isEmpty() ? QStringLiteral("Fabric") : "Fabric " + inst->loaderVersion);
        sub << QStringLiteral("%1 optimizations").arg(obsidianMods().size() + 1); // + Obsidian Core
    } else {
        sub << inst->loaderLabel() + " " + inst->mcVersion;
        if (inst->isFabric()) {
            const int n = modCount(*inst);
            sub << QStringLiteral("%1 mod%2").arg(n).arg(n == 1 ? "" : "s");
        }
    }
    m_subtitle->setText(sub.join("  ·  "));
    PlayUi::update(m_play, m_core, m_selected);

    const bool preparing = m_core->isPreparing(m_selected);
    m_progress->setVisible(preparing);
    if (preparing) {
        m_progress->setRange(0, qMax(0, m_core->taskTotal()));
        m_progress->setValue(m_core->taskDone());
        QString s = m_core->taskStage();
        if (m_core->taskTotal() > 0)
            s += QStringLiteral(" · %1 / %2").arg(m_core->taskDone()).arg(m_core->taskTotal());
        m_status->setText(s);
    } else if (m_core->isRunning(m_selected)) {
        m_status->setText("Playing now");
    } else if (inst->playSeconds > 0) {
        m_status->setText("Played " + Theme::formatDuration(inst->playSeconds));
    } else if (inst->managed) {
        m_status->setText("First launch downloads about 600 MB");
    } else {
        m_status->setText("Never played");
    }

    // Card badges follow the game state.
    for (QWidget* w : std::as_const(m_cards))
        if (auto* c = qobject_cast<ArtCard*>(w))
            if (const Instance* i = m_core->instance(c->property("instanceId").toString()))
                applyBadge(c, m_core, *i);
}

void HomePage::rebuildCards()
{
    for (QWidget* w : std::as_const(m_cards)) {
        m_cardRow->removeWidget(w);
        w->hide();
        w->deleteLater();
    }
    m_cards.clear();

    const int slotCount = cardSlots(width());
    m_lastCardCount = slotCount;
    if (!m_core->instance(m_selected))
        m_selected = kObsidianInstanceId;

    // The selected instance always gets a card; the rest fill up in library order.
    const auto& all = m_core->instances.all();
    int selectedIndex = -1;
    for (int i = 0; i < all.size(); ++i)
        if (all[i].id == m_selected)
            selectedIndex = i;
    QList<int> shown;
    for (int i = 0; i < all.size() && shown.size() < slotCount - (selectedIndex >= slotCount ? 1 : 0); ++i)
        shown << i;
    if (selectedIndex >= slotCount)
        shown << selectedIndex;

    for (int i : shown) {
        const Instance& inst = all[i];
        auto* card = new ArtCard;
        card->setProperty("instanceId", inst.id);
        card->setArt(Art::forInstance(inst));
        card->setTitle(inst.name);
        card->setSubtitle(inst.managed ? QStringLiteral("Optimized · Fabric") : inst.loaderLabel() + " " + inst.mcVersion);
        card->setFixedHeight(190);
        card->setMinimumWidth(220);
        card->setToolTip("Click to select, double-click to manage");
        const QString id = inst.id;
        connect(card, &ArtCard::clicked, this, [this, id] { select(id); });
        connect(card, &ArtCard::doubleClicked, this, [this, id] { emit openInstance(id); });
        m_cardRow->addWidget(card, 1);
        m_cards << card;
    }
    if (shown.size() < slotCount) {
        auto* add = tileButton("plus", "  New instance", "Create an instance with any version and your own mods");
        add->setFixedHeight(190);
        add->setMinimumWidth(220);
        connect(add, &QPushButton::clicked, this, &HomePage::createInstance);
        m_cardRow->addWidget(add, 1);
        m_cards << add;
    }
    auto* library = tileButton("grid", "", "All instances");
    library->setFixedSize(112, 190);
    connect(library, &QPushButton::clicked, this, &HomePage::showLibrary);
    m_cardRow->addWidget(library);
    m_cards << library;

    select(m_selected);
}

// ------------------------------------------------------------- LibraryPage

LibraryPage::LibraryPage(AppCore* core, QWidget* parent) : QWidget(parent), m_core(core)
{
    QWidget* content = nullptr;
    scrollPage(this, content);
    auto* lay = new QVBoxLayout(content);
    lay->setContentsMargins(32, 28, 32, 32);
    lay->setSpacing(16);

    auto* header = new QHBoxLayout;
    auto* titles = new QVBoxLayout;
    titles->addWidget(Ui::label("Library", "h1"));
    titles->addWidget(Ui::label("All your Minecraft instances", "muted"));
    header->addLayout(titles);
    header->addStretch();
    m_filter = new QLineEdit;
    m_filter->setPlaceholderText("Search instances…");
    m_filter->addAction(Theme::icon("search", Theme::Muted, 16), QLineEdit::LeadingPosition);
    m_filter->setFixedWidth(240);
    header->addWidget(m_filter);
    auto* create = Ui::button("New instance", "plus", "primary");
    connect(create, &QPushButton::clicked, this, &LibraryPage::createInstance);
    header->addWidget(create);
    lay->addLayout(header);

    auto* box = new QWidget;
    m_flow = new FlowLayout(box, 14, 14);
    lay->addWidget(box);
    m_empty = Ui::label("No instances match your search.", "muted");
    lay->addWidget(m_empty);
    lay->addStretch();

    connect(m_filter, &QLineEdit::textChanged, this, &LibraryPage::rebuild);
    connect(core, &AppCore::instancesChanged, this, &LibraryPage::rebuild);
    connect(core, &AppCore::sessionsChanged, this, &LibraryPage::rebuild);
    connect(core, &AppCore::taskChanged, this, [this] {
        // Only the play buttons change; rebuilding is cheap enough.
        static QString lastTask;
        if (lastTask != m_core->taskInstance()) {
            lastTask = m_core->taskInstance();
            rebuild();
        }
    });
    rebuild();
}

void LibraryPage::rebuild()
{
    m_flow->clear();
    const QString f = m_filter->text().trimmed();
    int n = 0;
    for (const auto& inst : m_core->instances.all()) {
        if (!f.isEmpty() && !inst.name.contains(f, Qt::CaseInsensitive) && !inst.mcVersion.contains(f))
            continue;
        auto* card = new InstanceCard(m_core, inst);
        connect(card, &InstanceCard::open, this, &LibraryPage::openInstance);
        m_flow->addWidget(card);
        ++n;
    }
    if (f.isEmpty())
    {
        auto* add = tileButton("plus", "  New instance", "Create an instance with any version and your own mods");
        add->setFixedSize(272, 176);
        connect(add, &QPushButton::clicked, this, &LibraryPage::createInstance);
        m_flow->addWidget(add);
    }
    m_empty->setVisible(n == 0 && !f.isEmpty());
}
