"""Read numeric tile maps and planning exports without extracting archives.

Referenced by viewer and tests.
Uses NumPy and the PlanningCase format.
"""

import csv
import io
import re
import struct
import zipfile
from dataclasses import dataclass, field

import numpy as np

CHANNELS = [
    "playable",
    "ore",
    "liquid",
    "friendly_core",
    "enemy_core",
    "built",
    "turret",
    "wall",
    "drill",
    "conveyor",
    "pipes",
    "power",
    "factory",
    "unit_factory",
    "extras",
    "rotation",
]
ORES = [
    "Copper",
    "Lead",
    "Coal",
    "Sand",
    "Scrap",
    "Titanium",
    "Thorium",
    "Beryllium",
    "Tungsten",
]
DIR = ((1, 0), (0, 1), (-1, 0), (0, -1))
MAX = 256 << 20


@dataclass
class Layer:
    title: str
    blocks: dict = field(default_factory=dict)
    info: str = ""
    edges: list = field(default_factory=list)


@dataclass
class Map:
    name: str
    data: dict
    layers: list = field(default_factory=list)
    snapshots: dict = field(default_factory=dict)
    search: tuple = ()
    rates: dict = field(default_factory=dict)

    @property
    def shape(self):
        return next(iter(self.data.values())).shape


def array(stream):
    a = np.load(stream, allow_pickle=False)
    if isinstance(a, np.lib.npyio.NpzFile):
        with a:
            if sum(i.file_size for i in a.zip.infolist()) > MAX:
                raise ValueError("Array archive too large")
            aliases = {
                "fac": "factory",
                "friendly": "friendly_core",
                "enemy": "enemy_core",
            }
            fields = {aliases.get(k, k): a[k] for k in a.files}
        if len(fields) == 1 and (
            next(iter(fields)) not in CHANNELS or next(iter(fields.values())).ndim == 3
        ):
            a = next(iter(fields.values()))
        else:
            if fields and all(k.startswith("arr_") for k in fields):
                fields = dict(zip(CHANNELS, fields.values()))
            return checked(fields)
    if a.ndim == 2:
        return checked({"playable": a})
    if a.ndim != 3:
        raise ValueError("Expected a 2D array or a map with channels")
    if a.shape[-1] not in (3, 6, 15) and a.shape[0] in (3, 6, 15):
        a = np.moveaxis(a, 0, -1)
    if not 1 <= a.shape[-1] <= 20:
        raise ValueError("Unknown channel count")
    names = (
        ["playable", "ore", "factory"]
        if a.shape[-1] == 3
        else CHANNELS[:15] + [f"channel_{i}" for i in range(15, 20)]
    )
    return checked(dict(zip(names, np.moveaxis(a, -1, 0))))


def checked(fields):
    if not fields:
        raise ValueError("Empty map")
    shape = next(iter(fields.values())).shape
    if (
        len(shape) != 2
        or not all(shape)
        or max(shape) > 16384
        or shape[0] * shape[1] > 16000000
        or any(a.shape != shape or a.dtype.kind not in "biuf" for a in fields.values())
    ):
        raise ValueError("Invalid map shape or channel type")
    return fields


def blocks(rows):
    return {
        (int(r["x"]), int(r["y"])): (r["block"], int(r.get("rotation") or 0))
        for r in rows
    }


def geometry(title, drills, links, info="", drill="drill", belt="belt"):
    layer = Layer(title, {p: (drill, 0) for p in drills}, info)
    for x, y, u, v, terminal, kind, *flags in links:
        layer.blocks[x, y] = (
            (belt, "bridge-conveyor", "junction", "bridge-conveyor")[kind],
            0 if kind or u > x else 2 if u < x else 1 if v > y else 3,
        )
        if kind == 1 and not terminal:
            layer.edges.append((x, y, u, v))
    return layer


def tuples(s):
    return [
        tuple(map(int, m.split(",")))
        for m in re.findall(r"\[(-?\d+(?:, *-?\d+)+)\]", s)
    ]


def history(text, drill="drill", belt="belt"):
    candidate = "Candidate ?"
    stage = "Unknown"
    drills = []
    for line in text.splitlines():
        if line.startswith("Candidate "):
            candidate = line
        elif line.startswith("Stage "):
            stage = line
        elif line.startswith("Placements "):
            drills = tuples(line)
        elif line.startswith("Links "):
            yield geometry(
                "Search " + candidate.split()[1] + " · " + stage,
                drills,
                tuples(line),
                candidate,
                drill,
                belt,
            )


def load(path):
    if path.stat().st_size > MAX:
        raise ValueError("File exceeds 256 MiB")
    if path.suffix.lower() != ".zip":
        with path.open("rb") as f:
            return Map(path.name, array(f))
    with zipfile.ZipFile(path) as z:
        if sum(i.file_size for i in z.infolist()) > MAX:
            raise ValueError("Case exceeds 256 MiB")

        def text(n):
            return z.read(n).decode("utf8") if n in z.namelist() else ""

        def rows(n):
            return list(csv.DictReader(io.StringIO(text(n + ".csv"))))

        prefix = "before/" if "before/world.npy" in z.namelist() else "solution/"
        worlds = {
            label: array(io.BytesIO(z.read(n)))
            for label, n in [
                ("Export", prefix + "world.npy"),
                ("Planning", "solver-world.npy"),
            ]
            if n in z.namelist()
        }
        title = next(
            (s[4:] for s in text("case.txt").splitlines() if s.startswith("Map ")),
            path.name,
        )
        if not worlds:
            raise ValueError("No map in case")
        if len({next(iter(v.values())).shape for v in worlds.values()}) != 1:
            raise ValueError("Mismatched snapshots")
        m = Map(title, next(iter(worlds.values())), snapshots=worlds)
        for label, n in [
            ("Buildings", prefix + "buildings"),
            ("Queue", prefix + "queue"),
            ("Plan", "planned-blocks"),
        ]:
            records = rows(n)
            if records:
                layer = Layer(label, blocks(records))
                for r in records:
                    p = int(r["x"]), int(r["y"])
                    if r.get("breaking") == "true":
                        layer.blocks[p] = ("remove", 0)
                    if r.get("bridgeTargetX"):
                        layer.edges.append(
                            (*p, int(r["bridgeTargetX"]), int(r["bridgeTargetY"]))
                        )
                m.layers.append(layer)
        rates = rows("rates")
        m.rates = {
            (int(r["x"]), int(r["y"])): float(r["rate"])
            for r in rates
            if r["rate"] not in ("", "null")
        }
        plan = next((layer for layer in m.layers if layer.title == "Plan"), None)
        if plan and not plan.edges:
            for r in rates:
                if r.get("tx") and r.get("ty"):
                    x, y, u, v = (int(r[k]) for k in ("x", "y", "tx", "ty"))
                    if (
                        "bridge" in plan.blocks.get((x, y), ("",))[0]
                        and abs(u - x) + abs(v - y) > 1
                    ):
                        plan.edges.append((x, y, u, v))
        search = rows("search")
        if search:
            m.search = tuple(
                int(search[0][k]) for k in ("left", "bottom", "width", "height")
            )
        if "grid.bin" in z.namelist():
            b = z.read("grid.bin")
            if b[:4] == b"COA\x04":
                x, y, w, h, _, offset = struct.unpack_from(">6i", b, 8)
                k = 48 + w * h * 52
                if w > 0 and h > 0 and k + 4 <= len(b):
                    count = struct.unpack_from(">I", b, k)[0]
                    if count <= w * h:
                        m.spare = np.frombuffer(b, ">f4", w * h, k - w * h * 4).reshape(
                            h, w
                        )
                        m.origin = x, y
                        m.sites = {
                            (x + p % w - offset, y + p // w - offset): ("site", 0)
                            for (p,) in struct.iter_unpack(
                                ">i", b[k + 4 : k + 4 + 4 * count]
                            )
                        }
        report = {r["id"]: r for r in rows("candidates")}
        m.choices = []
        for chunk in text("candidate-details.txt").split("Candidate ")[1:]:
            lines = chunk.splitlines()
            key = lines[0].split()[0]
            r = report.get(key, {})
            info = "  ·  ".join(
                f"{k} {v if v != 'NaN' else 'unmeasured'}"
                for k, v in r.items()
                if k != "id"
            )
            title = f"#{key} {r.get('strategy', '')} · {r.get('decision', '')}"
            # Compaction may record zero or many proposals, including rejected
            # ones. Only the explicit Final record describes the finished route.
            final = next(
                (i for i, line in enumerate(lines) if line.startswith("Final ")), None
            )
            if final is None or not lines[1].startswith("Drills "):
                continue
            drills = tuples(lines[1])
            drill = next(
                (part[6:] for part in lines[0].split() if part.startswith("drill=")),
                "drill",
            )
            belt = next(
                (part[5:] for part in lines[0].split() if part.startswith("belt=")),
                "belt",
            )
            links = tuples(lines[final])
            layer = geometry(title, drills, links, info, drill, belt)
            # Use construction names and rotations when available, so the same
            # plan compares equal to its recorded candidate.
            for line in lines[final + 1 :]:
                if re.match(r"^\d+,\d+,", line):
                    x, y, name, rotation, *_ = line.split(",", 4)
                    layer.blocks[int(x), int(y)] = (name, int(rotation))
            m.choices.append(layer)
            if lines[2].startswith("Before ") and final > 3:
                before = tuples(lines[3])
                original = geometry(
                    "Before · " + title, drills, before, info, drill, belt
                )
                if original.blocks != layer.blocks or sorted(original.edges) != sorted(
                    layer.edges
                ):
                    m.choices.append(original)
        drill = next(
            (
                line[6:]
                for line in text("case.txt").splitlines()
                if line.startswith("Block ")
            ),
            "drill",
        )
        belt = (
            next(
                (
                    name
                    for name, *_ in plan.blocks.values()
                    if name in ("conveyor", "titanium-conveyor")
                ),
                "belt",
            )
            if plan
            else "belt"
        )
        m.trace = list(history(text("trace.txt"), drill, belt))
        return m
