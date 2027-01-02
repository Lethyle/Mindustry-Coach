"""Desktop map navigation, live updates and comparison controls.

Referenced by __main__.
Uses maps, render and live.
"""

import struct
import time
import zipfile
from pathlib import Path

import numpy as np
from live import PROFILE, Live
from maps import ORES, Layer, load
from PySide6.QtCore import QFileSystemWatcher, QRectF, Qt, QTimer
from PySide6.QtGui import QKeySequence, QShortcut
from PySide6.QtWidgets import (
    QApplication,
    QCheckBox,
    QComboBox,
    QFileDialog,
    QHBoxLayout,
    QInputDialog,
    QLabel,
    QMainWindow,
    QPushButton,
    QScrollArea,
    QVBoxLayout,
    QWidget,
)
from render import ORE, RATE_ZOOM, paint, pixels, prepare_fonts, save

STYLE = """
QWidget{background:#12171f;color:#e3eaf3;font:14px 'Segoe UI'}
QLabel#heading{font:bold 12px 'Segoe UI';color:#ffcb78;padding-top:10px}
QPushButton,QComboBox{background:#212b39;border:1px solid #394658;border-radius:4px;padding:6px 10px}
QComboBox::drop-down{border:0;width:28px}
QPushButton:hover,QPushButton:checked{background:#334254;border-color:#ffc673}
QCheckBox{spacing:9px;padding:2px}
QCheckBox::indicator{width:13px;height:13px;border:1px solid #647489;border-radius:3px}
QCheckBox::indicator:checked{background:#61daca;border-color:#61daca}
QScrollArea{border:0}
QScrollBar:vertical{background:#12171f;border:0;width:12px;margin:0}
QScrollBar::handle:vertical{background:#50647c;min-height:30px;margin:2px 3px;border-radius:3px}
QScrollBar::handle:vertical:hover{background:#7890ab}
QScrollBar::handle:vertical:pressed{background:#61daca}
QScrollBar::add-line:vertical,QScrollBar::sub-line:vertical{height:0;border:0;background:transparent}
QScrollBar::add-page:vertical,QScrollBar::sub-page:vertical{background:transparent}
QStatusBar{color:#bfd1e5}
"""


class Dropdown(QComboBox):
    def paintEvent(self, event):
        from PySide6.QtGui import QPainter, QPen

        super().paintEvent(event)
        with QPainter(self) as painter:
            painter.setRenderHint(QPainter.Antialiasing)
            painter.setPen(QPen(self.palette().buttonText(), 1.5))
            x, y = self.width() - 15, self.height() // 2
            painter.drawLine(x - 4, y - 2, x, y + 2)
            painter.drawLine(x, y + 2, x + 4, y - 2)


class Canvas(QWidget):
    def __init__(self, owner):
        super().__init__()
        self.ui = owner
        self.setMouseTracking(True)
        self.press = self.drag = self.pin = self.hover = None
        self.zoom = 1

    def fit(self):
        if self.ui.m:
            h, w = self.ui.m.shape
            self.center = (w / 2, h / 2)
            self.zoom = 1
            self.update()

    def panels(self):
        u = self.ui
        if not u.m:
            return
        h, w = u.m.shape
        panes = u.panes
        cols = 2 if len(panes) > 1 else 1
        rows = (len(panes) + cols - 1) // cols
        a, b = self.width() / cols, self.height() / rows
        scale = max(0.001, min(a / w, b / h) * self.zoom * 0.96)
        if u.cam and u.follow.currentIndex():
            x, y, c, d = u.cam
            self.center = (x, h - y)
            if u.follow.currentIndex() == 2 and min(c, d) > 0:
                scale = min(a / c, b / d)
        for i, pane in enumerate(panes):
            yield QRectF(i % cols * a, i // cols * b, a, b), scale, pane

    def paintEvent(self, event):
        from PySide6.QtGui import QColor, QPainter

        u = self.ui
        with QPainter(self) as p:
            p.fillRect(self.rect(), QColor("#0d121a"))
            if not u.m:
                p.setPen(QColor("#9db0c7"))
                p.drawText(
                    self.rect(),
                    Qt.AlignCenter,
                    "Waiting for a live world\n\nDrop a map or planning ZIP here",
                )
            for rect, scale, (name, raster, layers) in self.panels():
                paint(
                    p,
                    rect,
                    u.m,
                    raster,
                    self.center,
                    scale,
                    layers,
                    u.on,
                    self.pin or self.hover,
                    u.cam,
                )
                if "Rates" in u.on and u.m.rates and scale < RATE_ZOOM:
                    p.setPen(QColor("#ffcf7e"))
                    p.fillRect(0, 0, self.width(), 25, QColor("#ed101c28"))
                    p.drawText(8, 18, "Zoom in to see rates or hover over a plan tile")
                if name:
                    p.fillRect(
                        rect.x(), rect.y(), rect.width(), 25, QColor("#da202934")
                    )
                    p.setPen(QColor("#ffcf7e"))
                    p.drawText(
                        rect.adjusted(8, 0, 0, 0), Qt.AlignLeft | Qt.AlignTop, name
                    )

    def location(self, event):
        for rect, s, _ in self.panels():
            if rect.contains(event.position()):
                delta = (event.position() - rect.center()) / s
                return self.center[0] + delta.x(), self.center[1] + delta.y(), s

    def wheelEvent(self, e):
        if not self.ui.m:
            return
        x, y, _ = self.location(e)
        before = self.zoom
        self.ui.follow.setCurrentIndex(0)
        self.zoom = max(0.25, min(2048, before * 1.2 ** (e.angleDelta().y() / 120)))
        self.center = tuple(
            v + (c - v) * before / self.zoom for v, c in zip((x, y), self.center)
        )
        self.update()

    def mousePressEvent(self, e):
        if not self.ui.m:
            return
        if e.button() in (Qt.LeftButton, Qt.RightButton):
            self.press = e.position()
        elif e.button() == Qt.MiddleButton:
            self.press = None
            self.drag = e.position()

    def mouseReleaseEvent(self, e):
        if self.press is not None or self.drag is not None:
            self.mouseMoveEvent(e)
            if self.press is not None and e.button() == Qt.RightButton:
                self.ui.unpin()
            elif self.press is not None and e.button() == Qt.LeftButton and self.ui.m:
                self.pin = self.hover
                self.ui.inspect()
                self.update()
        self.press = self.drag = None

    def mouseMoveEvent(self, e):
        if not self.ui.m:
            return
        if self.press is not None:
            distance = (e.position() - self.press).manhattanLength()
            if distance >= QApplication.startDragDistance():
                self.drag, self.press = self.press, None
        loc = self.location(e)
        if not loc:
            self.hover = None
            return
        x, y, s = loc
        if self.drag is not None:
            self.ui.follow.setCurrentIndex(0)
            d = (self.drag - e.position()) / s
            self.center = self.center[0] + d.x(), self.center[1] + d.y()
            self.drag = e.position()
            x, y = x + d.x(), y + d.y()
        h, w = self.ui.m.shape
        self.hover = (int(x), h - 1 - int(y)) if 0 <= x < w and 0 <= y < h else None
        self.ui.inspect()
        self.update()


class Viewer(QMainWindow):
    def __init__(self, args):
        super().__init__()
        prepare_fonts(QApplication.instance())
        self.args = args
        self.live = Live()
        self.path = self.m = self.cam = None
        self.watching = False
        self.resize(1200, 780)
        self.setWindowTitle("Map Visualizer")
        self.setStyleSheet(STYLE)
        self.setAcceptDrops(True)
        root = QWidget()
        self.setCentralWidget(root)
        layout = QVBoxLayout(root)
        bar = QHBoxLayout()
        layout.addLayout(bar)

        def button(name, action):
            b = QPushButton(name)
            bar.addWidget(b)
            b.clicked.connect(action)
            return b

        button("Open", self.choose)
        button("Latest case", self.latest)
        self.connectBtn = button("Live", self.connectLive)
        self.connectBtn.setCheckable(True)
        self.pause = button("Pause", self.freeze)
        self.pause.setCheckable(True)
        self.title = QLabel()
        self.title.setTextFormat(Qt.PlainText)
        self.title.setMinimumWidth(0)
        bar.addWidget(self.title, 1)
        self.follow = Dropdown()
        self.follow.addItems(["Free", "Follow", "Mirror"])
        self.follow.setMinimumContentsLength(7)
        bar.addWidget(self.follow)
        self.view = Canvas(self)
        self.follow.currentIndexChanged.connect(lambda _: self.view.update())
        button("Fit", self.view.fit)
        button("Save PNG", self.export)
        body = QHBoxLayout()
        layout.addLayout(body, 1)
        self.side = QScrollArea()
        self.side.setFixedWidth(260)
        self.side.setWidgetResizable(True)
        body.addWidget(self.side)
        body.addWidget(self.view, 1)
        self.watch = QFileSystemWatcher()
        self.reloadTimer = QTimer(self, singleShot=True, interval=30)
        self.reloadTimer.timeout.connect(self.reload)
        self.watch.fileChanged.connect(lambda *_: self.reloadTimer.start())
        self.watch.directoryChanged.connect(self.changed)
        self.timer = QTimer(self, interval=4)
        self.timer.setTimerType(Qt.PreciseTimer)
        self.timer.timeout.connect(self.tick)
        for key, fn in [
            ("Ctrl+O", self.choose),
            ("Ctrl+S", self.export),
            ("Ctrl+R", self.reload),
            ("Home", self.view.fit),
            ("Tab", lambda: self.side.setVisible(not self.side.isVisible())),
            ("Esc", self.unpin),
            ("Ctrl+C", self.copy),
            ("Ctrl+G", self.jump),
            (
                "F11",
                lambda: (
                    self.showNormal() if self.isFullScreen() else self.showFullScreen()
                ),
            ),
            ("Left", lambda: self.step(-1)),
            ("Right", lambda: self.step(1)),
        ]:
            QShortcut(QKeySequence(key), self, activated=fn)
        if args.latest:
            self.latest()
        elif args.file:
            self.open(args.file)
        else:
            self.connectLive()

    def unpin(self):
        self.view.pin = self.view.hover = None
        if self.m:
            self.inspect()
        self.view.update()

    def copy(self):
        if self.view.pin:
            QApplication.clipboard().setText(f"{self.view.pin[0]}, {self.view.pin[1]}")

    def jump(self):
        if not self.m:
            return
        text, ok = QInputDialog.getText(self, "Find tile", "X, Y")
        if not ok:
            return
        try:
            x, y = map(int, text.split(","))
        except ValueError:
            return
        h, w = self.m.shape
        if 0 <= x < w and 0 <= y < h:
            self.follow.setCurrentIndex(0)
            self.view.center = x + 0.5, h - y - 0.5
            self.view.pin = x, y
            self.inspect()
            self.view.update()

    def step(self, d):
        if self.m:
            self.after.setCurrentIndex(
                max(0, min(self.after.count() - 1, self.after.currentIndex() + d))
            )

    def dragEnterEvent(self, e):
        if e.mimeData().hasUrls() and e.mimeData().urls()[0].isLocalFile():
            e.acceptProposedAction()

    def dropEvent(self, e):
        path = Path(e.mimeData().urls()[0].toLocalFile())
        urls = e.mimeData().urls()
        if len(urls) == 2 and urls[1].isLocalFile():
            self.open(path, second=Path(urls[1].toLocalFile()))
        else:
            self.open(path / "original.zip" if path.is_dir() else path)

    def choose(self):
        f, _ = QFileDialog.getOpenFileName(
            self, "Open export", str(PROFILE), "Maps (*.npy *.npz *.zip)"
        )
        if f:
            self.open(Path(f))

    def latest(self):
        f = max(
            (PROFILE / "cases").glob("*/*.zip"),
            key=lambda p: p.stat().st_mtime,
            default=None,
        )
        if f:
            self.open(f)
        else:
            self.statusBar().showMessage("No cases found")

    def changed(self, *_):
        if self.path and (not self.watch.files() or not self.path.exists()):
            self.reloadTimer.start()

    def reload(self):
        if self.path and not self.pause.isChecked():
            self.open(self.path, True)

    def freeze(self):
        if not self.pause.isChecked():
            self.reload()

    def open(self, path, reload=False, second=None):
        try:
            m = load(path)
            if second:
                other = load(second)
                if m.shape != other.shape:
                    raise ValueError("Both worlds need the same dimensions")
                m.snapshots = {"Left": m.data, "Right": other.data}
                m.layers = []
                m.name = path.name + " / " + second.name
        except (
            OSError,
            ValueError,
            TypeError,
            KeyError,
            IndexError,
            OverflowError,
            EOFError,
            RuntimeError,
            struct.error,
            zipfile.BadZipFile,
            StopIteration,
        ) as e:
            self.statusBar().showMessage(f"Cannot read {path.name} · {e}")
            return
        self.stop()
        self.path = path.absolute()
        if not second:
            self.watch.addPaths([str(self.path), str(self.path.parent)])
        self.install(m, reload)
        if second:
            self.mode.setCurrentIndex(1)

    def closeEvent(self, event):
        self.stop()
        super().closeEvent(event)

    def stop(self):
        self.timer.stop()
        self.live.close()
        self.reloadTimer.stop()
        self.cam = None
        self.path = None
        self.connectBtn.setChecked(False)
        self.pause.setChecked(False)
        paths = self.watch.files() + self.watch.directories()
        if paths:
            self.watch.removePaths(paths)

    def connectLive(self):
        self.stop()
        self.connectBtn.setChecked(True)
        self.clear()
        self.timer.start()

    def clear(self):
        self.m = self.cam = None
        self.view.pin = self.view.hover = None
        old = self.side.takeWidget()
        if old:
            old.deleteLater()
        self.title.setText("Waiting for Mindustry")
        self.statusBar().clearMessage()
        self.panes = []
        self.view.update()

    def tick(self):
        interval = (
            250
            if self.live.buf is None or self.pause.isChecked() or self.isMinimized()
            else 4
        )
        if self.timer.interval() != interval:
            self.timer.setInterval(interval)
        if self.pause.isChecked():
            if self.live.buf and not self.live.valid(self.live.buf, time.time()):
                self.live.close()
                self.clear()
            return
        try:
            change = self.live.poll()
            if self.live.world is None:
                if self.m:
                    self.clear()
                return
            moved = self.live.camera != self.cam
            self.cam = self.live.camera
            if change is True:
                # A skipped revision requires fresh pixels, but the live controls
                # and camera still belong to the same map.
                if self.m is None or self.m.shape != self.live.world.shape:
                    self.install(self.live.world)
                else:
                    self.m = self.live.world
                    self.draw()
            elif change is not None:
                if self.mode.currentIndex() != 3:
                    self.raster[change] = pixels(
                        self.m.data, self.on, self.ores, change
                    )
                    self.compose()
                else:
                    self.draw()
            elif moved and (self.follow.currentIndex() or "Camera" in self.on):
                self.view.update()
        except (OSError, ValueError, IndexError, BufferError, struct.error) as e:
            self.live.close()
            self.clear()
            self.statusBar().showMessage(str(e))

    def install(self, m, keep=False):
        keep = keep and self.m and self.m.shape == m.shape
        self.m = m
        h, w = m.shape
        self.title.setText(f"{m.name}   ·   {w} × {h}")
        if not keep:
            self.view.pin = self.view.hover = None
        if not keep:
            self.view.fit()
        previous = self.on if keep else None
        previous_ores = self.ores if keep else None
        panel = QWidget()
        panel.setFixedWidth(232)
        self.side.setWidget(panel)
        col = QVBoxLayout(panel)

        def label(t, heading=False):
            l = QLabel(t)
            l.setTextFormat(Qt.PlainText)
            l.setWordWrap(True)
            col.addWidget(l)
            if heading:
                l.setObjectName("heading")
            return l

        def select(names, fn):
            c = Dropdown()
            c.addItems(names)
            col.addWidget(c)
            c.currentIndexChanged.connect(fn)
            return c

        label("DISPLAY", True)
        self.mode = select(["Map", "Compare", "Difference", "Channels"], self.draw)
        self.snap = select(list(m.snapshots) or ["World"], self.draw)
        self.snap.setVisible(len(m.snapshots) > 1)
        self.channel = select(list(m.data), self.draw)
        self.channel.setCurrentIndex(0)
        self.sources = [
            Layer("World only"),
            *([l for l in m.layers if l.title == "Plan"]),
            *getattr(m, "choices", []),
            *getattr(m, "trace", []),
        ]
        names = [layer.title for layer in self.sources]
        self.from_label = label("From")
        self.before = select(names, self.draw)
        self.to_label = label("To")
        self.after = select(names, self.draw)
        self.info = label("")
        self.info.setMinimumWidth(180)
        self.info.setTextInteractionFlags(Qt.TextSelectableByMouse)
        self.follow.setVisible(not self.path)
        self.checks = {}

        def check(name, default, group):
            c = QCheckBox(name.replace("_", " ").capitalize())
            if keep:
                default = (
                    name in previous
                    if group is self.checks
                    else ORES.index(name) + 1 in previous_ores
                )
            c.setChecked(default)
            c.toggled.connect(self.draw)
            col.addWidget(c)
            group[name] = c
            return c

        label("LAYERS", True)
        for k, a in m.data.items():
            if k != "rotation" and (
                (
                    not self.path
                    and k
                    in (
                        "playable",
                        "ore",
                        "built",
                        "drill",
                        "conveyor",
                        "friendly_core",
                        "enemy_core",
                    )
                )
                or a.any()
            ):
                check(
                    k,
                    k
                    in (
                        "playable",
                        "ore",
                        "built",
                        "drill",
                        "conveyor",
                        "enemy_core",
                        "friendly_core",
                    ),
                    self.checks,
                )
        for l in m.layers:
            if l.title != "Plan":
                check(l.title, True, self.checks)
        for k, exists in [
            ("Grid", True),
            ("Camera", not self.path),
            ("Search", m.search),
            ("Rates", not self.path or getattr(m, "rates", None)),
            ("Sites", getattr(m, "sites", None)),
        ]:
            if exists:
                control = check(k, False, self.checks)
                if k == "Rates":
                    control.setToolTip(
                        "Zoom in on Plan in Map mode, or inspect a plan tile at any zoom."
                    )
        self.filters = {}
        if "ore" in m.data:
            label("RESOURCES", True)
            for i, name in enumerate(ORES):
                if (
                    not self.path
                    or np.any(m.data["ore"] == i + 1)
                    or any(
                        "ore" in data and np.any(data["ore"] == i + 1)
                        for data in m.snapshots.values()
                    )
                ):
                    check(name, True, self.filters).setStyleSheet("color:" + ORE[i])
        label("TILE", True)
        self.details = label("Click to pin a tile")
        col.addStretch()
        if self.args.layers and not keep:
            for k, c in self.checks.items():
                c.blockSignals(True)
                c.setChecked(k.lower() in self.args.layers)
                c.blockSignals(False)
        if (
            len(self.sources) > 1
            and self.sources[1].title == "Plan"
            and (not self.args.layers or "plan" in self.args.layers)
        ):
            self.after.setCurrentIndex(1)
        self.draw()

    def draw(self, *_):
        m = self.m
        if not m:
            return
        if m.snapshots:
            m.data = m.snapshots[self.snap.currentText()]
        self.on = {k for k, c in self.checks.items() if c.isChecked()}
        rates = self.checks.get("Rates")
        if rates:
            rates.setEnabled(
                self.after.currentText() == "Plan" and self.mode.currentIndex() == 0
            )
            if not rates.isEnabled():
                self.on.discard("Rates")
        self.ores = {
            ORES.index(k) + 1 for k, c in self.filters.items() if c.isChecked()
        }
        self.raster = pixels(m.data, self.on, self.ores)
        self.compose()

    def compose(self):
        m = self.m

        mode = self.mode.currentIndex()
        comparing = mode in (1, 2) and len(self.sources) > 1
        for widget in (self.from_label, self.before, self.to_label):
            widget.setVisible(comparing)
        self.after.setVisible(comparing or (mode == 0 and len(self.sources) > 1))
        self.channel.setVisible(mode == 3)
        common = [
            l
            for l in m.layers
            if l.title in self.on
            and not (
                self.snap.currentText() == "Planning"
                and l.title in ("Buildings", "Queue")
            )
        ]
        if "Sites" in self.on:
            common.append(Layer("Sites", m.sites))

        def selected(selector):
            if not self.path and selector.currentIndex():
                return next(layer for layer in m.layers if layer.title == "Plan")
            return self.sources[selector.currentIndex()]

        before, after = selected(self.before), selected(self.after)
        if "Rates" in self.checks:
            rates = self.checks["Rates"]
            hint = "Rates"
            if not rates.isEnabled():
                hint = "Rates (Map · Plan only)"
            elif not m.rates:
                hint = "Rates (no samples)"
            elif rates.isChecked():
                hint = "Rates (items/s)"
            if rates.text() != hint:
                rates.setText(hint)
        self.info.setText(after.info if mode == 0 else "")
        self.info.setVisible(mode in (0, 2))
        self.panes = [("", self.raster, common + [after])]
        if mode == 1:
            self.panes = [
                (layer.title, self.raster, common + [layer])
                for layer in (before, after)
            ]
        if mode == 2:
            x, y = before.blocks, after.blocks
            old = {(a, b): (u, v) for a, b, u, v in before.edges}
            new = {(a, b): (u, v) for a, b, u, v in after.edges}
            diff = [
                Layer(
                    name,
                    {p: source[p] for p in keys},
                    edges=[
                        e
                        for e in (before if name == "Removed" else after).edges
                        if e[:2] in keys
                    ],
                )
                for name, source, keys in [
                    ("Added", y, y.keys() - x.keys()),
                    ("Removed", x, x.keys() - y.keys()),
                    (
                        "Changed",
                        y,
                        [
                            p
                            for p in x.keys() & y.keys()
                            if x[p] != y[p] or old.get(p) != new.get(p)
                        ],
                    ),
                ]
            ]
            self.info.setText(
                "\n".join(
                    f"{len(layer.blocks)} {layer.title.lower()}" for layer in diff
                )
            )
            self.panes = [
                (
                    "Red removed   ·   Green added   ·   Gold changed",
                    self.raster,
                    common + diff,
                )
            ]
        if mode == 3:
            names = list(m.data)
            i = self.channel.currentIndex()
            self.panes = []
            for k in (names[i:] + names[:i])[:4]:
                v = np.nan_to_num(m.data[k].astype(float))
                shade = ((v - v.min()) * 255 / (np.ptp(v) or 1)).astype(np.uint32)
                self.panes.append((k, 0xFF000000 + shade * 0x010101, []))
        if (
            mode in (1, 2)
            and len(m.snapshots) == 2
            and (not self.after.currentIndex() and not self.before.currentIndex())
        ):
            pair = [
                (name, pixels(data, self.on, self.ores), [])
                for name, data in m.snapshots.items()
            ]
            if mode == 1:
                self.panes = pair
            else:
                first, second = pair
                delta = np.where(first[1] != second[1], 0xFFFFC560, 0xFF172332).astype(
                    np.uint32
                )
                self.panes = [("Gold · visible pixel changed", delta, [])]
            self.info.setText("Comparing visible map layers")
        self.inspect()
        self.view.update()

    def inspect(self):
        p = self.view.pin or self.view.hover
        if not p:
            self.details.setText("Click to pin a tile")
            self.statusBar().clearMessage()
            return
        x, y = p
        data = self.m.data
        fields = [
            f"{k} {v[-1 - y, x]}"
            for k, v in data.items()
            if k == "playable" or v[-1 - y, x]
        ]
        if "ore" in data and 0 < int(data["ore"][-1 - y, x]) <= len(ORES):
            fields.insert(0, ORES[int(data["ore"][-1 - y, x]) - 1])
        for _, _, layers in self.panes:
            for l in layers:
                if p in l.blocks:
                    name, r, *_ = l.blocks[p]
                    fields.insert(0, f"{l.title} · {name} · rotation {r}")
        if (
            any(
                layer.title == "Plan" for _, _, layers in self.panes for layer in layers
            )
            and p in self.m.rates
        ):
            fields.insert(0, f"Plan · {self.m.rates[p]:.2f}/s")
        if hasattr(self.m, "spare"):
            u, v = self.m.origin
            h, w = self.m.spare.shape
            if u <= x < u + w and v <= y < v + h:
                fields.append(f"Spare {self.m.spare[y - v, x - u]:.2f}/s")
        self.details.setText("\n".join(fields))
        self.statusBar().showMessage(f"X {x}    Y {y}     " + "   ·   ".join(fields))

    def export(self):
        if not self.m:
            return
        f, _ = QFileDialog.getSaveFileName(self, "Save PNG", "map.png", "PNG (*.png)")
        if f:
            scale, ok = QInputDialog.getInt(
                self, "Resolution", "Pixels per tile", 4, 1, 128
            )
            if ok:
                try:
                    save(f, self.m, *self.panes[0][1:], self.on, scale)
                except (OSError, ValueError) as e:
                    self.statusBar().showMessage(str(e))
