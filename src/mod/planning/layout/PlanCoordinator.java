/*
 * Compare independent approaches to shared core space.
 *
 * Referenced by LayoutSearch, RouteCoordination.
 * Uses LayoutResult, LayoutGrid, RouteCoordination.
 */
package mod.planning.layout;

import java.util.*;

/**
 * Compare independent core approaches without publishing dependencies between
 * plans.
 */
final class PlanCoordinator {
    private final LayoutGrid g;
    private final boolean[] avoid, occupied;
    private final int[] incoming, back;
    private final int[][] edges;
    private final LayoutResult plan;
    private final Set<Integer> shared = new HashSet<>();

    private int pos(int x, int y) {
        return (y - g.bottom) * g.width + x - g.left;
    }

    private int src(int[] a) {
        return pos(a[0], a[1]);
    }

    private int dst(int[] a) {
        return pos(a[2], a[3]);
    }

    private void mark(int x, int y) {
        if (x > g.left && x < g.left + g.width - 1 && y > g.bottom && y < g.bottom + g.height - 1)
            avoid[pos(x, y)] = true;
    }

    PlanCoordinator(LayoutGrid grid, LayoutResult r, LayoutGrid peer, LayoutResult other) {
        g = grid;
        plan = r;
        avoid = new boolean[g.size];
        occupied = new boolean[g.size];
        incoming = new int[g.size];
        back = new int[g.size];
        edges = new int[g.size][];
        for (int[] a : other.links) {
            mark(a[0], a[1]);
            int t = (a[3] - peer.bottom) * peer.width + a[2] - peer.left;
            if (peer.residual[t] > 0)
                shared.add(peer.suffix[t]);
            if (a[5] == 3)
                for (int d : new int[] { 1, -1 }) {
                    mark(a[0] + d, a[1]);
                    mark(a[0], a[1] + d);
                }
        }
        for (int[] a : other.placements) {
            int p = (a[1] + peer.offset - peer.bottom) * peer.width + a[0] + peer.offset - peer.left;
            for (int d : peer.cells)
                mark(peer.x(p + d), peer.y(p + d));
            for (int d : peer.rim)
                mark(peer.x(p + d), peer.y(p + d));
        }
        for (int i = 0; i < g.size; i++)
            if (g.residual[i] > 0 && shared.contains(g.suffix[i]))
                avoid[i] = true;
        for (int[] a : r.placements) {
            int p = pos(a[0] + g.offset, a[1] + g.offset);
            for (int d : g.cells)
                occupied[p + d] = true;
            for (int d : g.rim)
                incoming[p + d] += 2;
        }
        for (int[] a : r.links) {
            int p = src(a), q = dst(a);
            edges[p] = a;
            occupied[p] = true;
            incoming[q]++;
            back[q] = p;
        }
    }

    LayoutResult protectProduction() {
        return protect(this::reroute, true);
    }

    LayoutResult protectFixed(java.util.function.Supplier<LayoutResult> retry) {
        return protect(retry, false);
    }

    private LayoutResult protect(java.util.function.Supplier<LayoutResult> retry, boolean allowRebuild) {
        boolean blocked = conflicts(plan) > 0;
        LayoutResult best = retry.get();
        if (allowRebuild && best == null && blocked && g.fixed.isEmpty() && plan.streams > 1)
            best = rebuild();
        if (best == null || best.coverage < plan.coverage || best.overload > plan.overload + .00001f
                || worsensCrossings(best))
            return plan;
        return prefer(best, plan) ? best : plan;
    }

    private long conflicts(LayoutResult result) {
        long count = 0;
        for (int[] link : result.links) {
            int p = src(link);
            count += RouteCoordination.conflict(g, p);
        }
        return count;
    }

    private int adjacent(LayoutResult r) {
        int count = 0;
        for (int[] link : r.links) {
            if (link[5] != 0)
                continue;
            if (RouteCoordination.alongside(g, src(link), dst(link)))
                count++;
        }
        return count;
    }

    boolean conflict() {
        if (conflicts(plan) > 0)
            return true;
        for (int[] a : plan.links)
            if (avoid[src(a)] || !g.destination[dst(a)] && avoid[dst(a)])
                return true;
        return false;
    }

    // Only replace the terminal belt run. Preserve every producer contact, merge
    // and bridge.
    LayoutResult reroute() {

        LayoutResult best = null;
        for (int[] exit : plan.links) {
            if (exit[4] != 1)
                continue;
            BitSet tail = new BitSet();
            int p = src(exit), start = -1;
            while (p != 0 && edges[p] != null && edges[p][5] == 0 && !g.installedPath[p] && g.axis[p] == 0) {
                tail.set(p);
                start = p;
                if (incoming[p] != 1)
                    break;
                p = back[p];
            }
            if (start < 0 || avoid[start])
                continue;
            if (g.cancelled.getAsBoolean())
                throw new java.util.concurrent.CancellationException();
            boolean clear = true;
            for (int[] a : plan.links)
                if (!tail.get(src(a)) && (avoid[src(a)] || !g.destination[dst(a)] && avoid[dst(a)]))
                    clear = false;
            if (!clear)
                continue;
            // A new tail must not introduce a second outlet to a different producer.

            int dx = exit[2] - g.x(start), dy = exit[3] - g.y(start);
            int turn = Math.abs(dx) >= Math.abs(dy) ? (dx >= 0 ? 0 : 2) : (dy >= 0 ? 1 : 3);
            int[] prev = new int[g.size];
            java.util.function.IntPredicate legal = v -> !avoid[v] && (tail.get(v) || incoming[v] < 2 && !occupied[v])
                    && g.axis[v] == 0 && (g.requiredTarget[v] == 0 || g.destination[g.requiredTarget[v]]);
            int end = RouteCoordination.path(g, start, turn, prev, false, legal);
            if (end < 0)
                continue;
            LayoutResult alt = new LayoutResult();
            alt.coverage = plan.coverage;
            alt.placements.addAll(plan.placements);
            alt.bridgeCount = plan.bridgeCount;
            alt.sacrificed = plan.sacrificed;
            alt.bridgesOnOre = plan.bridgesOnOre;
            for (int[] a : plan.links)
                if (!tail.get(src(a)))
                    alt.links.add(a.clone());
            for (int v = end; v != start; v = prev[v]) {
                int u = prev[v];
                alt.links.add(new int[] { g.x(u), g.y(u), g.x(v), g.y(v), v == end ? 1 : 0, 0 });
            }
            if (new RouteQuality(g).assess(alt) && alt.overload <= .00001f && (best == null || prefer(alt, best)))
                best = alt;
        }
        return best;
    }

    private boolean prefer(LayoutResult candidate, LayoutResult current) {
        if (!g.production.isEmpty()) {
            int comparison = Long.compare(conflicts(candidate), conflicts(current));
            if (comparison != 0)
                return comparison < 0;
            int effort = 0;
            for (int[] link : candidate.links)
                effort += RouteCoordination.effort(g, src(link));
            for (int[] link : current.links)
                effort -= RouteCoordination.effort(g, src(link));
            if (effort != 0)
                return effort < 0;
            int diff = adjacent(candidate) - adjacent(current);
            if (diff != 0)
                return diff > 0;
        }
        return candidate.penalty < current.penalty;
    }

    // If the conflict is inside a collector, rebuild on a private masked grid.
    private LayoutResult rebuild() {
        LayoutGrid copy;
        try {
            copy = LayoutFixture
                    .read(new java.io.ByteArrayInputStream(new LayoutFixture(g, plan.coverage).encode())).grid;
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        copy.production.clear();
        copy.corridor.clear();
        copy.neighbor = null;
        copy.additionalNeighbors.clear();
        copy.cancelled = g.cancelled;
        for (int p = 0; p < g.size; p++)
            if ((avoid[p] || RouteCoordination.conflict(g, p) > 0) && !g.destination[p]) {
                copy.free[p] = copy.bridgeFree[p] = false;
                copy.residual[p] = 0;
            }
        // This repair accepts only the original footprint. Searching its subsets
        // wastes delivery solves and can discard a valid repair for a different pack.
        copy.candidates.clear();
        for (int[] a : plan.placements) {
            int p = pos(a[0] + g.offset, a[1] + g.offset);
            if (!copy.clear(p))
                return null;
            if (!copy.fixed.contains(p))
                copy.fixed.add(p);
        }
        int total = 0;
        for (boolean v : g.target)
            if (v)
                total++;
        LayoutResult r = new LayoutSearch(copy).solve(total);
        if (r.coverage != plan.coverage || r.placements.size() != plan.placements.size() || r.streams > plan.streams
                || r.links.isEmpty())
            return null;
        for (int[] a : r.links)
            if (avoid[src(a)] || !g.destination[dst(a)] && avoid[dst(a)])
                return null;
        return new RouteQuality(g).assess(r) && r.overload <= .00001f ? r : null;
    }

    private long firstTarget() {
        for (int p = 0; p < g.size; p++)
            if (g.target[p])
                return ((long) g.y(p) << 32) + (g.x(p) & 0xffffffffL);
        return Long.MAX_VALUE;
    }

    // A speculative neighbor does not justify both extra work and more
    // replacements of real belts. Keep this option for explicit joint planning.
    private long replacements(LayoutResult r) {
        return r.links.stream().filter(a -> a[5] == 2 && !g.existingJunctions.get(src(a))).count();
    }

    private boolean worsensCrossings(LayoutResult alt) {
        return alt != null && alt.penalty > plan.penalty && replacements(alt) > replacements(plan);
    }

    static LayoutResult coordinate(LayoutGrid g, LayoutResult a, LayoutGrid h, LayoutResult b) {
        if (a.links.isEmpty() || b.links.isEmpty())
            return a;
        var first = new PlanCoordinator(g, a, h, b);
        var second = new PlanCoordinator(h, b, g, a);
        if (!first.conflict() && !second.conflict())
            return a;
        LayoutResult x = first.reroute(), y = second.reroute();
        if (x == null && y == null) {
            x = first.rebuild();
            y = second.rebuild();
        }
        if (first.worsensCrossings(x))
            x = null;
        if (second.worsensCrossings(y))
            y = null;
        if (x == null) {
            if (y == null && g.trace != null)
                g.trace.winner(a, "No compatible reroute found");
            return a;
        }
        float dx = x.penalty - a.penalty;
        if (y != null) {
            float dy = y.penalty - b.penalty;
            if (dx > dy || dx == dy && first.firstTarget() > second.firstTarget())
                return a;
        }
        if (g.trace != null) {
            var quality = new RouteQuality(g);
            g.trace.begin(x, "Coordinated core approach");
            quality.assess(x);
            g.trace.assessed(x, true, true, quality, "Avoid neighboring operation");
            g.trace.winner(x, "Coordinated core approach");
        }
        return x;
    }
}
