package mod.planning.layout;

import java.util.*;

/**
 * Worker-side flow estimate. The grid contains game-thread placement and
 * capacity facts. Use mean production over all eligible contacts, independent
 * of construction order.
 */
final class RouteQuality {
    private final LayoutGrid g;
    private final int[] next, kind, inputs, queue, side;
    private final float[] rate;
    private final boolean[] occupied;

    RouteQuality(LayoutGrid grid) {
        g = grid;
        next = new int[g.size];
        kind = new int[g.size];
        inputs = new int[g.size];
        side = new int[g.size];
        rate = new float[g.size];
        queue = new int[g.size];
        occupied = new boolean[g.size];
    }

    private int pos(int x, int y) {
        return (y - g.bottom) * g.width + x - g.left;
    }

    private int direction(int delta) {
        return Integer.signum(delta) * (Math.abs(delta) < g.width ? 1 : g.width);
    }

    private boolean contact(int q, int outward) {
        return next[q] == 0 && g.residual[q] > 0 && g.requiredTarget[q] != q - outward
                || next[q] != 0 && kind[q] != 2 && kind[q] != 3 && direction(next[q] - q) != -outward;
    }

    // A receiving endpoint only accepts its linked sender. Redirect a blocked
    // branch to a nearby legal collector before giving up on the packing.
    private boolean repair(LayoutResult r, int[] a, int p) {
        int[] dirs = { 1, g.width, -1, -g.width };
        for (int d : dirs) {
            int t = p + d;
            if (next[t] != 0 && kind[t] == 0 && next[t] != p && kind[p] == 0) {
                next[p] = t;
                a[2] = g.x(t);
                a[3] = g.y(t);
                return true;
            }
        }
        for (int d : dirs) {
            int t = p + d;
            if (!g.free[t] || occupied[t] || next[t] != 0 || g.axis[t] != 0 || g.installedPath[t]
                    || g.protectedTiles[t])
                continue;
            for (int e : dirs) {
                int u = t + e;
                if (u == p || next[u] == 0 || kind[u] != 0 || next[u] == p || next[u] == t)
                    continue;
                next[p] = t;
                a[2] = g.x(t);
                a[3] = g.y(t);
                next[t] = u;
                kind[t] = 0;
                r.links.add(new int[] { g.x(t), g.y(t), g.x(u), g.y(u), 0, 0 });
                return true;
            }
        }
        return false;
    }

    boolean assess(LayoutResult r) {
        Arrays.fill(next, 0);
        Arrays.fill(kind, 0);
        Arrays.fill(rate, 0);
        Arrays.fill(inputs, 0);
        Arrays.fill(side, 0);
        Arrays.fill(occupied, false);
        for (int[] a : r.placements) {
            int p = pos(a[0] + g.offset, a[1] + g.offset);
            for (int d : g.cells)
                occupied[p + d] = true;
        }
        for (int[] a : r.links) {
            int p = pos(a[0], a[1]), q = pos(a[2], a[3]);
            if (occupied[p] || next[p] != 0 || occupied[q] || p == q)
                return false;
            next[p] = q;
            kind[p] = a[5];
        }
        int ports = 0, bends = 0, built = 0;
        for (int i = 0; i < r.links.size(); i++) {
            int[] a = r.links.get(i);
            int p = pos(a[0], a[1]), q = next[p];
            if (kind[p] == 1) {
                if (kind[q] != 3 && kind[q] != 1)
                    return false;
            } else if (kind[q] == 3 || kind[q] == 1 && direction(next[q] - q) == p - q) {
                if (kind[p] != 0 || g.installedPath[p] || !repair(r, a, p))
                    return false;
            }
        }
        for (int[] a : r.links) {
            int p = pos(a[0], a[1]), q = next[p];
            if (!g.installedPath[p] || g.requiredTarget[p] != q || kind[p] == 2)
                built++;
            if (g.destination[q])
                ports++;
            else if (next[q] == 0 && g.residual[q] <= 0)
                return false;
            if (next[q] != 0) {
                inputs[q]++;
                if (kind[p] != 1 && direction(next[q] - q) != q - p) {
                    if (kind[q] == 2 || next[q] == p)
                        return false;
                    side[q]++;
                    bends++;
                }
            }
        }
        Map<Integer, Float> reused = new HashMap<>();
        for (int[] a : r.placements) {
            int p = pos(a[0] + g.offset, a[1] + g.offset);
            if (g.connected[p])
                continue;
            int count = 0;
            for (int i = 0; i < g.rim.length; i++) {
                int q = p + g.rim[i];
                if (g.destination[q] || contact(q, g.outward[i]))
                    count++;
            }
            if (count == 0)
                return false;
            for (int i = 0; i < g.rim.length; i++) {
                int q = p + g.rim[i];
                if (!contact(q, g.outward[i]))
                    continue;
                float portion = g.unitRate * g.score[p] / count;
                if (next[q] == 0) {
                    if (reused.merge(g.suffix[q], portion, Float::sum) > g.residual[q] + .00001f)
                        return false;
                    continue;
                }
                rate[q] += portion;
                if (next[q] - q != g.outward[i])
                    side[q]++;
            }
        }
        int head = 0, tail = 0;
        for (int[] a : r.links) {
            int p = pos(a[0], a[1]);
            if (inputs[p] == 0)
                queue[tail++] = p;
        }
        float overload = 0, compression = 0, peakMerge = 0;
        while (head < tail) {
            int p = queue[head++], q = next[p];
            float cap = g.residual[p] > 0 ? g.residual[p] : g.beltRate;
            float flow = Math.min(rate[p], cap);
            overload += rate[p] - flow;
            // Side entry requires more free space than rear entry. Treat
            // contention as a ranking signal, never reserve belt capacity.
            if (kind[p] == 0 && side[p] > 0 && rate[p] > 0 && cap > 0) {
                float utilization = flow / cap;
                peakMerge = Math.max(peakMerge, utilization);
                compression += side[p] * utilization * utilization * utilization;
                if (utilization > .9f)
                    compression += 600 * (utilization - .9f);
            }
            if (next[q] != 0) {
                rate[q] += flow;
                if (--inputs[q] == 0)
                    queue[tail++] = q;
            } else if (!g.destination[q]) {
                float total = reused.merge(g.suffix[q], flow, Float::sum);
                overload += Math.min(flow, Math.max(0, total - g.residual[q]));
            }
        }
        if (tail != r.links.size())
            return false;
        r.penalty = Math.max(0, peakMerge - .8f) * 1700 + overload * 10000 + compression * 4 + ports * 12 + built
                + r.bridgeCount * 3 + bends * .25f;
        return true;
    }
}
