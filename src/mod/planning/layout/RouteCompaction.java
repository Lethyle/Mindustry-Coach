/*
 * Shorten legal runs and pair delivery lanes after collector selection.
 *
 * Referenced by CollectorNetworkSearch.
 * Uses RouteQuality, ProductionGraph, CollectorRouting.
 */
package mod.planning.layout;

import java.util.*;

final class RouteCompaction {
    private final LayoutGrid g;
    private final RouteQuality quality;

    private RouteCompaction(LayoutGrid grid) {
        g = grid;
        quality = new RouteQuality(grid);
    }

    private int pos(int x, int y) {
        return quality.pos(x, y);
    }

    private static void slide(LayoutGrid g, int[] previous, List<int[]> section, int at, int stride) {
        for (var link : section) {
            previous[2] = link[0] = g.x(at);
            previous[3] = link[1] = g.y(at);
            previous = link;
            at += stride;
        }
    }

    // Pickups, merges and pinned links bound each movable run.
    static void compact(LayoutGrid g, LayoutResult r) {
        if (r.links.isEmpty() || !g.retained.isEmpty()
                || r.links.stream().anyMatch(a -> g.installedPath[(a[1] - g.bottom) * g.width + a[0] - g.left]))
            return;
        r.log = new CompactionLog(r);
        trimExcursions(g, r);
        compactRuns(g, r);
        if (r.bridgeCount > 0)
            shortenLandings(g, r);
        if (r.streams > 1)
            new RouteCompaction(g).pairLanes(r);
        foldCorners(g, r);
        r.log.finish();
    }

    // If both sides of a square already feed the same belt, one side can
    // sometimes handle both pickups. Each accepted change removes one belt.
    static void foldCorners(LayoutGrid g, LayoutResult r) {
        var quality = new RouteQuality(g);
        var links = new HashMap<Integer, int[]>();
        var inputs = new HashMap<Integer, Integer>();
        for (var edge : r.links) {
            links.put(quality.pos(edge[0], edge[1]), edge);
            inputs.merge(quality.pos(edge[2], edge[3]), 1, Integer::sum);
        }
        for (var a : new ArrayList<>(r.links)) {
            int p = quality.pos(a[0], a[1]), q = quality.pos(a[2], a[3]);
            var b = links.get(q);
            if (links.get(p) != a || b == null || inputs.get(q) != 1 || !movable(g, p, a) || !movable(g, q, b))
                continue;
            int end = quality.pos(b[2], b[3]);
            if (Math.abs(end - q) == Math.abs(q - p))
                continue;
            int inside = p + (end - q);
            var feeder = links.get(inside);
            if (feeder == null || !movable(g, inside, feeder) || quality.pos(feeder[2], feeder[3]) != end)
                continue;
            var trial = new LayoutResult();
            trial.placements.addAll(r.placements);
            trial.bridgeCount = r.bridgeCount;
            trial.sacrificed = r.sacrificed;
            var turn = a.clone();
            turn[2] = feeder[0];
            turn[3] = feeder[1];
            for (var edge : r.links)
                if (edge != b)
                    trial.links.add(edge == a ? turn : edge);
            // A standalone pickup becomes part of the run. Trading one bend
            // for the eliminated merge is worthwhile if delivery is unchanged.
            float allowance = inputs.getOrDefault(inside, 0) == 0 ? RouteQuality.bendCost : 0;
            if (!CompactionLog.trial(r, "Merge corner", trial, quality,
                    quality.assess(trial, new ProductionGraph.Builder(g)) && trial.overload <= r.overload + .00001f
                            && trial.penalty <= r.penalty + allowance))
                continue;
            r.links.clear();
            r.links.addAll(trial.links);
            links.remove(q);
            links.put(p, turn);
            inputs.merge(inside, 1, Integer::sum);
            inputs.merge(end, -1, Integer::sum);
            quality.assess(r, new ProductionGraph.Builder(g));
        }
    }

    private static boolean movable(LayoutGrid g, int p, int[] edge) {
        return (edge.length <= 6 || edge[6] == 0) && edge[4] == 0 && edge[5] == 0 && !g.installedPath[p]
                && g.axis[p] == 0 && g.requiredTarget[p] == 0 && !g.junction[p] && g.repair[p] == 0
                && g.isolation[p] == 0;
    }

    // A returning collector can bypass a loop if every merge and pickup survives.
    private static void trimExcursions(LayoutGrid g, LayoutResult r) {
        var quality = new RouteQuality(g);
        var rim = RouteCoordination.producerRim(g, r);
        var links = new HashMap<Integer, int[]>();
        var inputs = new HashMap<Integer, Integer>();
        for (var edge : r.links) {
            links.put(quality.pos(edge[0], edge[1]), edge);
            inputs.merge(quality.pos(edge[2], edge[3]), 1, Integer::sum);
        }
        for (var start : new ArrayList<>(r.links)) {
            int p = quality.pos(start[0], start[1]);
            if (links.get(p) != start || start[4] != 0 || start[5] != 0 || g.requiredTarget[p] != 0 || g.axis[p] != 0
                    || g.protectedTiles[p] || g.target[p])
                continue;
            int first = quality.pos(start[2], start[3]);
            boolean nearby = false;
            for (int delta : new int[] { 1, -1, g.width, -g.width })
                if (p + delta != first && links.containsKey(p + delta))
                    nearby = true;
            if (!nearby)
                continue;
            var skip = new LinkedHashSet<int[]>();
            for (int u = first; u != p && links.containsKey(u);) {
                var edge = links.get(u);
                if (edge[5] != 0 || g.axis[u] != 0 || g.requiredTarget[u] != 0 || g.protectedTiles[u] || g.target[u])
                    break;
                if (!skip.isEmpty() && Math.abs(start[0] - edge[0]) + Math.abs(start[1] - edge[1]) == 1) {
                    var trial = new LayoutResult();
                    trial.placements.addAll(r.placements);
                    for (var old : r.links)
                        if (!skip.contains(old))
                            trial.links
                                    .add(old == start ? new int[] { start[0], start[1], edge[0], edge[1], 0, 0 } : old);
                    if (CompactionLog.trial(r, "shortcut", trial, quality,
                            quality.assess(trial, new ProductionGraph.Builder(g))
                                    && trial.overload <= r.overload + .00001f)) {
                        start[2] = edge[0];
                        start[3] = edge[1];
                        r.links.removeIf(skip::contains);
                        for (var old : skip)
                            links.remove(quality.pos(old[0], old[1]));
                        quality.assess(r, new ProductionGraph.Builder(g));
                        break;
                    }
                }
                if (edge[4] != 0 || inputs.getOrDefault(u, 0) != 1 || rim.get(u) || !skip.add(edge))
                    break;
                u = quality.pos(edge[2], edge[3]);
            }
        }
    }

    // Parallel delivery lanes must preserve both endpoints and belt count.
    private void pairLanes(LayoutResult r) {
        var builder = new ProductionGraph.Builder(g);
        if (!quality.assess(r, builder))
            return;
        var graph = builder.finish(0);
        if (graph.outputs.size() < 2)
            return;
        var rim = RouteCoordination.producerRim(g, r);
        var lanes = new HashMap<Integer, Integer>();
        var at = new HashMap<Integer, int[]>();
        for (var a : r.links)
            at.put(pos(a[0], a[1]), a);
        for (var e : graph.delivery)
            if (e.kind == 0)
                lanes.put(pos(e.x, e.y), pos(e.tx, e.ty));
        int[] prev = new int[g.size];
        for (var out : graph.outputs) {
            int start = pos(out.exit.tx, out.exit.ty), end = start;
            var run = new ArrayList<int[]>();
            while (lanes.containsKey(end) && !g.destination[lanes.get(end)] && !pinned(end)) {
                run.add(at.get(end));
                end = lanes.remove(end);
            }
            final int goal = end;
            if (run.size() > 2 && lanes.containsKey(goal)) {
                int gain = 0;
                for (var a : run) {
                    int u = pos(a[0], a[1]);
                    at.remove(u);
                    if (RouteCoordination.parallel(g, lanes, u, pos(a[2], a[3])))
                        gain--;
                }
                int found = RouteCoordination.path(
                        g, start, 0, prev, true, u -> !at.containsKey(u) && !rim.get(u) && !g.production.get(u)
                                && !g.protectedTiles[u] && !pinned(u) && !RouteCoordination.entrance(g, u),
                        u -> u == goal, null, lanes);
                var path = new ArrayList<int[]>();
                for (int v = found; v >= 0 && v != start; v = prev[v]) {
                    int u = prev[v];
                    if (RouteCoordination.parallel(g, lanes, u, v))
                        gain++;
                    path.add(new int[] { g.x(u), g.y(u), g.x(v), g.y(v), 0, 0 });
                }
                if (gain > 0 && path.size() == run.size()) {
                    Collections.reverse(path);
                    var trial = new LayoutResult();
                    trial.placements.addAll(r.placements);
                    trial.links.addAll(r.links);
                    for (int i = 0; i < run.size(); i++)
                        trial.links.set(r.links.indexOf(run.get(i)), path.get(i));
                    if (CompactionLog.trial(r, "pair lanes", trial, quality,
                            quality.assess(trial, new ProductionGraph.Builder(g)) && trial.overload <= r.overload
                                    && trial.sacrificed <= r.sacrificed && trial.penalty <= r.penalty + .001f)) {
                        r.links.clear();
                        r.links.addAll(trial.links);
                        run = path;
                        quality.assess(r, new ProductionGraph.Builder(g));
                    }
                }
            }
            for (var a : run) {
                int u = pos(a[0], a[1]);
                at.put(u, a);
                lanes.put(u, pos(a[2], a[3]));
            }
        }
    }

    private boolean pinned(int u) {
        return g.axis[u] != 0 || g.requiredTarget[u] != 0 || g.junction[u] || g.target[u];
    }

    // Keeping the old receiver as a belt preserves the downstream turn.
    private static void shortenLandings(LayoutGrid g, LayoutResult r) {
        var quality = new RouteQuality(g);
        var receivers = new HashMap<Integer, Integer>();
        var shared = new BitSet();
        var incoming = new BitSet();
        for (int i = 0; i < r.links.size(); i++) {
            var a = r.links.get(i);
            int q = quality.pos(a[2], a[3]);
            if (incoming.get(q))
                shared.set(q);
            incoming.set(q);
            if (a[5] == 3)
                receivers.put(quality.pos(a[0], a[1]), i);
        }
        for (int i = 0; i < r.links.size(); i++) {
            var send = r.links.get(i);
            if (send[5] != 1)
                continue;
            int p = quality.pos(send[0], send[1]), q = quality.pos(send[2], send[3]);
            var index = receivers.get(q);
            if (index == null || shared.get(q) || !g.free[q] || g.axis[q] != 0 || g.requiredTarget[q] != 0
                    || g.requiredTarget[p] != 0 || g.protectedTiles[q] || g.target[q])
                continue;
            int step = Integer.signum(q - p) * (send[0] == send[2] ? g.width : 1);
            for (int end = q - step; Math.abs(end - p) >= 2 * Math.abs(step); end -= step) {
                if (!g.free[end] || !g.bridgeFree[end] || g.installedPath[end] || g.axis[end] != 0
                        || g.requiredTarget[end] != 0 || g.target[end] || g.destination[end] || g.protectedTiles[end]
                        || g.production.get(end) || g.throughPort(end, end + step)
                        || g.crossesApproach(end, end + step))
                    break;
                var trial = new LayoutResult();
                trial.placements.addAll(r.placements);
                trial.links.addAll(r.links);
                var belt = r.links.get(index).clone();
                belt[5] = 0;
                trial.links.set(index, belt);
                var shorter = send.clone();
                shorter[2] = g.x(end);
                shorter[3] = g.y(end);
                trial.links.set(i, shorter);
                trial.links.add(new int[] { g.x(end), g.y(end), g.x(end + step), g.y(end + step), 0, 3 });
                trial.bridgeCount = r.bridgeCount;
                if (!CompactionLog.trial(r, "bridge landing", trial, quality,
                        quality.assess(trial, new ProductionGraph.Builder(g))
                                && trial.overload <= r.overload + .00001f))
                    break;
                r.links.clear();
                r.links.addAll(trial.links);
                index = r.links.size() - 1;
                quality.assess(r, new ProductionGraph.Builder(g));
            }
        }
    }

    static void compactRuns(LayoutGrid g, LayoutResult r) {
        var rim = RouteCoordination.producerRim(g, r);
        var quality = new RouteQuality(g);
        var occupied = new BitSet();
        for (var xy : r.placements) {
            int p = quality.pos(xy[0] + g.offset, xy[1] + g.offset);
            for (int c : g.cells)
                occupied.set(p + c);
        }
        var links = new HashMap<Integer, int[]>();
        var inputs = new HashMap<Integer, Integer>();
        for (int[] a : r.links) {
            links.put(quality.pos(a[0], a[1]), a);
            inputs.merge(quality.pos(a[2], a[3]), 1, Integer::sum);
        }
        var observer = new ProductionGraph.Builder(g);
        if (!quality.assess(r, observer))
            return;
        // Move closer to the drills, or strictly improve route quality at equal
        // distance. Repeated passes can expose an earlier corner without cycling.
        byte[] proximity = new byte[g.width * g.height];
        for (int p = occupied.nextSetBit(0); p >= 0; p = occupied.nextSetBit(p + 1)) {
            for (int dx = -3; dx <= 3; dx++)
                for (int dy = -3 + Math.abs(dx); dy <= 3 - Math.abs(dx); dy++) {
                    int q = p + dx + dy * g.width;
                    if (q >= 0 && q < proximity.length && Math.abs(q % g.width - p % g.width) == Math.abs(dx))
                        proximity[q] = (byte) Math.max(proximity[q], 4 - Math.abs(dx) - Math.abs(dy));
                }
        }
        boolean moved;
        do {
            moved = false;
            for (int[] a : r.links) {
                int p = quality.pos(a[0], a[1]), q = quality.pos(a[2], a[3]);
                if (!links.containsKey(p) || a[5] != 0 || g.installedPath[p] || g.requiredTarget[p] != 0
                        || g.axis[p] != 0 || g.destination[q])
                    continue;
                // Only the final position needs to gain a pickup.
                int shift = p - q, along = 0;
                boolean canStraighten = movable(g, p, a);
                var section = new ArrayList<int[]>();
                for (int u = q;; u += along) {
                    var b = links.get(u);
                    if (b == null || b[5] != 0 || b[4] != 0 || inputs.get(u) != 1 || g.installedPath[u]
                            || g.axis[u] != 0 || g.requiredTarget[u] != 0 || g.target[u] || b.length > 6 && b[6] != 0)
                        break;
                    int end = quality.pos(b[2], b[3]), corner = end + shift;
                    if (along == 0)
                        along = end - u;
                    if (end - u != along || Math.abs(along) == Math.abs(shift) || occupied.get(corner)
                            || links.containsKey(corner) || !g.free[corner] || g.installedPath[corner]
                            || g.junction[corner] || g.axis[corner] != 0 || g.requiredTarget[corner] != 0
                            || g.protectedTiles[corner] || g.target[corner] || g.production.get(corner)
                            || g.destination[corner] || RouteCoordination.entrance(g, corner))
                        break;
                    if (proximity[corner] < proximity[u])
                        break;
                    section.add(b);
                    canStraighten &= !rim.get(u) && !rim.get(corner) && g.repair[corner] == 0
                            && g.isolation[corner] == 0 && movable(g, u, b);
                    boolean level = proximity[corner] == proximity[u];
                    if (level) {
                        // Move a stair step up to the next parallel run. Retain
                        // both ends and all intermediate pickup and merge tiles.
                        var next = links.get(end);
                        if (next == null || next[5] != 0 || quality.pos(next[2], next[3]) - end != -shift
                                || !canStraighten)
                            continue;
                    }
                    float load = r.overload, cost = r.penalty;
                    slide(g, a, section, p + along, along);
                    if (CompactionLog.trial(r, level ? "straighten" : "slide", r, quality,
                            quality.assess(r, new ProductionGraph.Builder(g)) && r.overload <= load + .00001f
                                    && (!level || r.penalty < cost))) {
                        int old = q;
                        for (var link : section) {
                            int next = quality.pos(link[0], link[1]);
                            links.remove(old);
                            links.put(next, link);
                            inputs.remove(old);
                            inputs.put(next, 1);
                            old += along;
                        }
                        moved = true;
                        break;
                    }
                    slide(g, a, section, q, along);
                    r.overload = load;
                    r.penalty = cost;
                }
            }
        } while (moved);
        quality.assess(r, new ProductionGraph.Builder(g));
        // Reversing the run up to the last merge preserves its feeders.
        for (var start : new ArrayList<>(r.links)) {
            int p = quality.pos(start[0], start[1]);
            if (start[4] != 0 || !RouteCoordination.entrance(g, p) || !r.links.contains(start))
                continue;
            var run = new ArrayList<int[]>();
            int keep = 1, u = p;
            while (links.containsKey(u) && !g.installedPath[u] && g.axis[u] == 0 && g.requiredTarget[u] == 0
                    && !g.target[u] && links.get(u)[5] == 0) {
                var step = links.get(u);
                run.add(step);
                if (inputs.getOrDefault(u, 0) > 1 || rim.get(u))
                    keep = run.size();
                u = quality.pos(step[2], step[3]);
            }
            if (!g.destination[u] || run.size() <= keep)
                continue;
            int dest = p;
            for (int d : new int[] { 1, g.width, -1, -g.width })
                if (g.destination[p + d]) {
                    dest = p + d;
                    break;
                }
            if (dest == p)
                continue;
            var trial = new LayoutResult();
            trial.placements.addAll(r.placements);
            trial.links.addAll(r.links);
            trial.links.removeAll(run);
            for (int k = 0; k < keep; k++) {
                var a = run.get(k);
                trial.links.add(new int[] { a[0], a[1], g.x(dest), g.y(dest), k == 0 ? 1 : 0, 0 });
                dest = quality.pos(a[0], a[1]);
            }
            if (CompactionLog.trial(r, "core approach", trial, quality,
                    quality.assess(trial, new ProductionGraph.Builder(g)) && trial.overload <= r.overload + .00001f)) {
                r.links.clear();
                r.links.addAll(trial.links);
                quality.assess(r, new ProductionGraph.Builder(g));
                break;
            }
        }
        // A shorter approach must preserve port and neighbour access.
        if (r.links.stream().noneMatch(a -> a[4] == 1) || g.hasResidual)
            return;
        var measured = new ProductionGraph.Builder(g);
        if (!quality.assess(r, measured))
            return;
        var graph = measured.finish(0);
        if (graph.delivery.isEmpty() || graph.outputs.stream().anyMatch(o -> o.exit.kind < 0))
            return;
        var alt = CollectorRouting.route(g, graph, graph.outputs.size(), -1, false);
        if (alt == null || alt.overload > r.overload + .00001f || alt.sacrificed > r.sacrificed
                || alt.bridgeCount != r.bridgeCount)
            return;
        var access = new CollectorNetworkSearch(g);
        int[] before = access.costs(r), after = access.costs(alt);
        if (after[4] + 24 * after[2] >= before[4] + 24 * before[2] || after[1] > before[1] || after[2] > before[2]
                || after[5] > before[5])
            return;
        for (var link : alt.links) {
            int p = quality.pos(link[0], link[1]);
            if (g.production.get(p) && !links.containsKey(p))
                return;
        }
        CompactionLog.trial(r, "reroute", alt, quality, true);
        r.links.clear();
        r.links.addAll(alt.links);
        r.sacrificed = alt.sacrificed;
        quality.assess(r, new ProductionGraph.Builder(g));
    }
}
