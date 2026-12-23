"""Run from the project root with a JDK, NumPy, game JAR, old and new Coach JARs."""
from pathlib import Path
import os
import subprocess
import sys
import tempfile

import numpy as np


def generate(folder):
    rng = np.random.default_rng(42)
    for i in range(250):
        a = np.zeros((10, 12, 15), dtype=np.uint8)
        a[:, :, 0] = 1
        if i % 19:
            a[1, 2, 3] = 1
        if i % 23:
            a[1:6, 3:9, 1] = (rng.random((5, 6)) < .55) * (1 + i % 7)
            a[7:9, 4:7, 1] = 2
        a[:, :, 5] = rng.random((10, 12)) < (1 if i % 31 == 0 else .09)
        with (folder / f"{i:03}.case").open("wb") as stream:
            np.save(stream, a)


def replay(folder, game, jar):
    cp = os.pathsep.join([str(folder), jar, game])
    output = subprocess.check_output(["java", "-cp", cp, "Replay", str(folder)], text=True)
    return [line for line in output.splitlines() if line.startswith("RESULT ")]


if __name__ == "__main__":
    game, old, new, *snapshots = sys.argv[1:]
    with tempfile.TemporaryDirectory() as tmp:
        folder = Path(tmp)
        generate(folder)
        for i, path in enumerate(snapshots):
            (folder / f"map{i}.case").write_bytes(Path(path).read_bytes())
        subprocess.run(["javac", "-cp", os.pathsep.join([old, game]), "-d", tmp,
                        str(Path(__file__).with_name("Replay.java"))], check=True)
        a, b = replay(folder, game, old), replay(folder, game, new)
        if len(a) != 250 + len(snapshots) or len(a) != len(b):
            raise RuntimeError("Missing replay output")
        for left, right in zip(a, b):
            if left != right:
                raise RuntimeError(f"{left} != {right}")
        print(f"Identical ordered placements for {len(a)} snapshots")
