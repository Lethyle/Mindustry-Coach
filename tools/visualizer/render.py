"""Compose map pixels and draw transport geometry at the current zoom.

Referenced by viewer and CLI.
Uses maps and Qt's raster painter.
"""

import os
from pathlib import Path

import numpy as np
from maps import DIR
from PySide6.QtCore import QPointF, QRectF, Qt
from PySide6.QtGui import (
    QColor,
    QFont,
    QFontDatabase,
    QFontMetrics,
    QImage,
    QPainter,
    QPen,
)


def prepare_fonts(app):
    # The offscreen Windows plugin may have an empty system font database.
    if app.platformName() == "offscreen" and os.name == "nt":
        fonts = Path(os.environ["WINDIR"]) / "Fonts"
        for name in ("segoeui.ttf", "segoeuib.ttf"):
            QFontDatabase.addApplicationFont(str(fonts / name))
        app.setFont(QFont("Segoe UI", 10))
    if not all(QFontMetrics(app.font()).inFontUcs4(n) for n in (65, 183, 215)):
        raise RuntimeError(
            "Qt cannot render text. Install a system font or use the native desktop backend."
        )


RATE_ZOOM = 26

ORE = [
    "#e59868",
    "#bd9feb",
    "#727c91",
    "#f1db9f",
    "#d5837f",
    "#779aff",
    "#fc84de",
    "#75caa5",
    "#b4c6cf",
]
COLORS = {
    "playable": "#384759",
    "liquid": "#437ccd",
    "built": "#98a6ba",
    "factory": "#efbb67",
    "drill": "#dd9f58",
    "conveyor": "#65ded2",
    "friendly_core": "#74ff98",
    "enemy_core": "#ff5369",
}
INK = {
    "Buildings": "#b8c5d8",
    "Preview": "#d996ff",
    "Queue": "#bf96ff",
    "Plan": "#58ece1",
    "Sites": "#ffee88",
    "Removed": "#ff626a",
    "Added": "#6bffa1",
    "Changed": "#ffc462",
}


def pixels(data, visible, ores, pos=None):
    idx = pos if pos is not None else (...,)
    shape = next(iter(data.values()))[idx].shape
    out = np.full(shape, 0xFF121923, np.uint32)
    for k in [
        "playable",
        "liquid",
        "ore",
        "built",
        *sorted(
            data.keys()
            - {
                "playable",
                "liquid",
                "ore",
                "built",
                "rotation",
                "friendly_core",
                "enemy_core",
            }
        ),
        "friendly_core",
        "enemy_core",
    ]:
        if k not in visible or k not in data:
            continue
        a = data[k][idx]
        if k == "ore":
            for n, color in enumerate(ORE, 1):
                if n in ores:
                    out[a == n] = QColor(color).rgb()
            out[a > len(ORE)] = 0xFFFFFFFF
        else:
            out[a != 0] = QColor(COLORS.get(k, "#89cfe7")).rgb()
    return out


def image(a):
    return QImage(
        a.data, a.shape[1], a.shape[0], a.strides[0], QImage.Format.Format_RGB32
    )


def paint(
    p, rect, m, raster, center, scale, layers, options, selected=None, camera=None
):
    h, w = m.shape
    p.save()
    p.setClipRect(rect)
    p.fillRect(rect, QColor("#0d121a"))
    p.translate(rect.center())
    p.scale(scale, scale)
    p.translate(-center[0], -center[1])
    p.drawImage(QRectF(0, 0, w, h), image(raster))
    view = p.transform().inverted()[0].mapRect(QRectF(rect))

    def pen(color, width=1):
        p.setPen(QPen(QColor(color), width / scale))

    if "Grid" in options and scale >= 8:
        pen("#445265")
        for x in range(max(0, int(view.left())), min(w, int(view.right())) + 1):
            p.drawLine(x, 0, x, h)
        for y in range(max(0, int(view.top())), min(h, int(view.bottom())) + 1):
            p.drawLine(0, y, w, y)
    if "Search" in options and m.search:
        x, y, a, b = m.search
        pen("#ffe383", 2)
        p.drawRect(QRectF(x, h - y - b, a, b))

    def arrow(x, y, r):
        dx, dy = DIR[r % 4]
        for side in (-1, 1):
            p.drawLine(
                QPointF(x + 0.5 + 0.24 * dx, y + 0.5 - 0.24 * dy),
                QPointF(
                    x + 0.5 - 0.16 * dx + side * 0.21 * dy,
                    y + 0.5 + 0.16 * dy + side * 0.21 * dx,
                ),
            )

    if (
        scale >= 8
        and "conveyor" in options
        and "rotation" in m.data
        and "conveyor" in m.data
    ):
        pen("#172733", 1.5)
        left, top = max(0, int(view.left())), max(0, int(view.top()))
        right, bottom = max(0, int(view.right()) + 1), max(0, int(view.bottom()) + 1)
        rows, cols = np.nonzero(m.data["conveyor"][top:bottom, left:right])
        for y, x in zip((rows + top).tolist(), (cols + left).tolist()):
            arrow(x, y, int(m.data["rotation"][y, x]) - 1)
    for layer in layers:
        color = INK.get(layer.title, "#58ece1")
        for (x, y), (name, r, *size) in layer.blocks.items():
            side = (
                size[0]
                if size
                else {
                    "mechanical-drill": 2,
                    "pneumatic-drill": 2,
                    "laser-drill": 3,
                    "blast-drill": 4,
                    "core-shard": 3,
                }.get(name, 1)
            )
            offset = (side - 1) // 2
            box = QRectF(x - offset, h - y - 1 + offset + 1 - side, side, side)
            if not view.intersects(box):
                continue
            shade = "#ff626a" if name == "remove" else color
            p.fillRect(box, QColor(shade) if scale < 6 else QColor("#66" + shade[1:]))
            if scale >= 6:
                pen(shade, 1.3)
                p.drawRect(box)
                if name in (
                    "belt",
                    "conveyor",
                    "titanium-conveyor",
                    "plastanium-conveyor",
                    "armored-conveyor",
                ):
                    arrow(x, h - y - 1, r)
        pen("#ec86d1", 2)
        for x, y, u, v in layer.edges:
            p.drawLine(QPointF(x + 0.5, h - y - 0.5), QPointF(u + 0.5, h - v - 0.5))
    if "Rates" in options and m.rates and scale >= RATE_ZOOM:
        p.save()
        p.scale(1 / scale, 1 / scale)
        p.setPen(QColor("white"))
        f = p.font()
        f.setPixelSize(min(14, int(scale * 0.4)))
        p.setFont(f)
        metrics = p.fontMetrics()
        for (x, y), rate in m.rates.items():
            row = h - y - 1
            if not view.intersects(QRectF(x, row, 1, 1)):
                continue
            text = f"{rate:.2f}"
            box = QRectF(0, 0, metrics.horizontalAdvance(text) + 3, metrics.height())
            if box.width() > scale:
                continue
            box.moveCenter(QPointF((x + 0.5) * scale, (row + 0.5) * scale))
            p.fillRect(box, QColor("#ed101c28"))
            p.drawText(box, Qt.AlignCenter, text)
        p.restore()
    if camera and "Camera" in options:
        x, y, a, b = camera
        pen("#ffe383", 2)
        p.drawRect(QRectF(x - a / 2, h - y - b / 2, a, b))
    if selected:
        x, y = selected
        pen("#ffffff", 2)
        p.drawRect(QRectF(x, h - 1 - y, 1, 1))
    p.restore()


def save(path, m, raster, layers, options, scale):
    h, w = m.shape
    if scale < 1 or max(w, h) * scale > 32000 or w * h * scale**2 > 64000000:
        raise ValueError("Choose a smaller PNG scale")
    result = QImage(w * scale, h * scale, QImage.Format.Format_RGB32)
    with QPainter(result) as painter:
        paint(painter, result.rect(), m, raster, (w / 2, h / 2), scale, layers, options)
    if not result.save(str(path), "PNG"):
        raise OSError("Could not save PNG")
