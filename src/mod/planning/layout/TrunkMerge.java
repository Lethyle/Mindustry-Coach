/*
 * Shorten parallel tails by redirecting a belt into a neighbouring trunk.
 *
 * Referenced by LayoutSearch.
 * Uses LayoutResult, LayoutGrid, RouteQuality.
 */
package mod.planning.layout;

import java.util.*;

/**
 * Shorten parallel tails by turning a planned belt into the neighboring stream.
 */
final class TrunkMerge {
    private final LayoutGrid g;
    private final RouteQuality quality;
    private final int[][] edges;
    private final int[] inputs, dirs, length, stack;
    private final boolean[] contact, occupied;

    private int pos(int x, int y) {
        return (y - g.bottom) * g.width + x - g.left;
    }

    private int target(int[] a) {
        return pos(a[2], a[3]);
    }

    TrunkMerge(LayoutGrid grid) {
        g = grid;
        quality = new RouteQuality(g);
        edges = new int[g.size][];
        inputs = new int[g.size];
        length = new int[g.size];
        stack = new int[g.size];
        occupied = new boolean[g.size];
        contact = new boolean[g.size];
        dirs = new int[] { 1, g.width, -1, -g.width };
    }

    // Memoize the removable suffix once per tile in the validated acyclic graph.
    private int removable(int q) {
        int top = 0;
        while (length[q] < 0 && edges[q] != null && inputs[q] == 1 && !contact[q] && !g.installedPath[q]
                && (edges[q][5] == 0 || edges[q][5] == 2)) {
            stack[top++] = q;
            q = target(edges[q]);
        }
        int n = Math.max(length[q], 0);
        while (top > 0)
            length[stack[--top]] = ++n;
        return n;
    }

    private boolean incomingSide(LayoutResult r, int p, int d) {
        for (int[] a : r.links) {
            if (a[5] != 1 || target(a) != p)
                continue;
            int delta = pos(a[0], a[1]) - p;
            if (Integer.signum(delta) * (Math.abs(delta) < g.width ? 1 : g.width) == d)
                return true;
        }
        return false;
    }

    LayoutResult reduce(LayoutResult r) {
        for (int[] a : r.placements) {
            int p = pos(a[0] + g.offset, a[1] + g.offset);
            for (int d : g.cells)
                occupied[p + d] = true;
            for (int d : g.rim)
                contact[p + d] = true;
        }
        while (true) {
            Arrays.fill(edges, null);
            Arrays.fill(inputs, 0);
            Arrays.fill(length, -1);
            for (int[] a : r.links) {
                edges[pos(a[0], a[1])] = a;
                inputs[target(a)]++;
            }
            List<int[]> choices = new ArrayList<>();
            for (int[] a : r.links) {
                int p = pos(a[0], a[1]);
                if ((a[5] != 0 && a[5] != 3) || g.installedPath[p] || g.requiredTarget[p] != 0 || g.axis[p] != 0)
                    continue;
                int len = removable(target(a));
                if (len == 0)
                    continue;
                for (int d : dirs) {
                    // A receiving bridge can dump sideways, except toward an incoming link.
                    if (a[5] == 3 && incomingSide(r, p, d))
                        continue;
                    // Stop at the first obstruction or when a cross-link would cost as much as the
                    // tail.
                    for (int step = 1; step <= (a[5] == 3 ? 1 : len); step++) {
                        int t = p + d * step;
                        if (edges[t] == null && g.residual[t] > 0 && g.installedPath[t]
                                && g.requiredTarget[t] != t - d) {
                            choices.add(new int[] { p, t, len, d, step });
                            break;
                        }
                        if (edges[t] != null) {
                            if (t != target(a) && edges[t][5] == 0 && target(edges[t]) != p && g.axis[t] == 0)
                                choices.add(new int[] { p, t, len, d, step });
                            break;
                        }
                        if (!g.free[t] || occupied[t] || g.destination[t] || g.installedPath[t]
                                || g.requiredTarget[t] != 0 || g.protectedTiles[t] || g.axis[t] != 0 || g.junction[t]
                                || g.isolation[t] != 0 || g.repair[t] != 0)
                            break;
                    }
                }
            }
            choices.sort(Comparator.comparingInt(a -> a[4] - a[2]));
            LayoutResult win = null;
            int trials = 0;
            for (int[] c : choices) {
                if (++trials > 48 || g.cancelled.getAsBoolean())
                    break;
                int p = c[0], t = c[1], q = target(edges[p]);
                BitSet drop = new BitSet();
                for (int i = 0; i < c[2] && q != t; i++) {
                    drop.set(q);
                    q = target(edges[q]);
                }
                if (drop.cardinality() < c[4])
                    continue;
                LayoutResult alt = new LayoutResult();
                alt.coverage = r.coverage;
                alt.placements.addAll(r.placements);
                alt.bridgeCount = r.bridgeCount;
                alt.bridgesOnOre = r.bridgesOnOre;
                alt.sacrificed = r.sacrificed;
                int first = p + c[3];
                for (int u = first; u != t; u += c[3])
                    alt.links.add(new int[] { g.x(u), g.y(u), g.x(u + c[3]), g.y(u + c[3]), 0, 0 });
                for (int[] a : r.links) {
                    int i = pos(a[0], a[1]);
                    if (drop.get(i)) {
                        if (g.protectedTiles[i])
                            alt.sacrificed--;
                        continue;
                    }
                    alt.links.add(i == p ? new int[] { a[0], a[1], g.x(first), g.y(first), 0, a[5] } : a.clone());
                }
                if (quality.assess(alt) && alt.overload <= r.overload + .00001f && alt.ports <= r.ports
                        && alt.links.size() < r.links.size() && (alt.ports < r.ports || alt.penalty < r.penalty)) {
                    win = alt;
                    break;
                }
            }
            if (win == null)
                return r;
            r = win;
            if (g.trace != null)
                g.trace.winner(r, "Shortcut");
        }
    }
}
