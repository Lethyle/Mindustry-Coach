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
        // Preserve the actual bridge pair. Route from the receiving side
        // before collecting the other producers onto the same trunk.
        for (int[] a : receivers) {
            int start = (a[3] - g.bottom) * g.width + a[2] - g.left;
            if (blocked[start] || g.axis[start] != 0 || !route(start, 0, true))
                return;
            links.add(a);
        }
        if (order == 0)
            sources.sort(Comparator.comparingInt((Integer p) -> -g.score[p]).thenComparingInt(p -> p));
        else
            sources.sort(Comparator.comparingInt((Integer p) -> {
                int key = order <= 2 ? p : p % g.width * g.height + p / g.width;
                return order % 2 == 0 ? -key : key;
            }));
        for (int p : sources) {
            boolean direct = false;
            for (int d : g.rim)
                if (g.destination[p + d] || blocked[p + d] && isBridge(p + d))
                    direct = true;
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
        if (order != 0) {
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

    private boolean isBridge(int p) {
        for (int[] a : links)
            if (a[0] == g.x(p) && a[1] == g.y(p) && a[5] == 1)
                return true;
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
                if (pass == 0 && g.protectedTiles[p])
                    continue;
                for (int d : dirs) {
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
