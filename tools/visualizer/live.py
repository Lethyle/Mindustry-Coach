"""Receive consistent world revisions without retaining writable game data.

Referenced by viewer and tests.
Uses LiveMap's little-endian tile table and change indices.
"""

import mmap
import os
import struct
import sys
import time
from pathlib import Path

import numpy as np
from maps import CHANNELS, Layer, Map

base = Path(
    os.getenv("APPDATA")
    or (
        Path.home() / "Library/Application Support"
        if sys.platform == "darwin"
        else os.getenv("XDG_DATA_HOME", Path.home() / ".local/share")
    )
)
PROFILE = (
    Path(os.getenv("MINDUSTRY_DATA_DIR", base / "Mindustry")) / "mods/MindustryCoach"
)
LIMIT = 65536


class Live:
    def __init__(self, root=PROFILE):
        self.root = root
        self.next = 0
        self.buf = self.world = self.camera = None
        self.rev = 0

    def close(self):
        if self.buf:
            self.buf.close()
        self.buf = self.world = self.camera = None
        self.rev = 0

    def poll(self):
        now = time.time()
        if now >= self.next:
            self.next = now + 0.5
            if self.root.is_dir():
                lease = self.root / "viewer.watch"
                if not lease.is_symlink():
                    lease.touch(mode=0o600)
                if self.buf is None:
                    for p in sorted(
                        self.root.glob("viewer-*.mmap"),
                        key=lambda f: f.stat().st_mtime,
                        reverse=True,
                    ):
                        if p.is_symlink() or not 64 <= p.stat().st_size <= 66000000:
                            continue
                        with p.open("rb") as f:
                            b = mmap.mmap(f.fileno(), 0, access=mmap.ACCESS_READ)
                        if self.valid(b, now):
                            self.buf = b
                            break
                        b.close()
        b = self.buf
        if b is None:
            return
        if not self.valid(b, now):
            self.close()
            return
        _, rev, w, h, count, n, cam, *bounds = struct.unpack_from("<7I4f", b)
        if not cam % 2 and cam == struct.unpack_from("<I", b, 24)[0]:
            self.camera = tuple(bounds)
        if not rev or rev % 2 or rev == self.rev:
            return
        start = 64 + w * h * 16
        if not w or not h or len(b) != start + 16 * LIMIT or n > LIMIT:
            raise ValueError("Invalid live map dimensions")
        full = not self.world or rev != self.rev + 2 or count > LIMIT
        a = np.ndarray((h, w, 16), np.uint8, buffer=b, offset=64)
        if full:
            values = a.copy()
        else:
            ids = np.frombuffer(b, "<u4", count, start).astype(int)
            if np.any(ids >= w * h):
                return
            pos = h - 1 - ids // w, ids % w
            values = a[pos]
        overlay = b[start + 4 * LIMIT : start + 4 * LIMIT + n * 12]
        if rev != struct.unpack_from("<I", b, 4)[0] or not self.valid(b, now):
            return
        if full:
            self.tiles = values
            self.world = Map(
                "Live world", dict(zip(CHANNELS, np.moveaxis(values, -1, 0)))
            )
        else:
            self.tiles[pos] = values
        queue, plan, preview = Layer("Queue"), Layer("Plan"), Layer("Preview")
        self.world.rates = {}
        for x, y, r, kind, size, t in struct.iter_unpack("<ii4B", overlay):
            if x < 0:
                self.world.rates[~x, y] = struct.unpack(
                    "<f", bytes([r, kind, size, t])
                )[0]
                continue
            name = "remove" if kind == 2 else ("block", "drill", "belt")[t]
            (preview if kind == 4 else plan if kind == 3 else queue).blocks[x, y] = (
                name,
                r,
                size,
            )
        self.world.layers = [queue, preview, plan]
        self.rev = rev
        return True if full else pos

    @staticmethod
    def valid(b, now):
        return (
            struct.unpack_from("<I", b)[0] == 0x4D415001
            and abs(now - struct.unpack_from("<q", b, 48)[0] / 1000) < 2
        )
