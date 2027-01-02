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

    def test_sites_use_drill_anchors(self):
        path = self.root / "sites.zip"
        buf = io.BytesIO()
        np.save(buf, self.data)
        grid = bytearray(48 + 4 * 4 * 52)
        struct.pack_into(">4s7i", grid, 0, b"COA\x04", 1, 2, 0, 4, 4, 3, -1)
        with zipfile.ZipFile(path, "w") as z:
            z.writestr("before/world.npy", buf.getvalue())
            z.writestr("grid.bin", grid + struct.pack(">2i", 1, 5))
        self.assertEqual(load(path).sites, {(4, 2): ("site", 0)})

    def test_final_route_is_independent_of_compaction_log(self):
        path = self.root / "plans.zip"
        buf = io.BytesIO()
        np.save(buf, self.data)
        with zipfile.ZipFile(path, "w") as z:
            z.writestr("before/world.npy", buf.getvalue())
            z.writestr(
                "planned-blocks.csv",
                "x,y,block,rotation\n0,0,mechanical-drill,0\n2,1,bridge-conveyor,0\n",
            )
            z.writestr("rates.csv", "x,y,tx,ty,rate\n2,1,5,1,0.0\n3,2,4,2,null\n")
            z.writestr(
                "candidate-details.txt",
                "Candidate 1 drill=mechanical-drill belt=conveyor\nDrills [0, 0]\n"
                "Before links=1\n[2, 1, 2, 2, 0, 0]\n"
                "slide accepted links=1\n[2, 1, 3, 1, 0, 0]\n"
                "slide invalid: overlap\n[2, 1, 1, 1, 0, 0]\n"
                "Final [2, 1, 5, 1, 0, 1]\n2,1,bridge-conveyor,0,(3, 0)\n"
                "Candidate 2 drill=mechanical-drill belt=conveyor\nDrills [0, 0]\n"
                "Before links=1\n[2, 0, 2, 1, 0, 0, 1]\n"
                "Final [2, 0, 2, 1, 0, 0, 0]\n"
                "Candidate 3 drill=mechanical-drill\nDrills [0, 0]\nFinal \n"
                "Candidate detail limit reached\n",
            )
        world = load(path)
        final, original, plain, direct = world.choices
        self.assertEqual(world.layers[0].blocks, final.blocks)
        self.assertEqual(world.layers[0].edges, [(2, 1, 5, 1)])
        self.assertEqual(final.edges, world.layers[0].edges)
        self.assertEqual(original.blocks[2, 1], ("conveyor", 1))
        self.assertEqual(plain.blocks[2, 0], ("conveyor", 1))
        self.assertEqual(set(direct.blocks), {(0, 0)})
        self.assertEqual(world.rates, {(2, 1): 0.0})

    def test_ore_and_rates_follow_the_displayed_plan(self):
        from types import SimpleNamespace

        from maps import Layer, Map
        from viewer import Viewer

        os.environ["QT_QPA_PLATFORM"] = "offscreen"
        app = QApplication.instance() or QApplication([])
        v = Viewer(SimpleNamespace(file=None, latest=False, layers=None))
        self.addCleanup(v.close)
        v.stop()
        v.path = self.root / "plan.zip"
        plan = Layer("Plan", {(2, 3): ("conveyor", 0)})
        world = Map(
            "sample", {"ore": self.data[:, :, 1]}, layers=[plan], rates={(2, 3): 0.0}
        )
        world.choices = [Layer("Alternate", plan.blocks)]
        v.install(world)
        v.view.pin = (2, 3)
        v.inspect()
        self.assertIn("Scrap", v.details.text())
        self.assertIn("0.00/s", v.details.text())
        v.checks["Rates"].setChecked(True)
        self.assertIn("Rates", v.on)
        v.after.setCurrentText("Alternate")
        self.assertFalse(v.checks["Rates"].isEnabled())
        self.assertNotIn("Rates", v.on)
        self.assertNotIn("/s", v.details.text())
        v.after.setCurrentText("Plan")
        self.assertIn("Rates", v.on)
        v.checks["Rates"].setChecked(False)
        v.view.zoom = 1
        v.view.center = (2.5, 0.5)
        v.view.resize(420, 240)
        before = v.view.grab().toImage()
        v.checks["Rates"].setChecked(True)
        self.assertNotEqual(before, v.view.grab().toImage())
        v.mode.setCurrentText("Compare")
        self.assertNotIn("Rates", v.on)
        app.processEvents()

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
            write(20, 1)
            f.seek(size + LIMIT * 4)
            f.write(struct.pack("<iif", ~2, 3, 1.25))
            write(64 + 23 * 16 + 1, 5)
            self.assertIsNone(live.poll())
            write(4, 4)
            live.poll()
            self.assertEqual(live.world.rates, {(2, 3): 1.25})
            self.assertEqual(live.world.data["ore"][3, 2], 5)
            write(20, 0)
            write(64 + 1, 6)
            write(4, 8)
            self.assertTrue(live.poll())
            self.assertEqual(live.world.rates, {})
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
        plan.edges = [(1, 1, 3, 1)]
        world.choices[0].blocks = plan.blocks
        world.choices[0].edges = [(1, 1, 4, 1)]
        v.draw()
        check(set(), set(), {(1, 1)})
        self.assertEqual(v.panes[0][2][-1].edges, [(1, 1, 4, 1)])
        v.mode.setCurrentText("Map")
        self.assertTrue(v.from_label.isHidden())
        self.assertEqual(v.after.currentText(), "Alternative")
