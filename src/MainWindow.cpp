#include "MainWindow.h"
#include "AppCore.h"
#include "Art.h"
#include "Pages.h"
#include "Theme.h"
#include "Widgets.h"

#include <QCloseEvent>
#include <QHBoxLayout>
#include <QLabel>
#include <QMessageBox>
#include <QProgressBar>
#include <QPushButton>
#include <QStackedWidget>
#include <QTimer>
#include <QToolButton>
#include <QVBoxLayout>
#include <QMouseEvent>
#include <QPainter>
#include <QWindow>
#include <functional>

// Paints the art behind every page and handles edge resizing for the frameless window.
class Backdrop : public QWidget {
public:
    explicit Backdrop(QWidget* parent = nullptr) : QWidget(parent) { setMouseTracking(true); }

    void setImage(const QImage& img)
    {
        m_img = img;
        // Cheap blur for the inner pages: shrink hard, then let cover() smooth it back up.
        m_blur = img.scaled(qMax(8, img.width() / 14), qMax(5, img.height() / 14), Qt::IgnoreAspectRatio,
                            Qt::SmoothTransformation);
        m_blur.setText("pixelart", "0");
        update();
    }
    void setVivid(bool v)
    {
        m_vivid = v;
        update();
    }
    void setEdge(int px) { m_edge = px; }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter p(this);
        p.fillRect(rect(), Theme::Bg);
        const qreal dpr = devicePixelRatioF();
        if (m_vivid) {
            p.drawPixmap(rect(), Art::cover(m_img, size(), dpr));
            // Left and bottom shading keeps the hero text and cards readable.
            QLinearGradient left(0, 0, width() * 0.62, 0);
            left.setColorAt(0, QColor(10, 8, 14, 215));
            left.setColorAt(0.55, QColor(10, 8, 14, 90));
            left.setColorAt(1, QColor(10, 8, 14, 0));
            p.fillRect(rect(), left);
            QLinearGradient bottom(0, height() * 0.45, 0, height());
            bottom.setColorAt(0, QColor(10, 8, 14, 0));
            bottom.setColorAt(1, QColor(10, 8, 14, 235));
            p.fillRect(rect(), bottom);
        } else {
            p.drawPixmap(rect(), Art::cover(m_blur, size(), dpr));
            p.fillRect(rect(), QColor(12, 10, 16, 222));
        }
        QLinearGradient top(0, 0, 0, 120);
        top.setColorAt(0, QColor(10, 8, 14, 170));
        top.setColorAt(1, QColor(10, 8, 14, 0));
        p.fillRect(QRect(0, 0, width(), 120), top);
        if (m_edge > 0) { // thin outline so the window edge is visible on dark desktops
            p.setPen(QColor(255, 255, 255, 26));
            p.drawRect(rect().adjusted(0, 0, -1, -1));
        }
    }

    Qt::Edges edgesAt(QPoint pos) const
    {
        Qt::Edges e;
        if (m_edge <= 0)
            return e;
        const int corner = 16;
        if (pos.x() < m_edge || (pos.x() < corner && (pos.y() < m_edge || pos.y() > height() - m_edge)))
            e |= Qt::LeftEdge;
        if (pos.x() > width() - m_edge
            || (pos.x() > width() - corner && (pos.y() < m_edge || pos.y() > height() - m_edge)))
            e |= Qt::RightEdge;
        if (pos.y() < m_edge || (pos.y() < corner && (pos.x() < m_edge || pos.x() > width() - m_edge)))
            e |= Qt::TopEdge;
        if (pos.y() > height() - m_edge
            || (pos.y() > height() - corner && (pos.x() < m_edge || pos.x() > width() - m_edge)))
            e |= Qt::BottomEdge;
        return e;
    }

    void mouseMoveEvent(QMouseEvent* e) override
    {
        const Qt::Edges edges = edgesAt(e->position().toPoint());
        if (edges == (Qt::LeftEdge | Qt::TopEdge) || edges == (Qt::RightEdge | Qt::BottomEdge))
            setCursor(Qt::SizeFDiagCursor);
        else if (edges == (Qt::RightEdge | Qt::TopEdge) || edges == (Qt::LeftEdge | Qt::BottomEdge))
            setCursor(Qt::SizeBDiagCursor);
        else if (edges & (Qt::LeftEdge | Qt::RightEdge))
            setCursor(Qt::SizeHorCursor);
        else if (edges & (Qt::TopEdge | Qt::BottomEdge))
            setCursor(Qt::SizeVerCursor);
        else
            unsetCursor();
    }

    void mousePressEvent(QMouseEvent* e) override
    {
        const Qt::Edges edges = edgesAt(e->position().toPoint());
        if (e->button() == Qt::LeftButton && edges && window()->windowHandle())
            window()->windowHandle()->startSystemResize(edges);
    }

    void leaveEvent(QEvent*) override { unsetCursor(); }

private:
    QImage m_img, m_blur;
    bool m_vivid = true;
    int m_edge = 0;
};

// Empty parts of the title bar move the window; double-click maximizes.
class TitleBar : public QFrame {
public:
    explicit TitleBar(std::function<void()> onDoubleClick) : m_onDoubleClick(std::move(onDoubleClick))
    {
        setObjectName("TitleBar");
    }

protected:
    void mousePressEvent(QMouseEvent* e) override
    {
        if (e->button() == Qt::LeftButton && window()->windowHandle())
            window()->windowHandle()->startSystemMove();
    }
    void mouseDoubleClickEvent(QMouseEvent* e) override
    {
        if (e->button() == Qt::LeftButton)
            m_onDoubleClick();
    }

private:
    std::function<void()> m_onDoubleClick;
};

static QPushButton* windowButton(const QString& icon, const QString& tip, bool close = false)
{
    auto* b = new QPushButton;
    b->setProperty("variant", close ? "winclose" : "winctl");
    b->setIcon(Theme::icon(icon, Theme::Text, 18));
    b->setIconSize(QSize(16, 16));
    b->setFixedSize(40, 34);
    b->setToolTip(tip);
    b->setFocusPolicy(Qt::NoFocus);
    return b;
}

MainWindow::MainWindow(QWidget* parent) : QMainWindow(parent), m_core(new AppCore(this))
{
    setWindowTitle("Obsidian Client");
    setWindowIcon(QIcon(Theme::logo(64)));
    setWindowFlag(Qt::FramelessWindowHint);
    resize(1240, 780);
    setMinimumSize(960, 620);

    m_backdrop = new Backdrop;
    auto* rootLay = new QVBoxLayout(m_backdrop);
    rootLay->setSpacing(0);

    // Title bar
    auto* bar = new TitleBar([this] { toggleMaximized(); });
    bar->setFixedHeight(68);
    auto* tl = new QHBoxLayout(bar);
    tl->setContentsMargins(26, 0, 14, 0);
    tl->setSpacing(6);
    auto* logo = new QLabel;
    logo->setPixmap(Theme::logo(30));
    logo->setFixedSize(32, 32);
    tl->addWidget(logo);
    tl->addSpacing(6);
    auto* word = new QLabel("OBSIDIAN");
    word->setObjectName("Wordmark");
    QFont wf = word->font();
    wf.setPointSizeF(15);
    wf.setWeight(QFont::Black);
    wf.setLetterSpacing(QFont::AbsoluteSpacing, 3.0);
    word->setFont(wf);
    tl->addWidget(word);
    tl->addSpacing(40);

    const QStringList items = {"Home", "Library", "Browse", "Settings"};
    for (int i = 0; i < items.size(); ++i) {
        auto* b = new QPushButton(items[i]);
        b->setProperty("variant", "nav");
        b->setCheckable(true);
        b->setAutoExclusive(true);
        b->setCursor(Qt::PointingHandCursor);
        b->setFocusPolicy(Qt::NoFocus);
        connect(b, &QPushButton::clicked, this, [this, i] { navigate(Page(i)); });
        m_nav << b;
        tl->addWidget(b);
    }
    tl->addStretch();

    m_taskPill = new QFrame;
    m_taskPill->setObjectName("Pill");
    auto* tpl = new QHBoxLayout(m_taskPill);
    tpl->setContentsMargins(14, 4, 4, 4);
    tpl->setSpacing(10);
    m_taskLabel = Ui::label("", "muted");
    m_taskBar = new QProgressBar;
    m_taskBar->setTextVisible(false);
    m_taskBar->setFixedWidth(120);
    auto* cancel = Ui::iconButton("x", "Cancel");
    cancel->setFixedSize(28, 28);
    connect(cancel, &QPushButton::clicked, m_core, &AppCore::cancelTask);
    tpl->addWidget(m_taskLabel);
    tpl->addWidget(m_taskBar);
    tpl->addWidget(cancel);
    tl->addWidget(m_taskPill);

    m_runPill = new QFrame;
    m_runPill->setObjectName("Pill");
    auto* rpl = new QHBoxLayout(m_runPill);
    rpl->setContentsMargins(14, 4, 4, 4);
    rpl->setSpacing(6);
    m_runLabel = Ui::label("", "success");
    auto* logs = Ui::iconButton("terminal", "View logs");
    logs->setFixedSize(28, 28);
    connect(logs, &QPushButton::clicked, this, [this] {
        if (!m_runId.isEmpty())
            openInstance(m_runId);
    });
    auto* stop = Ui::iconButton("stop", "Stop game");
    stop->setIcon(Theme::icon("stop", Theme::Danger, 18));
    stop->setFixedSize(28, 28);
    connect(stop, &QPushButton::clicked, this, [this] {
        if (!m_runId.isEmpty())
            m_core->stop(m_runId);
    });
    rpl->addWidget(m_runLabel);
    rpl->addWidget(logs);
    rpl->addWidget(stop);
    tl->addWidget(m_runPill);
    tl->addSpacing(8);

    m_avatar = new QToolButton;
    m_avatar->setObjectName("AvatarButton");
    m_avatar->setFixedSize(40, 40);
    m_avatar->setIconSize(QSize(32, 32));
    m_avatar->setCursor(Qt::PointingHandCursor);
    connect(m_avatar, &QToolButton::clicked, this, &MainWindow::openAccounts);
    tl->addWidget(m_avatar);
    tl->addSpacing(12);

    auto* minBtn = windowButton("minus", "Minimize");
    connect(minBtn, &QPushButton::clicked, this, &QWidget::showMinimized);
    m_maxButton = windowButton("maximize", "Maximize");
    connect(m_maxButton, &QPushButton::clicked, this, &MainWindow::toggleMaximized);
    auto* closeBtn = windowButton("x", "Close", true);
    connect(closeBtn, &QPushButton::clicked, this, &QWidget::close);
    tl->addWidget(minBtn);
    tl->addWidget(m_maxButton);
    tl->addWidget(closeBtn);
    rootLay->addWidget(bar);

    m_stack = new QStackedWidget;
    m_home = new HomePage(m_core);
    m_library = new LibraryPage(m_core);
    m_browse = new BrowsePage(m_core);
    m_settings = new SettingsPage(m_core);
    m_instance = new InstancePage(m_core);
    for (QWidget* p : std::initializer_list<QWidget*>{m_home, m_library, m_browse, m_settings, m_instance})
        m_stack->addWidget(p);
    rootLay->addWidget(m_stack, 1);
    setCentralWidget(m_backdrop);

    m_toast = new QLabel(m_backdrop);
    m_toast->setObjectName("Toast");
    m_toast->hide();
    m_toastTimer = new QTimer(this);
    m_toastTimer->setSingleShot(true);
    m_toastTimer->setInterval(3500);
    connect(m_toastTimer, &QTimer::timeout, m_toast, &QLabel::hide);

    // Wiring
    connect(m_home, &HomePage::backdropChanged, this, [this] { m_backdrop->setImage(m_home->backdrop()); });
    m_backdrop->setImage(m_home->backdrop());
    connect(m_home, &HomePage::openInstance, this, &MainWindow::openInstance);
    connect(m_home, &HomePage::createInstance, this, &MainWindow::createInstance);
    connect(m_home, &HomePage::showLibrary, this, [this] { navigate(Library); });
    connect(m_library, &LibraryPage::openInstance, this, &MainWindow::openInstance);
    connect(m_library, &LibraryPage::createInstance, this, &MainWindow::createInstance);
    connect(m_instance, &InstancePage::back, this, [this] { navigate(Library); });
    connect(m_instance, &InstancePage::browse, this, &MainWindow::openBrowse);
    connect(m_instance, &InstancePage::deleted, this, [this] {
        navigate(Library);
        toast("Instance deleted");
    });

    connect(m_core, &AppCore::taskChanged, this, &MainWindow::refreshTopBar);
    connect(m_core, &AppCore::sessionsChanged, this, &MainWindow::refreshTopBar);
    connect(m_core, &AppCore::accountsChanged, this, &MainWindow::refreshAvatar);
    connect(m_core, &AppCore::notice, this, &MainWindow::toast);
    connect(m_core, &AppCore::error, this, [this](const QString& title, const QString& text) {
        QMessageBox::warning(this, title, text);
    });
    connect(m_core, &AppCore::needAccount, this, [this] {
        toast("Add an account to start playing");
        openAccounts();
    });

    changeEvent(nullptr); // set the resize border for the normal window state
    navigate(Home);
    refreshTopBar();
    refreshAvatar();
}

void MainWindow::toggleMaximized()
{
    if (isMaximized())
        showNormal();
    else
        showMaximized();
}

void MainWindow::changeEvent(QEvent* e)
{
    if (e)
        QMainWindow::changeEvent(e);
    if (!e || e->type() == QEvent::WindowStateChange) {
        const bool full = isMaximized() || isFullScreen();
        const int edge = full ? 0 : 6;
        m_backdrop->setEdge(edge);
        m_backdrop->layout()->setContentsMargins(edge, edge, edge, edge);
        m_maxButton->setIcon(Theme::icon(full ? "restore" : "maximize", Theme::Text, 18));
        m_maxButton->setToolTip(full ? "Restore" : "Maximize");
        m_backdrop->update();
    }
}

void MainWindow::navigate(Page p)
{
    m_stack->setCurrentIndex(int(p));
    const int navIndex = p == InstanceView ? int(Library) : int(p);
    m_nav[navIndex]->setChecked(true);
    m_backdrop->setVivid(p == Home);
}

void MainWindow::openInstance(const QString& id)
{
    m_instance->setInstance(id);
    navigate(InstanceView);
}

void MainWindow::openBrowse(const QString& instanceId)
{
    m_browse->setTarget(instanceId);
    navigate(Browse);
}

void MainWindow::createInstance()
{
    CreateInstanceDialog dlg(m_core, this);
    if (dlg.exec() == QDialog::Accepted && !dlg.createdId().isEmpty()) {
        openInstance(dlg.createdId());
        toast("Instance created. Press Play to install it.");
    }
}

void MainWindow::openAccounts()
{
    AccountsDialog dlg(m_core, this);
    dlg.exec();
}

void MainWindow::refreshTopBar()
{
    const bool busy = m_core->busy();
    m_taskPill->setVisible(busy);
    if (busy) {
        QString label = m_core->taskStage();
        if (const Instance* i = m_core->instance(m_core->taskInstance()))
            label = i->name + " · " + label;
        m_taskLabel->setText(label);
        m_taskBar->setRange(0, qMax(0, m_core->taskTotal()));
        m_taskBar->setValue(m_core->taskDone());
    }

    m_runId.clear();
    QStringList running;
    for (const auto& inst : m_core->instances.all())
        if (m_core->isRunning(inst.id)) {
            running << inst.name;
            if (m_runId.isEmpty())
                m_runId = inst.id;
        }
    m_runPill->setVisible(!running.isEmpty());
    m_runLabel->setText(running.size() == 1 ? "● Playing " + running.first()
                                            : QStringLiteral("● %1 games running").arg(running.size()));
}

void MainWindow::refreshAvatar()
{
    const Account* a = m_core->currentAccount();
    const QPixmap fallback = Theme::circle(Theme::iconPixmap("user", Theme::Muted, 36), 36);
    m_avatar->setIcon(QIcon(fallback));
    if (!a) {
        m_avatar->setToolTip("Add an account");
        return;
    }
    m_avatar->setToolTip(a->username + (a->isMicrosoft() ? "  (Microsoft)" : "  (Offline)"));
    ImageCache::instance()->load(QStringLiteral("https://crafatar.com/avatars/%1?size=64&overlay").arg(a->uuid), m_avatar,
                                 [this](const QPixmap& pm) { m_avatar->setIcon(QIcon(Theme::circle(pm, 36))); });
}

void MainWindow::toast(const QString& text)
{
    m_toast->setText(text);
    m_toast->adjustSize();
    placeToast();
    m_toast->show();
    m_toast->raise();
    m_toastTimer->start();
}

void MainWindow::placeToast()
{
    const QSize s = m_toast->sizeHint();
    m_toast->resize(s);
    m_toast->move(m_backdrop->width() - s.width() - 28, m_backdrop->height() - s.height() - 28);
}

void MainWindow::resizeEvent(QResizeEvent* e)
{
    QMainWindow::resizeEvent(e);
    placeToast();
}

void MainWindow::closeEvent(QCloseEvent* e)
{
    if (m_core->runningCount() > 0
        && QMessageBox::question(this, "Game running",
                                 "Minecraft is still running. Closing Obsidian Client will also close the game. Quit anyway?")
               != QMessageBox::Yes) {
        e->ignore();
        return;
    }
    m_core->cancelTask();
    e->accept();
}
