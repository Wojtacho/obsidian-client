#pragma once

#include <QColor>
#include <QIcon>
#include <QPixmap>
#include <QString>

class QWidget;

namespace Theme {

// Palette
inline const QColor Bg("#0c0a10");
inline const QColor Sidebar("#110e17");
inline const QColor Surface("#16121e");
inline const QColor Surface2("#1e1929");
inline const QColor Border("#2a2338");
inline const QColor Text("#ece8f5");
inline const QColor Muted("#9d95b1");
inline const QColor Faint("#6d6580");
inline const QColor Accent("#a06bff");
inline const QColor AccentHover("#b48aff");
inline const QColor Success("#3ddc84");
inline const QColor Danger("#ff5470");

QString styleSheet();

// Line icons drawn from built-in SVG, tinted with the given color.
QIcon icon(const QString& name, const QColor& color = Text, int px = 20);
QPixmap iconPixmap(const QString& name, const QColor& color, int px);

QPixmap logo(int px);                                  // Obsidian crystal logo
QPixmap instanceTile(const QString& name, bool obsidian, int px); // generated instance icon
QPixmap rounded(const QPixmap& src, int px, int radius);           // scale + round corners
QPixmap circle(const QPixmap& src, int px);

// Re-apply style after changing a dynamic property used in QSS selectors.
void repolish(QWidget* w);

QString formatCount(qint64 n);     // 1.2M, 34.5k
QString formatDuration(qint64 secs);
}
