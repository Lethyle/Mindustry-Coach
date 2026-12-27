package mod.planning.layout;

import java.util.*;

/**
 * Compare independently rebuilt collector trees for the same production
 * footprints.
 */
public final class NetworkSearch {
    private final LayoutGrid g;
    private final RouteQuality quality;
    private final BitSet contact = new BitSet(), ports = new BitSet(), used = new BitSet();
    private final int[] dirs, frontier;
    private final BitSet reachable = new BitSet(), accessibleBefore = new BitSet();

    private int pos(int x, int y) {
        return (y - g.bottom) * g.width + x - g.left;
    }

    NetworkSearch(LayoutGrid grid) {
        g = grid;
        quality = new RouteQuality(g);
        frontier = new int[g.size];
        dirs = new int[] { 1, g.width, -1, -g.width };
        for (int i = 0; i < g.size; i++)
            if (g.receiver(i))
                for (int d : dirs)
                    if (g.free[i + d])
                        ports.set(i + d);
        for (int p = ports.nextSetBit(0); p >= 0; p = ports.nextSetBit(p + 1))
            if (accessible(p))
                accessibleBefore.set(p);
    }

    // A free port needs an ordinary approach from outside the planning window.
    // Other ports cannot serve as its entrance. Ignore pre-existing isolation.
    boolean accessible(int port) {
        reachable.clear();
        int tail = 1;
        frontier[0] = port;
        for (int head = 0; head < tail; head++) {
            int p = frontier[head];
            for (int d : dirs) {
                int q = p + d;
                if (reachable.get(q) || !g.free[q] || used.get(q) || ports.get(q) || g.installedPath[q]
                        || g.axis[q] != 0 || g.destination[q])
                    continue;
                int x = q % g.width, y = q / g.width;
                if (x == 1 || x == g.width - 2 || y == 1 || y == g.height - 2)
                    return true;
                reachable.set(q);
                frontier[tail++] = q;
            }
        }
        return false;
    }

    private static void slide(LayoutGrid g, int[] previous, List<int[]> section, int at, int stride) {
        for (var link : section) {
            previous[2] = link[0] = g.x(at);
            previous[3] = link[1] = g.y(at);
            previous = link;
            at += stride;
        }
    }

    // Shift plain runs toward the producer.
    // Stop a free delivery tail at its first usable entrance. Never move a
    // pickup, split a merge or change an installed or explicitly pinned link.
    public static void compact(LayoutGrid g, LayoutResult r) {
        if (r.links.isEmpty() || !g.retained.isEmpty()
                || r.links.stream().anyMatch(a -> g.installedPath[(a[1] - g.bottom) * g.width + a[0] - g.left]))
            return;
        compactRuns(g, r);
        if (r.bridgeCount > 0)
            shortenLandings(g, r);
        if (r.streams > 1)
            new NetworkSearch(g).pairLanes(r);
    }

    // Keep both ends of each plain delivery fixed. Prefer longer shared
    // corridors only when the replacement needs exactly the same belts.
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
                int found = RouteCoordination.path(g, start, 0, prev, true,
                        u -> !at.containsKey(u) && !rim.get(u) && !g.production.get(u)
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
                    if (quality.assess(trial, new ProductionGraph.Builder(g)) && trial.overload <= r.overload
                            && trial.sacrificed <= r.sacrificed && trial.penalty <= r.penalty + .001f) {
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

    // Stop a single incoming span at the first clear landing. Keep the
    // old receiver as a belt so its downstream route and turn stay intact.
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
                        || g.requiredTarget[end] != 0 || g.target[end] || g.destination[end]
                        || g.protectedTiles[end] || g.production.get(end) || g.throughPort(end, end + step)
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
                if (!quality.assess(trial, new ProductionGraph.Builder(g)) || trial.overload > r.overload + .00001f)
                    break;
                r.links.clear();
                r.links.addAll(trial.links);
                index = r.links.size() - 1;
                quality.assess(r, new ProductionGraph.Builder(g));
            }
        }
    }

    private static void compactRuns(LayoutGrid g, LayoutResult r) {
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
        // A slide can expose another corner earlier in construction order.
        // Distance bands let a run cross a gap one row at a time. Every
        // accepted slide strictly reduces total distance in this bounded area.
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
                // Move a straight section as one transaction. Intermediate corners
                // need not touch a drill if the final slide gains a pickup.
                int shift = p - q, along = 0;
                var section = new ArrayList<int[]>();
                for (int u = q;; u += along) {
                    var b = links.get(u);
                    if (b == null || b[5] != 0 || b[4] != 0 || inputs.get(u) != 1
                            || g.installedPath[u] || g.axis[u] != 0 || g.requiredTarget[u] != 0 || g.target[u]
                            || b.length > 6 && b[6] != 0)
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
                    if (proximity[corner] == proximity[u])
                        continue;
                    float load = r.overload;
                    slide(g, a, section, p + along, along);
                    if (quality.assess(r, new ProductionGraph.Builder(g)) && r.overload <= load + .00001f) {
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
                }
            }
        } while (moved);
        quality.assess(r, new ProductionGraph.Builder(g));
        // Re-root a tree at an earlier entrance. Reverse the run up to
        // its last merge, keeping all feeders, then drop the unused tail.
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
            if (quality.assess(trial, new ProductionGraph.Builder(g)) && trial.overload <= r.overload + .00001f) {
                r.links.clear();
                r.links.addAll(trial.links);
                quality.assess(r, new ProductionGraph.Builder(g));
                break;
            }
        }
        // Compare an unrestricted delivery from the same pickup tree. A
        // shorter approach must preserve accessible ports and adjacent sites.
        if (r.links.stream().noneMatch(a -> a[4] == 1) || g.hasResidual)
            return;
        var measured = new ProductionGraph.Builder(g);
        if (!quality.assess(r, measured))
            return;
        var graph = measured.finish(0);
        if (graph.delivery.isEmpty() || graph.outputs.stream().anyMatch(o -> o.exit.kind < 0))
            return;
        var alt = CollectorRouting.route(g, graph, graph.outputs.size(), -1, false);
        if (alt == null || alt.overload > r.overload + .00001f
                || alt.sacrificed > r.sacrificed || alt.bridgeCount != r.bridgeCount)
            return;
        var access = new NetworkSearch(g);
        int[] before = access.costs(r), after = access.costs(alt);
        if (after[4] + 24 * after[2] >= before[4] + 24 * before[2] || after[1] > before[1] || after[2] > before[2]
                || after[5] > before[5])
            return;
        for (var link : alt.links) {
            int p = quality.pos(link[0], link[1]);
            if (g.production.get(p) && !links.containsKey(p))
                return;
        }
        r.links.clear();
        r.links.addAll(alt.links);
        r.sacrificed = alt.sacrificed;
        quality.assess(r, new ProductionGraph.Builder(g));
    }

    private LayoutResult seed(LayoutResult r, boolean preserve) {
        LayoutResult n = new LayoutResult();
        n.coverage = r.coverage;
        n.placements.addAll(r.placements);
        n.sacrificed = g.size;
        // Follow each local sender to its receiver, including any intermediate relays.
        BitSet keep = new BitSet();
        for (int[] a : r.links)
            if (a[5] == 1 && (preserve || contact.get(pos(a[0], a[1]))))
                keep.set(pos(a[0], a[1]));
        boolean changed;
        do {
            changed = false;
            for (int[] a : r.links)
                if (a[5] == 1 && keep.get(pos(a[0], a[1]))) {
                    int q = pos(a[2], a[3]);
                    if (!keep.get(q)) {
                        keep.set(q);
                        changed = true;
                    }
                }
        } while (changed);
        for (int[] a : r.links)
            if ((a[5] == 1 || a[5] == 3) && keep.get(pos(a[0], a[1]))) {
                n.links.add(a.clone());
                n.bridgeCount++;
                if (g.protectedTiles[pos(a[0], a[1])])
                    n.bridgesOnOre++;
            }
        return n;
    }

    // Shift an endpoint along its original span, or join an existing receiving
    // endpoint.
    private List<int[]> changes(LayoutResult plan) {
        List<int[]> shifts = new ArrayList<>();
        BitSet taken = new BitSet();
        for (int[] a : plan.placements) {
            int p = pos(a[0] + g.offset, a[1] + g.offset);
            for (int d : g.cells)
                taken.set(p + d);
        }
        for (int[] a : plan.links)
            if (a[5] == 1 || a[5] == 3)
                taken.set(pos(a[0], a[1]));
        for (int[] a : plan.links)
            if (a[5] == 1) {
                int from = pos(a[0], a[1]), to = pos(a[2], a[3]);
                if (!contact.get(from))
                    continue;
                int count = 0;
                boolean receiver = false;
                for (int[] b : plan.links) {
                    if (b[5] == 1 && pos(b[2], b[3]) == to)
                        count++;
                    if (b[5] == 3 && pos(b[0], b[1]) == to)
                        receiver = true;
                }
                if (count != 1 || !receiver)
                    continue;
                int step = Integer.signum(to - from) * (a[0] == a[2] ? g.width : 1);
                for (int k = 1; k <= g.bridgeRange; k++) {
                    int q = from + step * k;
                    if (q < 0 || q >= g.size || g.x(q) == g.left || g.x(q) == g.left + g.width - 1)
                        break;
                    if (q == to || g.axis[q] != 0 || !g.bridgeFree[q] || g.installedPath[q] || g.protectedTiles[q])
                        continue;
                    boolean join = false;
                    for (int[] b : plan.links)
                        if (b[5] == 3 && pos(b[0], b[1]) == q)
                            join = true;
                    if (join || !taken.get(q))
                        shifts.add(new int[] { from, to, q, join ? 1 : 0 });
                }
            }
        // Try a perpendicular relay where the terminal would otherwise block
        // a local side feed. Keep ordinary moves first for deterministic ties.
        List<int[]> relays = new ArrayList<>();
        for (int[] move : shifts) {
            if (move[3] != 0)
                continue;
            int mid = move[2];
            int perpendicular = Math.abs(move[0] - mid) < g.width ? g.width : 1;
            for (int d : new int[] { perpendicular, -perpendicular }) {
                int end = mid + d;
                if (!taken.get(end) && g.bridgeFree[end] && !g.installedPath[end] && g.axis[end] == 0
                        && !g.protectedTiles[end] && (contact.get(mid) || contact.get(end)))
                    relays.add(new int[] { move[0], move[1], mid, 0, end });
            }
        }
        List<int[]> all = new ArrayList<>();
        for (int i = 0; i < Math.min(16, shifts.size()); i++)
            all.add(shifts.get(i));
        all.addAll(relays.subList(0, Math.min(16, relays.size())));
        return all;
    }

    // A sender sitting inside a span can collect locally, then forward
    // into the same terminal. Rebuild the other collectors from scratch.
    private List<LayoutResult> chains(LayoutResult original) {
        List<LayoutResult> result = new ArrayList<>();
        for (int[] a : original.links) {
            if (a[5] != 1)
                continue;
            int start = pos(a[0], a[1]), end = pos(a[2], a[3]);
            int step = Integer.signum(end - start) * (a[0] == a[2] ? g.width : 1);
            if (step == 0 || (end - start) % step != 0)
                continue;
            for (int mid = start + step; mid != end; mid += step) {
                if (!contact.get(mid) || !g.bridgeFree[mid] || g.installedPath[mid] || g.axis[mid] != 0)
                    continue;
                boolean sender = false;
                for (int[] b : original.links)
                    if (b[5] == 1 && pos(b[0], b[1]) == mid)
                        sender = true;
                if (!sender)
                    continue;
                for (int[] b : original.links)
                    if (b[5] == 3 && pos(b[0], b[1]) == end) {
                        LayoutResult n = new LayoutResult();
                        n.placements.addAll(original.placements);
                        n.coverage = original.coverage;
                        n.sacrificed = g.size;
                        n.links.add(new int[] { a[0], a[1], g.x(mid), g.y(mid), 0, 1 });
                        n.links.add(new int[] { g.x(mid), g.y(mid), b[0], b[1], 0, 1 });
                        n.links.add(b.clone());
                        n.bridgeCount = 3;
                        for (int p : new int[] { start, mid, end })
                            if (g.protectedTiles[p])
                                n.bridgesOnOre++;
                        result.add(n);
                    }
            }
        }
        return result;
    }

    // Fold a terminal onto an existing collector alongside its output run.
    // Keep the downstream tree intact and use the former belt as a relay
    // so the side feed remains legal. Try each earlier rejoin point.
    private LayoutResult fold(LayoutResult base, int[] move) {
        if (move.length != 5)
            return null;
        int terminal = move[1], mid = move[2], end = move[4], d = end - mid, offset = mid - terminal;
        if (Math.abs(offset) != 1 && Math.abs(offset) != g.width)
            return null;
        Map<Integer, int[]> edges = new HashMap<>();
        for (int[] a : base.links)
            edges.put(pos(a[0], a[1]), a);
        if (!edges.containsKey(move[0]) || edges.get(move[0])[5] != 1 || !edges.containsKey(terminal)
                || edges.get(terminal)[5] != 3 || pos(edges.get(move[0])[2], edges.get(move[0])[3]) != terminal)
            return null;
        int[] in = edges.get(mid), out = edges.get(end);
        if (in == null || out == null || in[5] != 0 || out[5] != 0 || pos(in[2], in[3]) != end)
            return null;
        List<Integer> run = new ArrayList<>();
        for (int p = terminal; edges.containsKey(p); p += d) {
            int[] edge = edges.get(p);
            if (g.installedPath[p] || (p != terminal && edge[5] != 0))
                break;
            int above = p + offset;
            if (run.size() >= 2 && edges.containsKey(above)) {
                if (pos(edges.get(above)[2], edges.get(above)[3]) != p)
                    break;
                LayoutResult n = new LayoutResult();
                n.placements.addAll(base.placements);
                n.coverage = base.coverage;
                n.bridgeCount = base.bridgeCount + 1;
                n.bridgesOnOre = base.bridgesOnOre - (g.protectedTiles[terminal] ? 1 : 0);
                for (int[] a : base.links) {
                    int src = pos(a[0], a[1]);
                    if (run.contains(src) || src == mid || src == end)
                        continue;
                    if (src == move[0])
                        n.links.add(new int[] { a[0], a[1], g.x(mid), g.y(mid), 0, 1 });
                    else
                        n.links.add(a.clone());
                }
                n.links.add(new int[] { g.x(mid), g.y(mid), g.x(end), g.y(end), 0, 1 });
                for (int q = end; q != above; q += d)
                    n.links.add(new int[] { g.x(q), g.y(q), g.x(q + d), g.y(q + d), 0, q == end ? 3 : 0 });
                for (int[] a : n.links)
                    if (g.protectedTiles[pos(a[0], a[1])])
                        n.sacrificed++;
                return n;
            }
            if (run.size() >= 2 && (!g.free[above] || g.axis[above] != 0 || g.installedPath[above]
                    || g.protectedTiles[above] || g.requiredTarget[above] != 0 || g.destination[above]))
                break;
            if (pos(edge[2], edge[3]) != p + d)
                break;
            run.add(p);
        }
        return null;
    }

    private void shift(LayoutResult n, int[] move) {
        for (Iterator<int[]> it = n.links.iterator(); it.hasNext();) {
            int[] a = it.next();
            int p = pos(a[0], a[1]);
            if (p == move[0]) {
                a[2] = g.x(move[2]);
                a[3] = g.y(move[2]);
            }
            if (p == move[1]) {
                if (g.protectedTiles[p])
                    n.bridgesOnOre--;
                if (move[3] == 1) {
                    it.remove();
                    n.bridgeCount--;
                } else {
                    a[0] = a[2] = g.x(move[2]);
                    a[1] = a[3] = g.y(move[2]);
                }
            }
        }
        if (move.length == 5) {
            int mid = move[2], end = move[4];
            for (int[] a : n.links)
                if (pos(a[0], a[1]) == mid && a[5] == 3) {
                    a[2] = g.x(end);
                    a[3] = g.y(end);
                    a[5] = 1;
                    break;
                }
            n.links.add(new int[] { g.x(end), g.y(end), g.x(end), g.y(end), 0, 3 });
            n.bridgeCount++;
        }
    }

    private int[] costs(LayoutResult r) {
        used.clear();
        int ore = 0, cross = 0, remote = 0, lost = 0, built = 0;
        for (int[] a : r.links) {
            int p = pos(a[0], a[1]);
            used.set(p);
            if (!g.installedPath[p] || a[5] == 0 && g.requiredTarget[p] != pos(a[2], a[3])) {
                built++;
                if (g.protectedTiles[p] && !g.target[p])
                    ore++;
            }
            if (a[5] == 2 && !g.existingJunctions.get(p))
                cross++;
            if (a[5] == 1 && !contact.get(p))
                remote++;
            if (ports.get(p) && !g.receiver(pos(a[2], a[3])))
                lost++;
        }
        for (int[] xy : r.placements) {
            int p = pos(xy[0] + g.offset, xy[1] + g.offset);
            for (int cell : g.cells)
                used.set(p + cell);
        }
        for (int p = accessibleBefore.nextSetBit(0); p >= 0; p = accessibleBefore.nextSetBit(p + 1))
            if (!used.get(p) && !accessible(p))
                lost++;
        // Crossing a line costs one replacement. Do not trade an arbitrary
        // number of new tiles for a single avoided crossing.
        return new int[] { r.ports, ore, lost, remote, built + cross + r.streams, cross };
    }

    private static final String[] criteria = { "Destination inputs", "Other resources", "Entrance access",
            "Transport bridges", "Construction and connections", "Crossings" };

    LayoutResult improve(LayoutResult original) {
        if (original.links.isEmpty())
            return original;
        for (int[] a : original.placements) {
            int p = pos(a[0] + g.offset, a[1] + g.offset);
            for (int d : g.rim)
                contact.set(p + d);
        }
        LayoutResult best = original;
        int[] cost = costs(best);
        List<int[]> moves = changes(original);
        List<LayoutResult> chains = chains(original);
        int regular = 20 + moves.size() * 2;
        for (int trial = 0; trial < regular + chains.size() * 4; trial++) {
            int turn = trial < 20 ? trial / 5 : trial % 4, order = trial % 5;
            if (g.cancelled.getAsBoolean())
                throw new java.util.concurrent.CancellationException();
            boolean chain = trial >= regular;
            LayoutResult n = chain ? seed(chains.get((trial - regular) / 4), true)
                    : seed(original, trial >= 20 || turn >= 2 && cost[3] > 0);
            if (!chain && trial >= 20)
                shift(n, moves.get((trial - 20) / 2));
            CapacityRouter.collect(g, n, order, turn);
            if (n.sacrificed == g.size)
                continue;
            if (g.trace != null)
                g.trace.begin(n, (chain ? "Inline relay "
                        : trial >= 20
                                ? (moves.get((trial - 20) / 2).length == 5 ? "Turning relay " : "Bridge alternative ")
                                : "Shared collection ")
                        + order + "/" + turn);
            boolean valid = quality.assess(n);
            boolean wins = false;
            String reason = "Existing route";
            if (valid) {
                int[] next = costs(n);
                if (Math.abs(n.overload - best.overload) > .00001f) {
                    wins = n.overload < best.overload;
                    reason = "Overload";
                } else if (n.ports <= original.ports && (n.penalty <= original.penalty || next[1] < cost[1]
                        || next[2] < cost[2] || next[4] < cost[4] || next[5] < cost[5])) {
                    int i = 0;
                    while (i < cost.length && cost[i] == next[i])
                        i++;
                    wins = i < cost.length ? next[i] < cost[i] : n.penalty < best.penalty;
                    reason = i < cost.length ? criteria[i] : "Route penalty";
                } else
                    reason = "No compensating access or crossing benefit";
                if (wins) {
                    best = n;
                    cost = next;
                }
            }
            if (g.trace != null)
                g.trace.assessed(n, valid, wins, quality, reason);
        }
        for (int[] move : moves) {
            LayoutResult n = fold(best, move);
            if (n == null)
                continue;
            if (g.trace != null)
                g.trace.begin(n, "Fold collector");
            boolean valid = quality.assess(n);
            int[] next = valid ? costs(n) : null;
            int i = 0;
            while (valid && i < cost.length && next[i] == cost[i])
                i++;
            boolean wins = valid && n.overload <= best.overload && i < cost.length && next[i] < cost[i];
            if (g.trace != null)
                g.trace.assessed(n, valid, wins, quality, "Collector footprint");
            if (wins) {
                best = n;
                cost = next;
            }
        }
        return best;
    }
}
