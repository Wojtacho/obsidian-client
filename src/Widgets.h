#pragma once

#include <QAbstractButton>
#include <QFrame>
#include <QHash>
#include <QImage>
#include <QLayout>
#include <QNetworkAccessManager>
#include <QPixmap>
#include <QPointer>
#include <functional>

class QLabel;
class QPushButton;

// Lays children out left-to-right, wrapping to new rows (for card grids).
class FlowLayout : public QLayout {
public:
    explicit FlowLayout(QWidget* parent = nullptr, int hSpacing = 14, int vSpacing = 14);
    ~FlowLayout() override;
    void addItem(QLayoutItem* item) override;
    int count() const override { return int(m_items.size()); }
    QLayoutItem* itemAt(int i) const override { return m_items.value(i); }
    QLayoutItem* takeAt(int i) override;
    Qt::Orientations expandingDirections() const override { return {}; }
    bool hasHeightForWidth() const override { return true; }
    int heightForWidth(int w) const override { return doLayout(QRect(0, 0, w, 0), true); }
    QSize sizeHint() const override { return minimumSize(); }
    QSize minimumSize() const override;
    void setGeometry(const QRect& r) override;
    void clear(); // deletes all widgets

private:
    int doLayout(const QRect& r, bool testOnly) const;
    QList<QLayoutItem*> m_items;
    int m_h, m_v;
};

class ToggleSwitch : public QAbstractButton {
    Q_OBJECT
public:
    explicit ToggleSwitch(QWidget* parent = nullptr);
    QSize sizeHint() const override { return {40, 22}; }

protected:
    void paintEvent(QPaintEvent*) override;
    void enterEvent(QEnterEvent*) override { m_hover = true; update(); }
    void leaveEvent(QEvent*) override { m_hover = false; update(); }

private:
    bool m_hover = false;
};

// A card frame that emits clicked() when pressed.
class ClickableCard : public QFrame {
    Q_OBJECT
public:
    explicit ClickableCard(QWidget* parent = nullptr);
signals:
    void clicked();

protected:
    void mouseReleaseEvent(QMouseEvent* e) override;
};

// Large card showing instance art with the title drawn over it (Home and Library).
class ArtCard : public QWidget {
    Q_OBJECT
public:
    explicit ArtCard(QWidget* parent = nullptr);
    void setArt(const QImage& img) { m_art = img; update(); }
    void setTitle(const QString& t) { m_title = t; update(); }
    void setSubtitle(const QString& t) { m_subtitle = t; update(); }
    void setBadge(const QString& t, const QColor& c) { m_badge = t; m_badgeColor = c; update(); }
    void setSelected(bool s) { m_selected = s; update(); }
    void setTitleSize(int pt) { m_titlePt = pt; update(); }
signals:
    void clicked();
    void doubleClicked();

protected:
    void paintEvent(QPaintEvent*) override;
    void enterEvent(QEnterEvent*) override { m_hover = true; update(); }
    void leaveEvent(QEvent*) override { m_hover = false; update(); }
    void mouseReleaseEvent(QMouseEvent* e) override;
    void mouseDoubleClickEvent(QMouseEvent* e) override;

private:
    QImage m_art;
    QString m_title, m_subtitle, m_badge;
    QColor m_badgeColor;
    bool m_selected = false, m_hover = false;
    int m_titlePt = 20;
};

// Async image loader with memory + disk cache. GUI thread only.
class ImageCache : public QObject {
    Q_OBJECT
public:
    static ImageCache* instance();
    // Calls cb (on the GUI thread) once the image is available, as long as receiver is alive.
    void load(const QString& url, QObject* receiver, std::function<void(const QPixmap&)> cb);

private:
    ImageCache();
    QNetworkAccessManager m_nam;
    QHash<QString, QPixmap> m_cache;
    QHash<QString, QList<QPair<QPointer<QObject>, std::function<void(const QPixmap&)>>>> m_pending;
};

namespace Ui {
QLabel* label(const QString& text, const QString& role = {}, QWidget* parent = nullptr);
QPushButton* button(const QString& text, const QString& iconName = {}, const QString& variant = {},
                    QWidget* parent = nullptr);
QPushButton* iconButton(const QString& iconName, const QString& tooltip, QWidget* parent = nullptr);
QFrame* card(QWidget* parent = nullptr);
QFrame* divider();
void setVariant(QPushButton* b, const QString& variant);
}
