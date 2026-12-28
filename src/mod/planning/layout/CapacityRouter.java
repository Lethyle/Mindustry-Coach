/*
 * Reserve downstream capacity as each branch of the chosen packing is routed.
 *
 * Referenced by TransportOptimizer, CollectorNetworkSearch.
 * Uses LayoutGrid, LayoutResult, RouteQuality.
 */
package mod.planning.layout;

import java.util.*;

/**
 * Route the winning packing once. Each branch reserves capacity through its
 * entire suffix.
 */
final class CapacityRouter {
    private final LayoutGrid g;
    private final int[] next, prev, queue, dirs;
    private final float[] load;
    private final boolean[] blocked;
    private final Map<Integer, Float> merged = new HashMap<>();
    private final List<int[]> links = new ArrayList<>();

    private CapacityRouter(LayoutGrid grid) {
        g = grid;
        next = new int[g.size];
        prev = new int[g.size];
        queue = new int[g.size];
        dirs = new int[] { 1, g.width, -1, -g.width };
        load = new float[g.size];
        blocked = new boolean[g.size];
    }

    static void refine(LayoutGrid grid, LayoutResult layout) {
        if (grid.beltRate <= 0 || layout.placements.isEmpty())
            return;
        new CapacityRouter(grid).run(layout, 0);
    }

    static void compact(LayoutGrid grid, LayoutResult layout) {
        if (grid.beltRate <= 0 || layout.placements.isEmpty())
            return;
        for (int order = 1; order <= 4; order++)
            new CapacityRouter(grid).run(layout, order);
    }

    private boolean rebuild;
    private int turn;
    private boolean independent;

    static void collect(LayoutGrid g, LayoutResult r, int order, int turn) {
        CapacityRouter router = new CapacityRouter(g);
        router.rebuild = true;
        router.turn = turn;
        router.run(r, order);
    }

    private static void sortSources(LayoutGrid g, List<Integer> sources, int order) {
        if (order == 0)
            sources.sort(Comparator.comparingInt((Integer p) -> -g.score[p]).thenComparingInt(p -> p));
        else
            sources.sort(Comparator.comparingInt((Integer p) -> {
                int key = order <= 2 ? p : p % g.width * g.height + p / g.width;
                return order % 2 == 0 ? -key : key;
            }));
    }

    // Different sort keys can produce identical source sequences, especially
    // with one or two drills. Rebuilding then explores exactly the same paths.
    static int distinctOrders(LayoutGrid grid, LayoutResult layout) {
        var sources = new ArrayList<Integer>();
        for (int[] xy : layout.placements) {
            int p = (xy[1] + grid.offset - grid.bottom) * grid.width + xy[0] + grid.offset - grid.left;
            if (!grid.connected[p])
                sources.add(p);
        }
        int mask = 0;
        var seen = new HashSet<List<Integer>>();
        for (int order = 0; order < 5; order++) {
            sortSources(grid, sources, order);
            if (seen.add(new ArrayList<>(sources)))
                mask |= 1 << order;
        }
        return mask;
    }

    private void run(LayoutResult layout, int order) {
        var receivers = new ArrayList<int[]>();
        for (int[] link : layout.links)
            if (link[5] == 3) {
                receivers.add(link);
                blocked[(link[1] - g.bottom) * g.width + link[0] - g.left] = true;
            }
        var sources = new ArrayList<Integer>();
        for (int[] xy : layout.placements) {
            int p = (xy[1] + g.offset - g.bottom) * g.width + xy[0] + g.offset - g.left;
            for (int d : g.cells)
                blocked[p + d] = true;
            if (!g.connected[p])
                sources.add(p);
        }
        for (int[] link : layout.links)
            if (link[5] == 1) {
                int p = (link[1] - g.bottom) * g.width + link[0] - g.left;
                blocked[p] = true;
                links.add(link);
            }
        // Reserve producer output through bridge chains before adding nearby branches.
        Map<Integer, Float> feeds = new HashMap<>();
        if (rebuild) {
            Map<Integer, Integer> hops = new HashMap<>();
            for (int[] a : links)
                hops.put((a[1] - g.bottom) * g.width + a[0] - g.left, (a[3] - g.bottom) * g.width + a[2] - g.left);
            for (int p : sources)
                for (int i = 0; i < g.rim.length; i++) {
                    int q = p + g.rim[i];
                    if (!hops.containsKey(q))
                        continue;
                    int delta = hops.get(q) - q;
                    if (!RouteQuality.senderAccepts(g, delta, g.outward[i]))
                        continue;
                    int depth = 0;
                    while (hops.containsKey(q)) {
                        if (++depth > hops.size())
                            return;
                        q = hops.get(q);
                    }
                    feeds.merge(q, g.score[p] * g.unitRate, Float::sum);
                    break;
                }
        }
        float demand = 0;
        for (int p : sources)
            demand += g.unitRate * g.score[p];
        int exits = (int) Math.ceil((demand - .00001f) / g.beltRate);
        // Preserve the actual bridge pair. Route from the receiving side
        // before collecting the other producers onto the same trunk.
        for (int[] a : receivers) {
            independent = rebuild && exits-- > 0;
            int start = (a[3] - g.bottom) * g.width + a[2] - g.left;
            if (rebuild && a[2] == a[0] && a[3] == a[1]) {
                // A moved receiver has no assigned exit yet.
                boolean routed = false;
                for (int i = 0; i < 4; i++) {
                    int delta = dirs[(turn + i) % 4], q = start + delta;
                    if (blocked[q] || g.axis[q] != 0 || !g.free[q] || g.installedPath[q] || independent && next[q] != 0)
                        continue;
                    boolean incoming = false;
                    for (int[] s : links)
                        if (s[5] == 1 && s[2] == a[0] && s[3] == a[1]
                                && !RouteQuality.senderAccepts(g, (s[1] - a[1]) * g.width + s[0] - a[0], -delta))
                            incoming = true;
                    if (incoming || !route(q, feeds.getOrDefault(start, 0f), true))
                        continue;
                    a[2] = g.x(q);
                    a[3] = g.y(q);
                    links.add(a);
                    routed = true;
                    break;
                }
                if (!routed)
                    return;
                continue;
            }
            if (blocked[start] || independent && next[start] != 0 || g.axis[start] != 0
                    || (rebuild && !g.free[start] && g.residual[start] <= 0 && !g.destination[start])
                    || !route(start, feeds.getOrDefault((a[1] - g.bottom) * g.width + a[0] - g.left, 0f), true))
                return;
            links.add(a);
        }
        independent = false;
        sortSources(g, sources, order);
        for (int p : sources) {
            boolean direct = false;
            for (int i = 0; i < g.rim.length; i++) {
                int q = p + g.rim[i];
                if (g.destination[q] || blocked[q] && acceptsBridge(q, g.outward[i]))
                    direct = true;
            }
            if (!direct && !route(p, g.unitRate * g.score[p], false))
                return;
        }
        int loss = layout.bridgesOnOre;
        for (int p = 0; p < next.length; p++)
            if (next[p] != 0) {
                int q = next[p];
                if (g.protectedTiles[p])
                    loss++;
                links.add(
                        new int[] { g.x(p), g.y(p), g.x(q), g.y(q), g.destination[q] ? 1 : 0, g.junction[p] ? 2 : 0 });
            }
        if (loss > layout.sacrificed)
            return;
        if (order != 0 && !rebuild) {
            int change = 0;
            for (int[] link : links)
                change += link[4];
            for (int[] link : layout.links)
                change -= link[4];
            if (change > 0 || change == 0 && links.size() >= layout.links.size())
                return;
        }
        layout.links.clear();
        layout.links.addAll(links);
        layout.sacrificed = loss;
    }

    private boolean acceptsBridge(int p, int outward) {
        for (int[] a : links)
            if (a[0] == g.x(p) && a[1] == g.y(p) && a[5] == 1)
                return RouteQuality.senderAccepts(g, (a[3] - a[1]) * g.width + a[2] - a[0], outward);
        return false;
    }

    private boolean fits(int p, float rate) {
        while (next[p] != 0) {
            if (load[p] + rate > g.beltRate + 0.00001f)
                return false;
            p = next[p];
        }
        return g.destination[p] || g.residual[p] >= rate + merged.getOrDefault(g.suffix[p], 0f);
    }

    private boolean nearDestination(int p) {
        for (int d : dirs)
            if (g.receiver(p + d))
                return true;
        return false;
    }

    private boolean route(int origin, float rate, boolean single) {
        if (rate > g.beltRate + 0.00001f)
            return false;
        for (int pass = 0; pass < 2; pass++) {
            Arrays.fill(prev, -1);
            int tail = 0;
            if (single) {
                prev[origin] = 0;
                queue[tail++] = origin;
            } else
                for (int i = 0; i < g.rim.length; i++) {
                    int p = origin + g.rim[i];
                    if (blocked[p] || g.axis[p] != 0 || g.requiredTarget[p] == p - g.outward[i]
                            || next[p] == p - g.outward[i])
                        continue;
                    if (g.free[p] || g.residual[p] > 0) {
                        prev[p] = 0;
                        queue[tail++] = p;
                    }
                }
            for (int head = 0; head < tail; head++) {
                int p = queue[head];
                if (next[p] != 0 || g.destination[p] || g.residual[p] > 0) {
                    if (independent && next[p] != 0)
                        continue;
                    if (rebuild && prev[p] != 0 && next[p] == prev[p])
                        continue;
                    if (!fits(p, rate))
                        continue;
                    int end = p;
                    while (next[end] != 0) {
                        load[end] += rate;
                        end = next[end];
                    }
                    if (!g.destination[end])
                        merged.merge(g.suffix[end], rate, Float::sum);
                    while (prev[p] != 0) {
                        next[prev[p]] = p;
                        p = prev[p];
                        load[p] = rate;
                    }
                    return true;
                }
                if (pass == 0 && (g.protectedTiles[p] || rebuild && g.junction[p] && !g.existingJunctions.get(p)))
                    continue;
                for (int i = 0; i < 4; i++) {
                    int d = dirs[(turn + i) % 4];
                    if (rebuild && pass == 0 && !g.destination[p + d] && nearDestination(p))
                        continue;
                    int q = p + d;
                    if (g.axis[p] != 0 && p - prev[p] != d)
                        continue;
                    if (!g.allows(q, d) || g.axis[q] != 0 && next[q] != 0 && next[q] != q + d)
                        continue;
                    if (blocked[q] || prev[q] != -1 || g.requiredTarget[p] != 0 && g.requiredTarget[p] != q)
                        continue;
                    if (!g.free[q] && !g.destination[q] && g.residual[q] <= 0)
                        continue;
                    if (g.requiredTarget[q] == p || next[q] == p)
                        continue;
                    prev[q] = p;
                    queue[tail++] = q;
                }
            }
        }
        return false;
    }
}
