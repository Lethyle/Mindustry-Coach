/*
 * Collapse side-by-side pickup lanes into one straight run ending at their downstream turn.
 *
 * Referenced by LayoutSearch.
 * Uses RouteQuality to validate all producer contacts after a coordinated change.
 */
package mod.planning.layout;

import java.util.*;

final class CollectorFold {
    static LayoutResult reduce(LayoutGrid g, LayoutResult r) {
        if (r.bridgeCount == 0 || r.links.isEmpty() || r.streams > 1 || g.hasResidual || !g.retained.isEmpty())
            return r;
        var quality = new RouteQuality(g);
        var occupied = new BitSet();
        for (var a : r.placements) {
            int p = quality.pos(a[0] + g.offset, a[1] + g.offset);
            for (int d : g.cells)
                occupied.set(p + d);
        }
        var edges = new HashMap<Integer, int[]>();
        for (var a : r.links) {
            int p = quality.pos(a[0], a[1]);
            if (g.installedPath[p] || a[5] == 2)
                return r;
            edges.put(p, a);
        }
        LayoutResult best = r;
        int trials = 0;
        // A belt turning back parallel to its neighbour suggests a collector
        // returning to a merge. Try moving that merge to the end of the run.
        outer: for (var a : r.links) {
            int end = quality.pos(a[0], a[1]), step = quality.pos(a[2], a[3]) - end;
            if (a[5] != 0 || Math.abs(step) != 1 && Math.abs(step) != g.width)
                continue;
            int normal = Math.abs(step) == 1 ? g.width : 1;
            for (int side = -normal; side <= normal; side += 2 * normal) {
                var exit = edges.get(end + side);
                if (exit == null || quality.pos(exit[2], exit[3]) != end + side - step)
                    continue;
                BitSet remove = new BitSet();
                int length = 0;
                for (int i = 1; i <= 16; i++) {
                    int p = end + i * step;
                    if (!g.free[p] || occupied.get(p) || g.axis[p] != 0 || g.requiredTarget[p] != 0
                            || g.protectedTiles[p] || g.destination[p] || g.junction[p] || g.repair[p] != 0
                            || g.isolation[p] != 0 || g.production.get(p))
                        break;
                    var belt = edges.get(p);
                    var other = edges.get(p + side);
                    if (belt != null && (belt[5] != 0 || belt[4] != 0))
                        break;
                    if (other != null && (other[4] != 0 || other[5] != 0 || g.requiredTarget[p + side] != 0
                            || g.axis[p + side] != 0 || g.repair[p + side] != 0 || g.isolation[p + side] != 0
                            || g.protectedTiles[p + side]))
                        break;
                    if (belt == null && other == null)
                        break;
                    if (belt != null)
                        remove.set(p);
                    if (other != null)
                        remove.set(p + side);
                    length = i;
                }
                // Keep ordinary feeder edits intact. Only rebuild a return lane
                // anchored at a bridge receiver feeding straight into the strip.
                var receiver = edges.get(end + (length + 1) * step);
                if (receiver == null || receiver[5] != 3
                        || quality.pos(receiver[2], receiver[3]) != end + length * step)
                    continue;
                if (remove.cardinality() <= length || g.requiredTarget[end] != 0 || g.axis[end] != 0 || a[4] != 0
                        || g.repair[end] != 0 || g.isolation[end] != 0)
                    continue;
                if (++trials > 8 || g.cancelled.getAsBoolean())
                    break outer;
                LayoutResult alt = new LayoutResult();
                alt.coverage = r.coverage;
                alt.placements.addAll(r.placements);
                alt.bridgeCount = r.bridgeCount;
                alt.bridgesOnOre = r.bridgesOnOre;
                alt.sacrificed = r.sacrificed;
                for (var b : r.links)
                    if (b != a && !remove.get(quality.pos(b[0], b[1])))
                        alt.links.add(b.clone());
                for (int i = length; i >= 0; i--) {
                    int p = end + i * step, q = i == 0 ? p + side : p - step;
                    alt.links.add(new int[] { g.x(p), g.y(p), g.x(q), g.y(q), 0, 0 });
                }
                if (quality.assess(alt, new ProductionGraph.Builder(g)) && alt.overload <= r.overload
                        && alt.ports == r.ports && alt.penalty < best.penalty && alt.links.size() < r.links.size()) {
                    SearchAudit.count("fold");
                    best = alt;
                }
            }
        }
        return best;
    }
}
