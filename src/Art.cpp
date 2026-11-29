#include "Art.h"
#include "Instance.h"

#include <QDir>
#include <QDirIterator>
#include <QFileInfo>
#include <QHash>
#include <QPainter>
#include <QPainterPath>
#include <QtMath>
#include <cmath>

namespace {

constexpr int W = 480, H = 270, B = 8; // canvas size and block size (in canvas pixels)

quint32 hash(quint32 a, quint32 b = 0, quint32 c = 0, quint32 d = 0)
{
    quint32 h = a * 0x9E3779B1u ^ (b + 0x7F4A7C15u) * 0x85EBCA77u ^ (c + 0x165667B1u) * 0xC2B2AE3Du
              ^ (d + 0x27D4EB2Fu) * 0x27D4EB2Fu;
    h ^= h >> 15;
    h *= 0x2C1B3C6Du;
    h ^= h >> 12;
    h *= 0x297A2D39u;
    h ^= h >> 15;
    return h;
}

double rnd(quint32 a, quint32 b = 0, quint32 c = 0, quint32 d = 0) // [0, 1)
{
    return hash(a, b, c, d) / 4294967296.0;
}

QRgb shade(const QColor& c, int delta)
{
    return qRgb(qBound(0, c.red() + delta, 255), qBound(0, c.green() + delta, 255), qBound(0, c.blue() + delta, 255));
}

QColor mix(const QColor& a, const QColor& b, double t)
{
    return QColor::fromRgbF(a.redF() + (b.redF() - a.redF()) * t, a.greenF() + (b.greenF() - a.greenF()) * t,
                            a.blueF() + (b.blueF() - a.blueF()) * t);
}

// Smooth 1D terrain height (in blocks) built from a few seeded sine waves.
int heightAt(quint32 seed, int layer, int col, double base, double amp)
{
    double h = base;
    for (int k = 0; k < 3; ++k) {
        const double f = (0.09 + 0.11 * k) * (1.0 + rnd(seed, layer, k) * 0.6);
        const double ph = rnd(seed, layer, k, 7) * 6.283;
        h += amp / (k + 1) * std::sin(col * f + ph);
    }
    return int(std::round(h));
}

// Fills one block with a noisy texture.
void block(QImage& img, int bx, int by, const QColor& base, quint32 seed, int spread = 14, int bevel = 6)
{
    for (int y = 0; y < B; ++y)
        for (int x = 0; x < B; ++x) {
            const int px = bx * B + x, py = by * B + y;
            if (px < 0 || py < 0 || px >= W || py >= H)
                continue;
            int d = int((rnd(seed, px, py, 3) - 0.5) * 2 * spread);
            if (y == 0 || x == 0)
                d += bevel; // faint bevel so blocks read as blocks
            if (y == B - 1 || x == B - 1)
                d -= bevel;
            img.setPixel(px, py, shade(base, d));
        }
}

void blendPixel(QImage& img, int x, int y, const QColor& c, double a)
{
    if (x < 0 || y < 0 || x >= W || y >= H)
        return;
    const QColor o = QColor::fromRgb(img.pixel(x, y));
    img.setPixel(x, y, mix(o, c, qBound(0.0, a, 1.0)).rgb());
}

} // namespace

QImage Art::scene(quint32 seed, int hue, bool portal)
{
    QImage img(W, H, QImage::Format_RGB32);
    const int cols = W / B, rows = (H + B - 1) / B;

    // Time of day: the portal scene is always night, other scenes vary.
    const int tod = portal ? 0 : int(hash(seed, 99) % 3); // 0 night, 1 dusk, 2 day
    QColor skyTop, skyLow;
    if (tod == 0) {
        skyTop = QColor::fromHsv(hue, 150, 28);
        skyLow = QColor::fromHsv((hue + 20) % 360, 130, 78);
    } else if (tod == 1) {
        skyTop = QColor::fromHsv((hue + 240) % 360, 120, 70);
        skyLow = QColor::fromHsv(20, 150, 190);
    } else {
        skyTop = QColor::fromHsv(205, 140, 200);
        skyLow = QColor::fromHsv(195, 60, 235);
    }

    // Sky gradient, dithered in bands so it still looks pixelated.
    for (int y = 0; y < H; ++y) {
        const double t = qBound(0.0, y / (H * 0.75), 1.0);
        for (int x = 0; x < W; ++x) {
            const double jitter = (rnd(seed, x / 2, y / 2, 11) - 0.5) * 0.06;
            img.setPixel(x, y, mix(skyTop, skyLow, qBound(0.0, std::floor((t + jitter) * 10) / 10, 1.0)).rgb());
        }
    }

    // Stars, or clouds by day.
    if (tod != 2) {
        for (int i = 0; i < 110; ++i) {
            const int x = int(rnd(seed, i, 21) * W), y = int(rnd(seed, i, 22) * H * 0.45);
            blendPixel(img, x, y, Qt::white, 0.25 + rnd(seed, i, 23) * 0.5);
        }
    } else {
        for (int c = 0; c < 5; ++c) {
            const int cx = int(rnd(seed, c, 31) * W), cy = 10 + int(rnd(seed, c, 32) * 40);
            const int len = 3 + int(rnd(seed, c, 33) * 5);
            for (int k = 0; k < len; ++k)
                for (int y = 0; y < 4; ++y)
                    for (int x = 0; x < 6; ++x)
                        blendPixel(img, cx + k * 6 + x, cy + y + ((k % 3 == 1) ? -3 : 0), Qt::white, 0.75);
        }
    }

    // Square moon / sun.
    {
        const int mx = int(W * (0.48 + rnd(seed, 41) * 0.2)), my = 78 + int(rnd(seed, 42) * 20);
        const QColor body = tod == 2 ? QColor("#fff6c8") : QColor("#e9e4f4");
        for (int y = -9; y < 9; ++y)
            for (int x = -9; x < 9; ++x) {
                const bool core = qAbs(x + 0.5) < 6 && qAbs(y + 0.5) < 6;
                blendPixel(img, mx + x, my + y, body, core ? 1.0 : 0.18);
            }
        if (tod != 2)
            for (int k = 0; k < 4; ++k) // craters
                blendPixel(img, mx - 4 + int(rnd(seed, k, 43) * 8), my - 4 + int(rnd(seed, k, 44) * 8),
                           QColor("#b9b2c9"), 0.9);
    }

    // Far hills: flat, foggy blocks.
    const QColor fog = mix(skyLow, skyTop, 0.25);
    const QColor farCol = tod == 2 ? QColor::fromHsv(140, 60, 120) : QColor::fromHsv(hue, 90, 55);
    for (int c = 0; c < cols; ++c) {
        const int h = heightAt(seed, 1, c, rows * 0.56, 4.0);
        for (int r = rows - h; r < rows; ++r)
            block(img, c, r, mix(farCol, fog, 0.55), seed + 5, 3, 1);
    }

    // Near terrain. The portal sits on a flat shelf right of centre.
    const int portalCol = int(cols * 0.62);
    const QColor grass = tod == 2 ? QColor::fromHsv((100 + hue / 6) % 360, 150, 150)
                                  : QColor::fromHsv((hue + 330) % 360, 120, tod == 0 ? 95 : 120);
    const QColor dirt = tod == 2 ? QColor("#6b4a32") : QColor::fromHsv((hue + 10) % 360, 60, 58);
    const QColor stone = tod == 2 ? QColor("#6e6e74") : QColor::fromHsv(hue, 30, 44);
    QVector<int> surface(cols);
    for (int c = 0; c < cols; ++c) {
        int h = heightAt(seed, 2, c, rows * 0.42, 3.0);
        if (portal && qAbs(c - (portalCol + 1)) <= 3)
            h = heightAt(seed, 2, portalCol + 1, rows * 0.42, 3.0);
        h = qMax(h, 3);
        surface[c] = rows - h;
        for (int r = rows - h; r < rows; ++r) {
            const int depth = r - (rows - h);
            const QColor col = depth == 0 ? grass : depth < 3 ? dirt : stone;
            block(img, c, r, col, seed + 9, depth == 0 ? 7 : 9);
            if (depth == 0) // grass drips over the dirt below
                for (int x = 0; x < B; ++x)
                    if (rnd(seed, c, x, 51) < 0.45 && (r + 1) * B < H)
                        img.setPixel(c * B + x, (r + 1) * B, shade(grass, -12));
        }
    }

    // A few block trees (kept away from the portal and from the text area on the left).
    {
        for (int t = 0; t < 5; ++t) {
            const int c = int(cols * (0.3 + rnd(seed, t, 61) * 0.66));
            if (portal && qAbs(c - portalCol - 1) < 6)
                continue;
            if (c < 2 || c >= cols - 2)
                continue;
            const int top = surface[c];
            const int trunkH = 3 + int(rnd(seed, t, 62) * 2);
            const QColor wood = QColor::fromHsv(25, 120, tod == 2 ? 110 : 70);
            const QColor leaves = tod == 2 ? QColor::fromHsv(110, 150, 110) : QColor::fromHsv((hue + 300) % 360, 110, 75);
            for (int k = 1; k <= trunkH; ++k)
                block(img, c, top - k, wood, seed + 13, 10);
            for (int dy = 0; dy < 3; ++dy)
                for (int dx = -2 + (dy == 0); dx <= 2 - (dy == 0); ++dx)
                    block(img, c + dx, top - trunkH - 1 - dy + 1, leaves, seed + 17, 12);
        }
    }

    if (portal) {
        // Obsidian frame: 4 wide, 5 tall, 2x3 opening.
        const QColor obsidian("#1a1026");
        const int base = surface[portalCol + 1];
        for (int dy = 1; dy <= 5; ++dy)
            for (int dx = 0; dx < 4; ++dx) {
                const bool frame = dx == 0 || dx == 3 || dy == 1 || dy == 5;
                if (frame) {
                    block(img, portalCol + dx, base - dy, obsidian, seed + 19, 8);
                    for (int s = 0; s < 3; ++s) // purple specks
                        img.setPixel((portalCol + dx) * B + int(rnd(seed, dx, dy, s) * B),
                                     (base - dy) * B + int(rnd(seed, dx, dy, s + 9) * B), qRgb(120, 60, 200));
                }
            }
        // Swirling portal surface.
        const QRect hole((portalCol + 1) * B, (base - 4) * B, 2 * B, 3 * B);
        for (int y = hole.top(); y <= hole.bottom(); ++y)
            for (int x = hole.left(); x <= hole.right(); ++x) {
                const double v = std::sin(x * 0.9 + y * 0.35) + std::sin(y * 0.7 - x * 0.4) + rnd(seed, x, y, 71) * 0.8;
                const double t = qBound(0.0, (v + 2) / 4.8, 1.0);
                img.setPixel(x, y, mix(QColor("#4a0fb0"), QColor("#d59cff"), std::floor(t * 4) / 4).rgb());
            }
        // Glow and floating particles.
        const QPointF centre = QRectF(hole).center();
        for (int y = 0; y < H; ++y)
            for (int x = 0; x < W; ++x) {
                if (hole.contains(x, y))
                    continue;
                const double d = std::hypot((x - centre.x()) / 1.15, y - centre.y());
                const double a = qMax(0.0, 1.0 - d / 60.0);
                if (a > 0)
                    blendPixel(img, x, y, QColor("#9b4dff"), a * a * 0.5);
            }
        for (int i = 0; i < 40; ++i) {
            const double ang = rnd(seed, i, 81) * 6.283, dist = 12 + rnd(seed, i, 82) * 40;
            const int x = int(centre.x() + std::cos(ang) * dist * 1.2), y = int(centre.y() + std::sin(ang) * dist * 0.8);
            blendPixel(img, x, y, QColor("#e2c2ff"), 0.6 + rnd(seed, i, 83) * 0.4);
        }
    }

    img.setText("pixelart", "1");
    return img;
}

QImage Art::forInstance(const Instance& inst)
{
    // Newest screenshot, if the player has taken any.
    QFileInfo newest;
    QDirIterator it(inst.dir + "/screenshots", {"*.png", "*.jpg"}, QDir::Files);
    while (it.hasNext()) {
        it.next();
        const QFileInfo fi = it.fileInfo();
        if (!newest.exists() || fi.lastModified() > newest.lastModified())
            newest = fi;
    }

    static QHash<QString, QImage> cache;
    const QString key = newest.exists() ? newest.absoluteFilePath() + "|" + QString::number(newest.lastModified().toSecsSinceEpoch())
                                        : "scene|" + inst.id;
    if (auto c = cache.constFind(key); c != cache.cend())
        return *c;

    QImage img;
    if (newest.exists()) {
        img.load(newest.absoluteFilePath());
        if (!img.isNull() && img.width() > 1920) // keep memory and scaling cost down
            img = img.scaledToWidth(1920, Qt::SmoothTransformation);
    }
    if (img.isNull()) {
        const quint32 seed = inst.managed ? 0x0B51D1A0u : quint32(qHash(inst.id)) | 1u;
        const int hue = inst.managed ? 268 : int(hash(seed, 5) % 360);
        img = scene(seed, hue, inst.managed);
    }
    if (cache.size() > 64)
        cache.clear();
    cache.insert(key, img);
    return img;
}

QPixmap Art::cover(const QImage& img, QSize size, qreal dpr)
{
    if (img.isNull() || size.isEmpty())
        return {};
    static QHash<QString, QPixmap> cache;
    const QString key = QStringLiteral("%1|%2x%3|%4").arg(img.cacheKey()).arg(size.width()).arg(size.height()).arg(dpr);
    if (auto c = cache.constFind(key); c != cache.cend())
        return *c;

    const QSize target = (QSizeF(size) * dpr).toSize();
    QImage scaled;
    if (img.text("pixelart") == "1") {
        // Nearest-neighbour keeps the hard pixel edges.
        scaled = img.scaled(target, Qt::KeepAspectRatioByExpanding, Qt::FastTransformation);
    } else {
        scaled = img.scaled(target, Qt::KeepAspectRatioByExpanding, Qt::SmoothTransformation);
    }
    const QRect crop((scaled.width() - target.width()) / 2, (scaled.height() - target.height()) / 2, target.width(),
                     target.height());
    QPixmap pm = QPixmap::fromImage(scaled.copy(crop));
    pm.setDevicePixelRatio(dpr);
    if (cache.size() > 48)
        cache.clear();
    cache.insert(key, pm);
    return pm;
}

QPixmap Art::thumb(const QImage& img, int px, int radius)
{
    const qreal dpr = 2.0;
    QPixmap pm(int(px * dpr), int(px * dpr));
    pm.fill(Qt::transparent);
    pm.setDevicePixelRatio(dpr);
    QPainter p(&pm);
    p.setRenderHint(QPainter::Antialiasing);
    QPainterPath path;
    path.addRoundedRect(QRectF(0, 0, px, px), radius, radius);
    p.setClipPath(path);
    p.drawPixmap(0, 0, cover(img, QSize(px, px), dpr));
    return pm;
}
