#pragma once

#include <QImage>
#include <QPixmap>
#include <QSize>

struct Instance;

// Background art for instances. Everything is drawn procedurally (blocky pixel-art
// landscapes), so no game assets are bundled. Once an instance has in-game
// screenshots, its newest screenshot is used instead.
namespace Art {

// A 480x270 pixel-art landscape. `portal` adds the glowing obsidian portal.
QImage scene(quint32 seed, int hue, bool portal);

// The art for an instance: its newest screenshot, or a generated scene. Cached.
QImage forInstance(const Instance& inst);

// `img` scaled to cover `size` (logical pixels) and centre-cropped. Pixel art
// keeps hard pixel edges, photos are smoothed. Cached by image and size.
QPixmap cover(const QImage& img, QSize size, qreal dpr);

// Square thumbnail with rounded corners.
QPixmap thumb(const QImage& img, int px, int radius);
}
