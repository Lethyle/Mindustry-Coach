"""Launch the map viewer or render a PNG.

Referenced by python tools/visualizer.
Uses maps, render and viewer.
"""

import argparse
import os
from pathlib import Path

from live import PROFILE
from maps import load
from PySide6.QtWidgets import QApplication
from render import pixels, prepare_fonts, save

parser = argparse.ArgumentParser(description="Mindustry Map Visualizer")
parser.add_argument("file", nargs="?", type=Path)
parser.add_argument("--latest", action="store_true")
parser.add_argument("--layers", type=lambda s: s.lower().split(","))
parser.add_argument("--save", type=Path)
parser.add_argument("--scale", type=int, default=4)
args = parser.parse_args()
if args.save:
    os.environ["QT_QPA_PLATFORM"] = "offscreen"
app = QApplication([])
if args.save:
    prepare_fonts(app)
    if args.latest:
        args.file = max(
            (PROFILE / "cases").glob("*/*.zip"),
            key=lambda f: f.stat().st_mtime,
            default=None,
        )
    m = load(args.file or PROFILE / "TileData.npy")
    visible = args.layers or list(m.data)
    if "rates" in visible and "plan" in visible:
        visible.append("Rates")
    save(
        args.save,
        m,
        pixels(m.data, visible, set(range(1, 10))),
        [l for l in m.layers if not args.layers or l.title.lower() in visible],
        visible,
        args.scale,
    )
else:
    from viewer import Viewer

    window = Viewer(args)
    window.show()
    app.exec()
