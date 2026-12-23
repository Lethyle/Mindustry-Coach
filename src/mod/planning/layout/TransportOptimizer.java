package mod.planning.layout;

import java.util.*;

/** Compare compact collection, reuse and independent capacity partitions. */
final class TransportOptimizer {
    private final LayoutGrid g;
    private final CollectionRoutes routes;
    private final RouteQuality quality;
    private final boolean[] reserved;
    private final int[] order;
    LayoutResult best;
    int attempts;

    TransportOptimizer(LayoutGrid grid) {
        g = grid;
        routes = new CollectionRoutes(g);
        routes.jumpOccupied = g.localBridges;
        quality = new RouteQuality(g);
        reserved = new boolean[g.size];
        order = new int[g.candidates.size() + g.fixed.size()];
    }

    void evaluate(CoverageSearch pack, int coverage) {
        int n = 0;
        LayoutResult base = new LayoutResult();
        base.coverage = coverage;
        for (int i = 0; i < pack.count; i++) {
            int p = pack.chosen[i];
            base.placements.add(new int[] { g.anchorX(p), g.anchorY(p) });
            if (!g.connected[p])
                order[n++] = p;
        }
        if (n == 0) {
            best = base;
            return;
        }
        float demand = 0;
        for (int i = 0; i < n; i++)
            demand += g.unitRate * g.score[order[i]];
        boolean split = demand > g.beltRate + .00001f;
        if (!split || g.hasResidual) {
            LayoutResult compact = copy(base);
            compact.sacrificed = g.size;
            CapacityRouter.refine(g, compact);
            if (!compact.links.isEmpty()) {
                CapacityRouter.compact(g, compact);
                consider(compact);
            }
        }
        Arrays.sort(order, 0, n);
        if (!split) {
            if (g.hasResidual) {
                routes.reuseDemand = demand;
                partition(pack, base, n, n, false);
                routes.reuseDemand = 0;
            }
            partition(pack, base, n, n, false);
        }
        if (n > 1 && (split || best == null || demand > .9f * g.beltRate)) {
            for (int reverse = 0; reverse < 2; reverse++) {
                float sum = 0;
                int cut = 0;
                while (cut < n) {
                    int p = order[reverse == 0 ? cut : n - 1 - cut];
                    float add = g.score[p] * g.unitRate;
                    if (cut > 0 && sum + add > Math.min(g.beltRate, demand / 2) + .00001f)
                        break;
                    sum += add;
                    cut++;
                }
                partition(pack, base, n, cut, reverse != 0);
                // Shift the boundary by one source either way. A single
                // producer with only one legal outlet can pin an entire branch.
                if (cut > 1)
                    partition(pack, base, n, cut - 1, reverse != 0);
                if (cut + 1 < n)
                    partition(pack, base, n, cut + 1, reverse != 0);
                if (!split && n > 4) {
                    int wide = 3 * n / 4;
                    partition(pack, base, n, wide, reverse != 0);
                    partition(pack, base, n, wide - 1, reverse != 0);
                }
                if (split) {
                    int full = cut;
                    while (full < n) {
                        float load = g.score[order[reverse == 0 ? full : n - 1 - full]] * g.unitRate;
                        if (sum + load > g.beltRate + .00001f)
                            break;
                        sum += load;
                        full++;
                    }
                    if (full > cut + 1)
                        partition(pack, base, n, full, reverse != 0);
                }
            }
        }
    }

    private LayoutResult copy(LayoutResult base) {
        LayoutResult r = new LayoutResult();
        r.placements.addAll(base.placements);
        r.coverage = base.coverage;
        return r;
    }

    private void partition(CoverageSearch pack, LayoutResult base, int n, int cut, boolean reverse) {
        attempts++;
        Arrays.fill(reserved, false);
        LayoutResult r = copy(base);
        for (int start = 0; start < n;) {
            routes.connect(pack.taken, reserved, 1, false);
            float load = 0;
            int end = start;
            while (end < n && (start != 0 || end < cut)) {
                int p = order[reverse ? n - 1 - end : end];
                if (load + g.score[p] * g.unitRate > g.beltRate + .00001f)
                    break;
                if (!routes.attach(p, true))
                    return;
                load += g.score[p] * g.unitRate;
                end++;
            }
            if (end == start)
                return;
            routes.record(r);
            r.sacrificed += routes.sacrificed;
            for (int i = 0; i < g.size; i++)
                reserved[i] |= routes.used[i];
            start = end;
        }
        if (g.hasResidual && r.bridgeCount > 0 && cut == n && g.unitRate * r.coverage <= g.beltRate) {
            LayoutResult local = copy(r);
            for (int[] a : r.links)
                local.links.add(a.clone());
            local.sacrificed = r.sacrificed;
            local.bridgeCount = r.bridgeCount;
            CapacityRouter.compact(g, local);
            if (local.links.size() < r.links.size())
                consider(local);
        }
        consider(r);
    }

    private void consider(LayoutResult r) {
        if (!quality.assess(r))
            return;
        if (best == null || better(r, best))
            best = r;
    }

    private boolean better(LayoutResult a, LayoutResult b) {
        if (a.coverage != b.coverage)
            return a.coverage > b.coverage;
        if (a.sacrificed != b.sacrificed)
            return a.sacrificed < b.sacrificed;
        if (a.placements.size() != b.placements.size() && Math.abs(a.penalty - b.penalty) < 20)
            return a.placements.size() < b.placements.size();
        return a.penalty < b.penalty;
    }
}
