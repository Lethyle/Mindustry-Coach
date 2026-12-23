"""Independent full enumeration on the captured Ground Zero grid."""
import ast
from collections import Counter
from pathlib import Path

lines = Path(__file__).with_name("lead.case.txt").read_text().splitlines()
data = dict(line.split(" ", 1) for line in lines[1:] if " " in line)
width, side = int(data["width"]), int(data["side"])
ore = set(map(int, data["ore"].split()))
footprints = {p: {p + y*width + x for y in range(side) for x in range(side)}
              for p in ast.literal_eval(data["candidates"])}
counts, exposed = Counter(), Counter()


def visit(taken, chosen):
    remaining = ore - taken
    if not remaining:
        counts[len(chosen)] += 1
        if all(any(cell + d not in taken for cell in footprints[p]
                   for d in (1, -1, width, -width)) for p in chosen):
            exposed[len(chosen)] += 1
        return
    target = min(remaining)
    for p, cells in footprints.items():
        if target in cells and cells.isdisjoint(taken):
            visit(taken | cells, chosen + [p])


visit(set(), [])
print("Complete packings", sorted(counts.items()))
print("No enclosed drill", sorted(exposed.items()))
assert counts[13] == 2 and min(counts) == 13 and min(exposed) == 14
