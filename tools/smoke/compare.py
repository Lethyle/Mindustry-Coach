"""Compare two isolated Probe runs on the same saved Fork map."""
from pathlib import Path
import re
from statistics import median
import sys


def timings(folder):
    log = (folder / "Mindustry/last_log.txt").read_text(encoding="utf-8")
    for marker in ["PROBE replayed Fork", "Scan button pressed", "PROBE placements"]:
        if marker not in log:
            raise RuntimeError(f"{folder} missing {marker}")
    if "[E]" in log or (folder / "launchid.dat").exists():
        raise RuntimeError(f"Game errors in {folder}")
    print(folder)
    events = re.findall(r"Coach capture (\d+) tiles in (\d+) us", log)
    if events:
        for count in sorted({int(n) for n, _ in events}):
            samples = [int(t) for n, t in events if int(n) == count]
            print(count, "tiles,", len(samples), "batches, median", median(samples), "us")
        return
    for stage in ["Core loop", "Scan + file output"]:
        samples = [int(x) for x in re.findall(re.escape(stage) + r" completed in (\d+)ms", log)][3:]
        if len(samples) < 10:
            raise RuntimeError("Too few completed scans")
        print(stage, len(samples), "samples, median", median(samples), "ms, range", min(samples), max(samples))


if __name__ == "__main__":
    before, after = map(Path, sys.argv[1:])
    for folder in (before, after):
        timings(folder)
    for filename in ("fork.msav", "mods/TileData.npy", "mods/TileData_debug.json", "mods/TileChecks.json", "coords.txt"):
        if (before / filename).read_bytes() != (after / filename).read_bytes():
            raise RuntimeError(f"Mismatch in {filename}")
        print(filename, "identical")
