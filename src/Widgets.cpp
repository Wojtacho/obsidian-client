#include "Widgets.h"
#include "Theme.h"
#include "Art.h"

#include <QDir>
#include <QLabel>
#include <QMouseEvent>
#include <QNetworkDiskCache>
#include <QNetworkReply>
#include <QPainter>
#include <QPainterPath>
#include <QPushButton>
#include <QStandardPaths>
#include <QWidget>

// ---------------------------------------------------------------- FlowLayout

FlowLayout::FlowLayout(QWidget* parent, int h, int v) : QLayout(parent), m_h(h), m_v(v)
{
    setContentsMargins(0, 0, 0, 0);
}

FlowLayout::~FlowLayout()
{
    while (QLayoutItem* item = takeAt(0))
        delete item;
}

void FlowLayout::addItem(QLayoutItem* item)
{
    m_items.append(item);
}

QLayoutItem* FlowLayout::takeAt(int i)
{
    return (i >= 0 && i < m_items.size()) ? m_items.takeAt(i) : nullptr;
}

void FlowLayout::clear()
{
    while (QLayoutItem* item = takeAt(0)) {
        if (QWidget* w = item->widget()) {
            w->hide();
            w->deleteLater();
        }
        delete item;
    }
}

QSize FlowLayout::minimumSize() const
{
    QSize s;
    for (const auto* item : m_items)
        s = s.expandedTo(item->minimumSize());
    const QMargins m = contentsMargins();
    return s + QSize(m.left() + m.right(), m.top() + m.bottom());
}

void FlowLayout::setGeometry(const QRect& r)
{
    QLayout::setGeometry(r);
    doLayout(r, false);
}

int FlowLayout::doLayout(const QRect& rect, bool testOnly) const
{
    const QMargins m = contentsMargins();
    const QRect r = rect.adjusted(m.left(), m.top(), -m.right(), -m.bottom());
    int x = r.x(), y = r.y(), lineHeight = 0;
    for (QLayoutItem* item : m_items) {
        if (item->widget() && item->widget()->isHidden())
            continue;
        const QSize sz = item->sizeHint();
        int nextX = x + sz.width() + m_h;
        if (nextX - m_h > r.right() + 1 && lineHeight > 0) {
            x = r.x();
            y += lineHeight + m_v;
            nextX = x + sz.width() + m_h;
            lineHeight = 0;
        }
        if (!testOnly)
            item->setGeometry(QRect(QPoint(x, y), sz));
        x = nextX;
        lineHeight = qMax(lineHeight, sz.height());
    }
    return y + lineHeight - rect.y() + m.bottom();
}

// -------------------------------------------------------------- ToggleSwitch

ToggleSwitch::ToggleSwitch(QWidget* parent) : QAbstractButton(parent)
{
    setCheckable(true);
    setCursor(Qt::PointingHandCursor);
    setFixedSize(sizeHint());
}

void ToggleSwitch::paintEvent(QPaintEvent*)
{
    QPainter p(this);
    p.setRenderHint(QPainter::Antialiasing);
    const QRectF r = QRectF(rect()).adjusted(1, 1, -1, -1);
    QColor track = isChecked() ? Theme::Accent : QColor("#2f2742");
    if (m_hover)
        track = track.lighter(115);
    if (!isEnabled())
        track = QColor("#221c2e");
    p.setPen(Qt::NoPen);
    p.setBrush(track);
    p.drawRoundedRect(r, r.height() / 2, r.height() / 2);
    const qreal d = r.height() - 6;
    const qreal x = isChecked() ? r.right() - 3 - d : r.left() + 3;
    p.setBrush(isEnabled() ? QColor("#ffffff") : QColor("#6d6580"));
    p.drawEllipse(QRectF(x, r.top() + 3, d, d));
}

// ------------------------------------------------------------- ClickableCard

ClickableCard::ClickableCard(QWidget* parent) : QFrame(parent)
{
    setProperty("card", true);
    setProperty("clickable", true);
    setCursor(Qt::PointingHandCursor);
    setAttribute(Qt::WA_Hover);
}

void ClickableCard::mouseReleaseEvent(QMouseEvent* e)
{
    if (e->button() == Qt::LeftButton && rect().contains(e->pos()))
        emit clicked();
    QFrame::mouseReleaseEvent(e);
}

// ------------------------------------------------------------------- ArtCard

ArtCard::ArtCard(QWidget* parent) : QWidget(parent)
{
    setCursor(Qt::PointingHandCursor);
    setAttribute(Qt::WA_Hover);
}

void ArtCard::paintEvent(QPaintEvent*)
{
    QPainter p(this);
    p.setRenderHint(QPainter::Antialiasing);
    const QRectF r = QRectF(rect()).adjusted(1, 1, -1, -1);
    const qreal radius = 14;
    QPainterPath path;
    path.addRoundedRect(r, radius, radius);

    p.save();
    p.setClipPath(path);
    p.fillRect(r, Theme::Surface);
    p.drawPixmap(rect(), Art::cover(m_art, size(), devicePixelRatioF()));
    // Darken the bottom so the title stays readable on any art.
    QLinearGradient g(0, height() * 0.35, 0, height());
    g.setColorAt(0, QColor(8, 6, 12, 0));
    g.setColorAt(1, QColor(8, 6, 12, 215));
    p.fillRect(r, g);
    if (!m_selected && !m_hover)
        p.fillRect(r, QColor(8, 6, 12, 55));

    const int pad = qMax(14, width() / 16);
    QFont f = font();
    f.setPointSizeF(m_titlePt);
    f.setWeight(QFont::Bold);
    p.setFont(f);
    const QFontMetrics fm(f);
    QRectF textRect(pad, 0, width() - 2 * pad, height() - pad + 2);
    QFont sf = font();
    sf.setPointSizeF(9.5);
    sf.setWeight(QFont::DemiBold);
    const QFontMetrics sfm(sf);
    if (!m_subtitle.isEmpty()) {
        p.setFont(sf);
        p.setPen(QColor(220, 214, 235, 200));
        p.drawText(textRect, Qt::AlignLeft | Qt::AlignBottom, sfm.elidedText(m_subtitle, Qt::ElideRight, int(textRect.width())));
        textRect.setBottom(textRect.bottom() - sfm.height() - 2);
        p.setFont(f);
    }
    p.setPen(QColor(0, 0, 0, 120)); // soft text shadow
    p.drawText(textRect.translated(0, 2), Qt::AlignLeft | Qt::AlignBottom, fm.elidedText(m_title, Qt::ElideRight, int(textRect.width())));
    p.setPen(Qt::white);
    p.drawText(textRect, Qt::AlignLeft | Qt::AlignBottom, fm.elidedText(m_title, Qt::ElideRight, int(textRect.width())));

    if (!m_badge.isEmpty()) {
        p.setFont(sf);
        const QRectF b(12, 12, sfm.horizontalAdvance(m_badge) + 18, sfm.height() + 8);
        QColor bg = m_badgeColor;
        bg.setAlpha(225);
        p.setPen(Qt::NoPen);
        p.setBrush(bg);
        p.drawRoundedRect(b, b.height() / 2, b.height() / 2);
        p.setPen(Qt::white);
        p.drawText(b, Qt::AlignCenter, m_badge);
    }
    p.restore();

    p.setBrush(Qt::NoBrush);
    if (m_selected)
        p.setPen(QPen(Theme::Accent, 2.5));
    else
        p.setPen(QPen(QColor(255, 255, 255, m_hover ? 70 : 22), 1));
    p.drawPath(path);
}

void ArtCard::mouseReleaseEvent(QMouseEvent* e)
{
    if (e->button() == Qt::LeftButton && rect().contains(e->pos()))
        emit clicked();
    QWidget::mouseReleaseEvent(e);
}

void ArtCard::mouseDoubleClickEvent(QMouseEvent* e)
{
    if (e->button() == Qt::LeftButton)
        emit doubleClicked();
    QWidget::mouseDoubleClickEvent(e);
}

// ---------------------------------------------------------------- ImageCache

ImageCache* ImageCache::instance()
{
    static ImageCache* c = new ImageCache;
    return c;
}

ImageCache::ImageCache()
{
    auto* disk = new QNetworkDiskCache(this);
    disk->setCacheDirectory(QStandardPaths::writableLocation(QStandardPaths::CacheLocation) + "/images");
    disk->setMaximumCacheSize(100 * 1024 * 1024);
    m_nam.setCache(disk);
}

void ImageCache::load(const QString& url, QObject* receiver, std::function<void(const QPixmap&)> cb)
{
    if (url.isEmpty())
        return;
    if (m_cache.contains(url)) {
        cb(m_cache.value(url));
        return;
    }
    const bool started = m_pending.contains(url);
    m_pending[url].append({QPointer<QObject>(receiver), std::move(cb)});
    if (started)
        return;

    QNetworkRequest req{QUrl(url)};
    req.setHeader(QNetworkRequest::UserAgentHeader, "ObsidianClient/1.0");
    req.setAttribute(QNetworkRequest::CacheLoadControlAttribute, QNetworkRequest::PreferCache);
    QNetworkReply* reply = m_nam.get(req);
    connect(reply, &QNetworkReply::finished, this, [this, reply, url] {
        reply->deleteLater();
        QPixmap pm;
        pm.loadFromData(reply->readAll());
        const auto waiters = m_pending.take(url);
        if (pm.isNull())
            return;
        m_cache.insert(url, pm);
        for (const auto& w : waiters)
            if (w.first)
                w.second(pm);
    });
}

// ----------------------------------------------------------------------- Ui

QLabel* Ui::label(const QString& text, const QString& role, QWidget* parent)
{
    auto* l = new QLabel(text, parent);
    if (!role.isEmpty())
        l->setProperty("role", role);
    return l;
}

void Ui::setVariant(QPushButton* b, const QString& variant)
{
    b->setProperty("variant", variant);
    Theme::repolish(b);
}

QPushButton* Ui::button(const QString& text, const QString& iconName, const QString& variant, QWidget* parent)
{
    auto* b = new QPushButton(text, parent);
    b->setCursor(Qt::PointingHandCursor);
    if (!variant.isEmpty())
        b->setProperty("variant", variant);
    if (!iconName.isEmpty()) {
        const bool light = variant == "primary" || variant == "play" || variant == "stop";
        b->setIcon(Theme::icon(iconName, light ? QColor("#ffffff") : Theme::Text, 18));
        b->setIconSize(QSize(16, 16));
    }
    return b;
}

QPushButton* Ui::iconButton(const QString& iconName, const QString& tooltip, QWidget* parent)
{
    auto* b = new QPushButton(parent);
    b->setProperty("variant", "ghost");
    b->setCursor(Qt::PointingHandCursor);
    b->setIcon(Theme::icon(iconName, Theme::Muted, 20));
    b->setIconSize(QSize(18, 18));
    b->setToolTip(tooltip);
    b->setFixedSize(34, 34);
    return b;
}

QFrame* Ui::card(QWidget* parent)
{
    auto* f = new QFrame(parent);
    f->setProperty("card", true);
    return f;
}

QFrame* Ui::divider()
{
    auto* f = new QFrame;
    f->setObjectName("Divider");
    return f;
}
