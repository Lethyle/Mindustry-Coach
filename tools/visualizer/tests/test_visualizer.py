"""Check map orientation, case geometry, live revision handling and Qt text.

Referenced by unittest discovery.
Uses generated maps only.
"""

import io
import os
import struct
import tempfile
import time
import unittest
import zipfile
from pathlib import Path

import numpy as np
from live import LIMIT, Live
from maps import array, load
from PySide6.QtGui import QFontMetrics
from PySide6.QtWidgets import QApplication
from render import pixels, prepare_fonts


class Exports(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.data = np.zeros((4, 7, 15), np.uint8)
        self.data[0, 2, 1] = 5

    def test_orders(self):
        for a in (self.data, np.moveaxis(self.data, -1, 0)):
            file = self.root / "tiles.npy"
            np.save(file, a)
            m = load(file)
            self.assertEqual(m.shape, (4, 7))
            self.assertEqual(m.data["ore"][0, 2], 5)
            self.assertEqual(pixels(m.data, {"ore"}, {5})[0, 2], 0xFFD5837F)

    def test_objects_rejected(self):
        buf = io.BytesIO()
        np.save(buf, np.array([{}]))
        buf.seek(0)
        with self.assertRaises(ValueError):
            array(buf)

    def test_archive(self):
        path = self.root / "export.zip"
        buf = io.BytesIO()
        np.save(buf, self.data)
        with zipfile.ZipFile(path, "w") as z:
            z.writestr("before/world.npy", buf.getvalue())
            z.writestr(
                "trace.txt",
                "Candidate 4 Led\nStage 1 Search\nPlacements [[1, 1]]\nLinks [[2, 2, 3, 2, 0, 0, 1]]",
            )
        self.assertEqual(load(path).trace[0].blocks[2, 2], ("belt", 0))

    def test_named_channels(self):
        path = self.root / "data.npz"
        np.savez(path, ore=self.data[:, :, 1], fac=self.data[:, :, 2])
        self.assertIn("factory", load(path).data)

    def test_live(self):
        p = self.root / "viewer-test.mmap"
        size = 64 + 4 * 7 * 16
        buf = bytearray(size + LIMIT * 16)
        struct.pack_into("<6I", buf, 0, 0x4D415001, 2, 7, 4, 0, 0)
        struct.pack_into("<q", buf, 48, int(time.time() * 1000))
        p.write_bytes(buf)
        live = Live(self.root)
        self.addCleanup(live.close)
        self.assertTrue(live.poll())
        with p.open("r+b", buffering=0) as f:

            def write(i, value):
                f.seek(i)
                f.write(struct.pack("<I", value))

            write(4, 3)
            write(16, 1)
            write(size, 2)
            write(64 + 23 * 16 + 1, 5)
            self.assertIsNone(live.poll())
            write(4, 4)
            live.poll()
            self.assertEqual(live.world.data["ore"][3, 2], 5)
            write(64 + 1, 6)
            write(4, 8)
            self.assertTrue(live.poll())
            self.assertEqual(live.world.data["ore"][0, 0], 6)
            write(0, 0)
            live.poll()
            self.assertIsNone(live.world)

    def test_labels(self):
        os.environ["QT_QPA_PLATFORM"] = "offscreen"
        app = QApplication.instance() or QApplication([])
        prepare_fonts(app)
        font = QFontMetrics(app.font())
        self.assertTrue(all(font.inFontUcs4(ord(c)) for c in "Search 30 · 256 × 256"))

    def test_click_selects_and_drag_preserves_selection(self):
        from types import SimpleNamespace

        from PySide6.QtCore import QPoint, Qt
        from PySide6.QtTest import QTest
        from PySide6.QtWidgets import QComboBox
        from viewer import Canvas, Viewer

        os.environ["QT_QPA_PLATFORM"] = "offscreen"
        app = QApplication.instance() or QApplication([])
        ui = SimpleNamespace(
            m=SimpleNamespace(shape=(100, 100)),
            panes=[None],
            cam=None,
            follow=QComboBox(),
            inspect=lambda: None,
        )
        view = Canvas(ui)
        view.resize(500, 500)
        view.fit()
        start = QPoint(250, 250)
        QTest.mousePress(view, Qt.LeftButton, pos=start)
        self.assertIsNone(view.pin)
        QTest.mouseRelease(view, Qt.LeftButton, pos=start + QPoint(1, 0))
        self.assertEqual(view.pin, (50, 49))
        self.assertEqual(view.center, (50, 50))
        for button in (Qt.LeftButton, Qt.RightButton, Qt.MiddleButton):
            view.fit()
            end = start + QPoint(48, 0)
            self.assertGreater(48, app.startDragDistance())
            QTest.mousePress(view, button, pos=start)
            QTest.mouseMove(view, end)
            QTest.mouseRelease(view, button, pos=end)
            self.assertEqual(view.center, (40, 50))
            self.assertEqual(view.pin, (50, 49))

        from PySide6.QtWidgets import QLabel, QStatusBar

        ui.view = view
        ui.details = QLabel()
        status = QStatusBar()
        ui.statusBar = lambda: status
        ui.unpin = lambda: Viewer.unpin(ui)
        ui.inspect = lambda: Viewer.inspect(ui)
        ui.panes = [("", None, [])]
        ui.m.data = {"playable": np.zeros(ui.m.shape, dtype=np.uint8)}
        ui.inspect()
        self.assertEqual(ui.details.text(), "playable 0")
        QTest.mouseClick(view, Qt.RightButton, pos=start)
        self.assertIsNone(view.pin)
        self.assertIsNone(view.hover)
        self.assertEqual(status.currentMessage(), "")

    def test_live_catchup_preserves_sidebar(self):
        from types import SimpleNamespace

        from viewer import Viewer

        os.environ["QT_QPA_PLATFORM"] = "offscreen"
        app = QApplication.instance() or QApplication([])
        viewer = Viewer(SimpleNamespace(file=None, latest=False, layers=None))
        self.addCleanup(viewer.close)
        viewer.timer.stop()
        viewer.live = Live(self.root)
        buf = bytearray(64 + 16 * (7 * 4 + LIMIT))
        struct.pack_into("<6I", buf, 0, 0x4D415001, 2, 7, 4, 0, 0)
        struct.pack_into("<q", buf, 48, int(time.time() * 1000))
        path = self.root / "viewer-test.mmap"
        path.write_bytes(buf)
        viewer.tick()
        sidebar = viewer.side.widget()
        viewer.mode.setCurrentIndex(1)
        viewer.view.pin = (2, 3)
        viewer.view.zoom = 3
        before = viewer.raster[0, 0]
        with path.open("r+b", buffering=0) as f:
            f.seek(64)
            f.write(bytes([1]))
            f.seek(4)
            f.write(struct.pack("<I", 8))
        viewer.tick()
        app.processEvents()
        self.assertIs(viewer.side.widget(), sidebar)
        self.assertEqual(viewer.mode.currentIndex(), 1)
        self.assertEqual(viewer.view.pin, (2, 3))
        self.assertEqual(viewer.view.zoom, 3)
        self.assertNotEqual(viewer.raster[0, 0], before)

    def test_comparison_direction(self):
        from types import SimpleNamespace

        from maps import Layer, Map
        from viewer import Viewer

        os.environ["QT_QPA_PLATFORM"] = "offscreen"
        app = QApplication.instance() or QApplication([])
        v = Viewer(SimpleNamespace(file=None, latest=False, layers=None))
        self.addCleanup(v.close)
        v.stop()
        v.path = self.root / "example.zip"
        plan = Layer("Plan", {(1, 1): ("belt", 0), (2, 1): ("belt", 1)})
        world = Map("Example", {"playable": self.data[:, :, 0]}, layers=[plan])
        world.choices = [
            Layer("Alternative", {(1, 1): ("belt", 1), (3, 1): ("belt", 0)})
        ]
        v.install(world)
        v.mode.setCurrentText("Compare")
        app.processEvents()
        self.assertEqual([pane[0] for pane in v.panes], ["World only", "Plan"])
        self.assertFalse(v.from_label.isHidden())
        v.mode.setCurrentText("Difference")

        def check(added, removed, changed):
            layers = {layer.title: set(layer.blocks) for layer in v.panes[0][2]}
            self.assertEqual(layers["Added"], added)
            self.assertEqual(layers["Removed"], removed)
            self.assertEqual(layers["Changed"], changed)
            self.assertEqual(
                v.info.text(),
                f"{len(added)} added\n{len(removed)} removed\n{len(changed)} changed",
            )

        check(set(plan.blocks), set(), set())
        v.before.setCurrentText("Plan")
        check(set(), set(), set())
        v.after.setCurrentText("World only")
        check(set(), set(plan.blocks), set())
        v.after.setCurrentText("Alternative")
        check({(3, 1)}, {(2, 1)}, {(1, 1)})
        v.mode.setCurrentText("Map")
        self.assertTrue(v.from_label.isHidden())
        self.assertEqual(v.after.currentText(), "Alternative")
