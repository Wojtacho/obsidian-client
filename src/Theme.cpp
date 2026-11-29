#include "Theme.h"

#include <QDir>
#include <QFile>
#include <QHash>
#include <QLinearGradient>
#include <QPainter>
#include <QPainterPath>
#include <QStandardPaths>
#include <QStyle>
#include <QSvgRenderer>
#include <QWidget>

namespace {

const QHash<QString, QString>& iconBodies()
{
    static const QHash<QString, QString> m = {
        {"home", R"(<path d="M3 10.5 12 3l9 7.5"/><path d="M5 9v12h14V9"/><path d="M10 21v-6h4v6"/>)"},
        {"library", R"(<rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/><rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/>)"},
        {"compass", R"(<circle cx="12" cy="12" r="9"/><path d="M15.5 8.5l-2 5-5 2 2-5z"/>)"},
        {"search", R"(<circle cx="11" cy="11" r="7"/><path d="M20 20l-4-4"/>)"},
        {"settings", R"(<path d="M4 6h9M19 6h1M4 12h3M11 12h9M4 18h11M19 18h1"/><circle cx="16" cy="6" r="2.5"/><circle cx="9" cy="12" r="2.5"/><circle cx="17" cy="18" r="2.5"/>)"},
        {"play", R"(<path d="M7 4.5v15l13-7.5z" fill="%C" stroke="%C" stroke-width="1.5"/>)"},
        {"stop", R"(<rect x="6" y="6" width="12" height="12" rx="2" fill="%C"/>)"},
        {"folder", R"(<path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/>)"},
        {"plus", R"(<path d="M12 5v14M5 12h14"/>)"},
        {"trash", R"(<path d="M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3"/>)"},
        {"more", R"(<circle cx="5" cy="12" r="1.6" fill="%C"/><circle cx="12" cy="12" r="1.6" fill="%C"/><circle cx="19" cy="12" r="1.6" fill="%C"/>)"},
        {"download", R"(<path d="M12 4v11M7 10l5 5 5-5M5 20h14"/>)"},
        {"check", R"(<path d="M5 12.5l4.5 4.5L19 7.5"/>)"},
        {"back", R"(<path d="M15 5l-7 7 7 7"/>)"},
        {"chevron-down", R"(<path d="M6 9l6 6 6-6"/>)"},
        {"user", R"(<circle cx="12" cy="8" r="4"/><path d="M4 21c1.5-4 4.5-6 8-6s6.5 2 8 6"/>)"},
        {"file-plus", R"(<path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z"/><path d="M14 3v5h5M12 11v6M9 14h6"/>)"},
        {"x", R"(<path d="M6 6l12 12M18 6 6 18"/>)"},
        {"minus", R"(<path d="M5 12h14"/>)"},
        {"maximize", R"(<rect x="5" y="5" width="14" height="14" rx="2"/>)"},
        {"restore", R"(<rect x="4" y="8" width="12" height="12" rx="2"/><path d="M8 8V6a2 2 0 0 1 2-2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-2"/>)"},
        {"grid", R"(<g fill="%C" stroke="none"><circle cx="5" cy="5" r="2.1"/><circle cx="12" cy="5" r="2.1"/><circle cx="19" cy="5" r="2.1"/><circle cx="5" cy="12" r="2.1"/><circle cx="12" cy="12" r="2.1"/><circle cx="19" cy="12" r="2.1"/><circle cx="5" cy="19" r="2.1"/><circle cx="12" cy="19" r="2.1"/><circle cx="19" cy="19" r="2.1"/></g>)"},
        {"bolt", R"(<path d="M13 3 5 13.5h6L10 21l8-10.5h-6z"/>)"},
        {"box", R"(<path d="M12 3l8 4.5v9L12 21l-8-4.5v-9z"/><path d="M4 7.5l8 4.5 8-4.5M12 12v9"/>)"},
        {"edit", R"(<path d="M4 20h4L19 9l-4-4L4 16z"/><path d="M13.5 6.5l4 4"/>)"},
        {"terminal", R"(<rect x="3" y="4" width="18" height="16" rx="2"/><path d="M7 9l3 3-3 3M12 15h5"/>)"},
        {"refresh", R"(<path d="M20 11a8 8 0 1 0-2.3 5.7"/><path d="M20 4v7h-7"/>)"},
        {"clock", R"(<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>)"},
        {"copy", R"(<rect x="8" y="8" width="12" height="12" rx="2"/><path d="M16 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h2"/>)"},
        {"external", R"(<path d="M14 4h6v6M20 4l-9 9M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5"/>)"},
        {"log-out", R"(<path d="M15 4h4a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1h-4M10 16l-4-4 4-4M6 12h10"/>)"},
        {"cpu", R"(<rect x="6" y="6" width="12" height="12" rx="2"/><path d="M9 2v4M15 2v4M9 18v4M15 18v4M2 9h4M2 15h4M18 9h4M18 15h4"/>)"},
        {"shield", R"(<path d="M12 3l8 3v6c0 4.5-3.5 8-8 9-4.5-1-8-4.5-8-9V6z"/>)"},
        {"microsoft", R"(<rect x="3" y="3" width="8.5" height="8.5" fill="#f25022" stroke="none"/><rect x="12.5" y="3" width="8.5" height="8.5" fill="#7fba00" stroke="none"/><rect x="3" y="12.5" width="8.5" height="8.5" fill="#00a4ef" stroke="none"/><rect x="12.5" y="12.5" width="8.5" height="8.5" fill="#ffb900" stroke="none"/>)"},
    };
    return m;
}

QPixmap renderSvg(const QByteArray& svg, int px)
{
    const qreal dpr = 2.0; // render at 2x so icons stay sharp on HiDPI screens
    QPixmap pm(int(px * dpr), int(px * dpr));
    pm.fill(Qt::transparent);
    QSvgRenderer r(svg);
    QPainter p(&pm);
    p.setRenderHint(QPainter::Antialiasing);
    r.render(&p);
    p.end();
    pm.setDevicePixelRatio(dpr);
    return pm;
}

QString chevronPath()
{
    // QSS can only reference image files, so write the combo box arrow to the cache dir once.
    static QString path;
    if (path.isEmpty()) {
        const QString dir = QStandardPaths::writableLocation(QStandardPaths::CacheLocation);
        QDir().mkpath(dir);
        path = dir + "/chevron-down.svg";
        QFile f(path);
        if (f.open(QIODevice::WriteOnly))
            f.write(R"(<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="#9d95b1" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M6 9l6 6 6-6"/></svg>)");
    }
    return path;
}

} // namespace

QString Theme::styleSheet()
{
    QString s = R"(
* { font-family: "Inter", "Noto Sans", "Cantarell", "Segoe UI", sans-serif; color: #ece8f5; outline: 0; }
QMainWindow, QDialog, QMessageBox { background: #0c0a10; }
QStackedWidget, QStackedWidget > QWidget { background: transparent; }
QFrame#TitleBar { background: transparent; }
QLabel#Wordmark { color: #f3efff; }

QPushButton[variant="nav"] { background: transparent; border: 1px solid transparent; border-radius: 10px;
  padding: 8px 16px; color: rgba(236,232,245,0.55); font-size: 11pt; font-weight: 600; }
QPushButton[variant="nav"]:hover { color: #ece8f5; }
QPushButton[variant="nav"]:checked { color: #ffffff; background: rgba(255,255,255,0.08); border-color: rgba(255,255,255,0.10); }
QPushButton[variant="winctl"], QPushButton[variant="winclose"] { background: transparent; border: none; border-radius: 8px; padding: 0; }
QPushButton[variant="winctl"]:hover { background: rgba(255,255,255,0.10); }
QPushButton[variant="winclose"]:hover { background: #e2445f; }
QPushButton[variant="tile"] { background: rgba(30,25,41,0.72); border: 1px solid rgba(255,255,255,0.08); border-radius: 14px;
  font-size: 11pt; font-weight: 700; color: #ece8f5; }
QPushButton[variant="tile"]:hover { background: rgba(42,34,58,0.85); border-color: rgba(255,255,255,0.22); }
QFrame#Pill { background: rgba(22,18,30,0.80); border: 1px solid rgba(255,255,255,0.08); border-radius: 12px; }

QToolButton#AvatarButton { background: transparent; border: 2px solid rgba(255,255,255,0.14); border-radius: 20px; padding: 0; }
QToolButton#AvatarButton:hover { border-color: #a06bff; }

QFrame[card="true"] { background: rgba(22,18,30,0.80); border: 1px solid rgba(255,255,255,0.07); border-radius: 14px; }
QFrame[card="true"][clickable="true"]:hover { background: rgba(30,24,42,0.88); border-color: rgba(255,255,255,0.16); }
QFrame#Divider { background: rgba(255,255,255,0.07); max-height: 1px; min-height: 1px; border: none; }

QLabel { background: transparent; }
QLabel[role="h1"] { font-size: 22pt; font-weight: 800; }
QLabel[role="display"] { font-size: 46pt; font-weight: 800; color: #ffffff; }
QLabel[role="heroSub"] { font-size: 12.5pt; font-weight: 600; color: rgba(236,232,245,0.72); }
QLabel[role="heroStatus"] { color: rgba(236,232,245,0.70); font-weight: 600; }
QLabel[role="h2"] { font-size: 14pt; font-weight: 700; }
QLabel[role="h3"] { font-size: 11pt; font-weight: 700; }
QLabel[role="muted"] { color: #9d95b1; }
QLabel[role="faint"] { color: #6d6580; font-size: 9pt; }
QLabel[role="eyebrow"] { color: #b48aff; font-size: 8.5pt; font-weight: 700; letter-spacing: 1.5px; }
QLabel[role="badge"] { background: #2a2040; color: #cdb4ff; border-radius: 7px; padding: 2px 8px; font-size: 8.5pt; font-weight: 700; }
QLabel[role="chip"] { background: #1e1929; color: #b9b1cc; border: 1px solid #2a2338; border-radius: 8px; padding: 3px 9px; font-size: 9pt; }
QLabel[role="success"] { color: #3ddc84; font-weight: 600; }
QLabel[role="error"] { color: #ff5470; }

QPushButton { background: #1e1929; border: 1px solid #2c2540; border-radius: 10px; padding: 8px 14px; font-weight: 600; }
QPushButton:hover { background: #262036; border-color: #3a3050; }
QPushButton:pressed { background: #19151f; }
QPushButton:disabled { color: #6d6580; background: #17131e; border-color: #221c2e; }
QPushButton[variant="primary"] { background: #7c4dff; border: 1px solid #7c4dff; color: #ffffff; }
QPushButton[variant="primary"]:hover { background: #9068ff; border-color: #9068ff; }
QPushButton[variant="primary"]:pressed { background: #6a3cf0; }
QPushButton[variant="primary"]:disabled { background: #3a2c5a; border-color: #3a2c5a; color: #a89cc4; }
QPushButton[variant="play"] { border: none; border-radius: 10px; color: #ffffff; font-size: 12pt; font-weight: 800; padding: 10px 30px;
  background: #7c4dff; }
QPushButton[variant="play"]:hover { background: #9068ff; }
QPushButton[variant="play"]:pressed { background: #6a3cf0; }
QPushButton[variant="play"]:disabled { background: #3a2c5a; color: #b9aed6; }
QPushButton[variant="stop"] { border: none; border-radius: 10px; color: #ffffff; font-size: 12pt; font-weight: 800; padding: 10px 28px; background: #e2445f; }
QPushButton[variant="stop"]:hover { background: #f05a73; }
QPushButton[variant="danger"] { background: transparent; border: 1px solid #5a2433; color: #ff7a8f; }
QPushButton[variant="danger"]:hover { background: #2a1219; }
QPushButton[variant="ghost"] { background: transparent; border: none; padding: 6px; border-radius: 8px; }
QPushButton[variant="ghost"]:hover { background: #221c2e; }
QPushButton[variant="pill"] { background: transparent; border: none; border-radius: 9px; padding: 7px 14px; color: #9d95b1; }
QPushButton[variant="pill"]:hover { color: #ece8f5; background: #19151f; }
QPushButton[variant="pill"]:checked { color: #ffffff; background: #2a2040; }

QLineEdit, QComboBox, QPlainTextEdit, QSpinBox {
  background: rgba(14,11,20,0.85); border: 1px solid rgba(255,255,255,0.09); border-radius: 10px; padding: 7px 10px;
  selection-background-color: #a06bff; selection-color: #ffffff; }
QLineEdit:focus, QComboBox:focus, QPlainTextEdit:focus, QSpinBox:focus { border-color: #a06bff; }
QLineEdit:disabled, QComboBox:disabled { color: #6d6580; }
QComboBox { padding-right: 28px; }
QComboBox::drop-down { border: none; width: 28px; subcontrol-origin: padding; subcontrol-position: center right; }
QComboBox::down-arrow { image: url(%CHEVRON%); width: 14px; height: 14px; }
QComboBox QAbstractItemView { background: #16121e; border: 1px solid #2a2338; border-radius: 8px; padding: 4px;
  selection-background-color: #2a2040; selection-color: #ffffff; outline: 0; }
QPlainTextEdit#LogView { font-family: "JetBrains Mono", "Fira Code", "DejaVu Sans Mono", monospace; font-size: 9pt;
  background: #0a080e; border-radius: 12px; padding: 8px; }

QScrollArea, QScrollArea > QWidget, QScrollArea > QWidget > QWidget { background: transparent; border: none; }
QScrollBar:vertical { background: transparent; width: 10px; margin: 4px 2px; }
QScrollBar::handle:vertical { background: #2a2338; border-radius: 3px; min-height: 36px; }
QScrollBar::handle:vertical:hover { background: #3d3355; }
QScrollBar:horizontal { background: transparent; height: 10px; margin: 2px 4px; }
QScrollBar::handle:horizontal { background: #2a2338; border-radius: 3px; min-width: 36px; }
QScrollBar::add-line, QScrollBar::sub-line { width: 0; height: 0; }
QScrollBar::add-page, QScrollBar::sub-page { background: none; }

QProgressBar { background: #221c2e; border: none; border-radius: 3px; max-height: 6px; min-height: 6px; }
QProgressBar::chunk { background: qlineargradient(x1:0, y1:0, x2:1, y2:0, stop:0 #b88cff, stop:1 #7a45f5); border-radius: 3px; }

QSlider::groove:horizontal { height: 6px; background: #221c2e; border-radius: 3px; }
QSlider::sub-page:horizontal { background: #a06bff; border-radius: 3px; }
QSlider::handle:horizontal { background: #ffffff; width: 16px; height: 16px; margin: -5px 0; border-radius: 8px; }

QRadioButton, QCheckBox { spacing: 8px; }
QToolTip { background: #1e1929; color: #ece8f5; border: 1px solid #2f2742; padding: 6px 8px; border-radius: 6px; }
QMenu { background: #16121e; border: 1px solid #2a2338; border-radius: 10px; padding: 6px; }
QMenu::item { padding: 8px 22px 8px 12px; border-radius: 6px; }
QMenu::item:selected { background: #2a2040; }
QMenu::separator { height: 1px; background: #2a2338; margin: 4px 6px; }
QMessageBox QLabel { min-width: 320px; }
QPushButton[variant="play"], QPushButton[variant="stop"] { min-height: 24px; }
QPushButton[compact="true"] { padding: 0; border-radius: 19px; border: none; min-width: 38px; max-width: 38px; min-height: 38px; max-height: 38px; font-size: 1pt; }
QLabel#Toast { background: #1e1929; border: 1px solid #3a2f52; border-radius: 12px; padding: 12px 16px; font-weight: 600; }
QLabel#Avatar { border-radius: 8px; }
)";
    s.replace("%CHEVRON%", chevronPath());
    return s;
}

QPixmap Theme::iconPixmap(const QString& name, const QColor& color, int px)
{
    QString body = iconBodies().value(name, iconBodies().value("box"));
    body.replace("%C", color.name());
    const QString svg = QStringLiteral(
        R"(<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="%1" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">%2</svg>)")
                            .arg(color.name(), body);
    return renderSvg(svg.toUtf8(), px);
}

QIcon Theme::icon(const QString& name, const QColor& color, int px)
{
    QIcon ic;
    ic.addPixmap(iconPixmap(name, color, px), QIcon::Normal);
    ic.addPixmap(iconPixmap(name, Faint, px), QIcon::Disabled);
    return ic;
}

QPixmap Theme::logo(int px)
{
    static const QByteArray svg = R"svg(<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">
<defs>
 <linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#d4b8ff"/><stop offset="1" stop-color="#6a35e8"/></linearGradient>
 <linearGradient id="d" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#2a1d45"/><stop offset="1" stop-color="#120d1d"/></linearGradient>
</defs>
<path d="M32 3 L56 17 L56 47 L32 61 L8 47 L8 17 Z" fill="url(#d)" stroke="url(#g)" stroke-width="3" stroke-linejoin="round"/>
<path d="M32 13 L45 21 L41 43 L32 51 L23 43 L19 21 Z" fill="url(#g)"/>
<path d="M19 21 L32 29 L45 21 M32 29 L32 51" fill="none" stroke="#1a1229" stroke-width="2" stroke-opacity="0.55" stroke-linejoin="round"/>
<path d="M32 13 L38 17 L32 21 L26 17 Z" fill="#ffffff" fill-opacity="0.35"/>
</svg>)svg";
    return renderSvg(svg, px);
}

QPixmap Theme::instanceTile(const QString& name, bool obsidian, int px)
{
    const qreal dpr = 2.0;
    QPixmap pm(int(px * dpr), int(px * dpr));
    pm.fill(Qt::transparent);
    pm.setDevicePixelRatio(dpr);
    QPainter p(&pm);
    p.setRenderHint(QPainter::Antialiasing);
    QPainterPath path;
    path.addRoundedRect(QRectF(0, 0, px, px), px * 0.22, px * 0.22);

    if (obsidian) {
        QLinearGradient g(0, 0, px, px);
        g.setColorAt(0, QColor("#2b1a4d"));
        g.setColorAt(1, QColor("#120d1d"));
        p.fillPath(path, g);
        const int inner = int(px * 0.7);
        p.drawPixmap(QRect((px - inner) / 2, (px - inner) / 2, inner, inner), logo(inner));
    } else {
        const uint h = qHash(name) % 360;
        QLinearGradient g(0, 0, px, px);
        g.setColorAt(0, QColor::fromHsv(int(h), 120, 150));
        g.setColorAt(1, QColor::fromHsv(int((h + 40) % 360), 160, 70));
        p.fillPath(path, g);
        QString initials;
        for (const QString& w : name.split(' ', Qt::SkipEmptyParts)) {
            initials += w.at(0).toUpper();
            if (initials.size() == 2)
                break;
        }
        QFont f = p.font();
        f.setPixelSize(int(px * 0.38));
        f.setBold(true);
        p.setFont(f);
        p.setPen(QColor(255, 255, 255, 235));
        p.drawText(QRectF(0, 0, px, px), Qt::AlignCenter, initials.isEmpty() ? "?" : initials);
    }
    return pm;
}

QPixmap Theme::rounded(const QPixmap& src, int px, int radius)
{
    const qreal dpr = 2.0;
    QPixmap pm(int(px * dpr), int(px * dpr));
    pm.fill(Qt::transparent);
    pm.setDevicePixelRatio(dpr);
    QPainter p(&pm);
    p.setRenderHint(QPainter::Antialiasing);
    p.setRenderHint(QPainter::SmoothPixmapTransform);
    QPainterPath path;
    path.addRoundedRect(QRectF(0, 0, px, px), radius, radius);
    p.setClipPath(path);
    p.fillPath(path, Surface2);
    p.drawPixmap(QRect(0, 0, px, px), src);
    return pm;
}

QPixmap Theme::circle(const QPixmap& src, int px)
{
    return rounded(src, px, px / 2);
}

void Theme::repolish(QWidget* w)
{
    w->style()->unpolish(w);
    w->style()->polish(w);
    w->update();
}

QString Theme::formatCount(qint64 n)
{
    if (n >= 1000000)
        return QString::number(n / 1e6, 'f', n >= 10000000 ? 0 : 1) + "M";
    if (n >= 1000)
        return QString::number(n / 1e3, 'f', n >= 10000 ? 0 : 1) + "k";
    return QString::number(n);
}

QString Theme::formatDuration(qint64 secs)
{
    if (secs < 60)
        return secs <= 0 ? QStringLiteral("never played") : QStringLiteral("%1s").arg(secs);
    if (secs < 3600)
        return QStringLiteral("%1 min").arg(secs / 60);
    return QStringLiteral("%1 h %2 min").arg(secs / 3600).arg((secs % 3600) / 60);
}
