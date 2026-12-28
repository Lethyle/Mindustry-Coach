/*
 * Compare collector trees for fixed drill footprints and check that usable access survives.
 *
 * Referenced by MiningPlanner, LayoutFixture, LayoutSearch.
 * Uses RouteCompaction, RouteQuality, ProductionGraph.
 */
package mod.planning.layout;

import java.util.*;

/**
 * Compare independently rebuilt collector trees for the same production
 * footprints.
 */
public final class CollectorNetworkSearch {
    private final LayoutGrid g;
    private final RouteQuality quality;
    private final BitSet contact = new BitSet(), ports = new BitSet(), used = new BitSet();
    private final int[] dirs, frontier;
    private final BitSet reachable = new BitSet(), accessibleBefore = new BitSet();

    private int pos(int x, int y) {
        return (y - g.bottom) * g.width + x - g.left;
    }

    CollectorNetworkSearch(LayoutGrid grid) {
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

    public static void compact(LayoutGrid grid, LayoutResult result) {
        RouteCompaction.compact(grid, result);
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

    int[] costs(LayoutResult r) {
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
        // Bridge alternatives can change their seed between trials. Only
        // collapse duplicate orders for ordinary runs with no bridges.
        int orders = original.bridgeCount == 0 ? CapacityRouter.distinctOrders(g, original) : 31;
        int regular = 20 + moves.size() * 2;
        for (int trial = 0; trial < regular + chains.size() * 4; trial++) {
            int turn = trial < 20 ? trial / 5 : trial % 4, order = trial % 5;
            if (g.cancelled.getAsBoolean())
                throw new java.util.concurrent.CancellationException();
            if (trial < 20 && (orders & (1 << order)) == 0)
                continue;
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
