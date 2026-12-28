/*
 * Compare compact collection, transport reuse and independent delivery lanes.
 *
 * Referenced by LayoutSearch, DrillCoverageSearch.
 * Uses LayoutResult, CollectionRoutes, DrillCoverageSearch.
 */
package mod.planning.layout;

import java.util.*;

/** Compare compact collection, reuse and independent capacity partitions. */
final class TransportOptimizer {
    private final LayoutGrid g;
    private final CollectionRoutes routes;
    private CollectionRoutes first;
    private boolean cached;
    private final RouteQuality quality;
    private final boolean[] reserved;
    private final int[] order;
    LayoutResult best;
    private LayoutResult runnerUp;
    int attempts;
    private int minimumLines;
    private float remainder;
    private boolean alternate;

    TransportOptimizer(LayoutGrid grid) {
        g = grid;
        routes = new CollectionRoutes(g);
        routes.jumpOccupied = g.localBridges;
        quality = new RouteQuality(g);
        reserved = new boolean[g.size];
        order = new int[g.candidates.size() + g.fixed.size()];
    }

    void evaluate(DrillCoverageSearch pack, int coverage) {
        cached = false;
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
        minimumLines = (int) Math.ceil((demand - .00001f) / g.beltRate);
        boolean split = minimumLines > 1;
        if (!split || g.hasResidual) {
            LayoutResult compact = copy(base);
            compact.sacrificed = g.size;
            if (g.trace != null)
                g.trace.begin(compact, "Capacity search");
            CapacityRouter.refine(g, compact);
            if (g.trace != null)
                g.trace.stage(compact, "Capacity routing");
            if (!compact.links.isEmpty()) {
                CapacityRouter.compact(g, compact);
                if (g.trace != null)
                    g.trace.stage(compact, "Compaction");
                consider(compact);
            } else if (g.trace != null)
                g.trace.discard(compact);
        }
        Arrays.sort(order, 0, n);
        if (!split) {
            if (g.hasResidual) {
                routes.reuseDemand = demand;
                partition(pack, base, n, n, false);
                routes.reuseDemand = 0;
            }
            partition(pack, base, n, n, false);
            // Equal-length paths may change drill contacts and capacity. Compete
            // against the original forest, preserving its feasible placement.
            if (n > 1 && best != null && best.coverage <= coverage && !g.hasResidual) {
                routes.preferRim = true;
                partition(pack, base, n, n, false);
                routes.preferRim = false;
            }
            if (g.hasResidual && (best == null || best.overload > .00001f || best.ports > 0)) {
                // Seed the search only from trunks with room for the whole group.
                // This leaves an independent corridor available around busy lines.
                routes.requiredCapacity = demand;
                routes.jumpOccupied = true;
                partition(pack, base, n, n, false);
                routes.jumpOccupied = g.localBridges;
                routes.requiredCapacity = 0;
            }
        }
        if (n > 1 && (split || best == null || best.overload > 0.00001f)) {
            partitions(pack, base, n, demand, split);
            if (split && (best == null || best.overload > 0.00001f || best.hasCrossing)) {
                // Keep the same placement budget when comparing the other sweep axis.
                int previous = attempts;
                columns(n);
                partitions(pack, base, n, demand, true);
                if (best != null && best.ports > minimumLines) {
                    alternate = true;
                    partitions(pack, base, n, demand, true);
                    alternate = false;
                }
                attempts = previous;
            }
        }
        if (split && g.hasResidual && (best == null || best.overload > .00001f)) {
            // Peel off the producers closest to an existing line before reserving the main
            // route.
            float spare = 0;
            for (float f : g.residual)
                spare = Math.max(spare, f);
            if (spare + .00001f >= demand - g.beltRate) {
                columns(n);
                for (int dir = 0; dir < 2; dir++) {
                    float part = 0;
                    for (int i = 0; i < n - 1; i++) {
                        part += g.score[order[dir == 0 ? i : n - 1 - i]] * g.unitRate;
                        if (part > spare + .00001f)
                            break;
                        if (demand - part > g.beltRate + .00001f)
                            continue;
                        routes.requiredCapacity = Math.min(g.beltRate, demand - part);
                        routes.reuseDemand = part;
                        build(pack, base, n, i + 1, dir != 0, false);
                        routes.reuseDemand = 0;
                        routes.requiredCapacity = 0;
                        if (best != null && best.overload <= .00001f)
                            return;
                    }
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

    private void partition(DrillCoverageSearch pack, LayoutResult base, int n, int cut, boolean reverse) {
        attempts++;
        if (routes.reuseDemand == 0 && cut < n && minimumLines > 1) {

            build(pack, base, n, cut, reverse, true);
            routes.singleExit = -1;
            // Avoid repeating the entire flood when the single-exit plan already fits.
            if (best != null && best.coverage >= base.coverage && best.overload <= .00001f
                    && best.ports <= minimumLines)
                return;
        }
        build(pack, base, n, cut, reverse, false);
    }

    private void build(DrillCoverageSearch pack, LayoutResult base, int n, int cut, boolean reverse,
            boolean consolidate) {
        Arrays.fill(reserved, false);
        LayoutResult r = copy(base);
        for (int start = 0; start < n;) {
            if (start > 0)
                routes.reuseDemand = 0;
            if (start > 0 && remainder > 0) {
                routes.singleExit = -1;
                routes.reuseDemand = remainder;
            } else if (consolidate) {
                routes.singleExit = routes.nearestExit(order[reverse ? n - 1 - start : start], pack.taken, reserved);
                if (alternate && routes.singleExit >= 0 && start == 0) {
                    int firstPort = routes.singleExit;
                    reserved[firstPort] = true;
                    routes.singleExit = routes.nearestExit(order[reverse ? n - 1 : 0], pack.taken, reserved);
                    reserved[firstPort] = false;
                }
                if (routes.singleExit < 0)
                    return;
            }
            CollectionRoutes tree = routes;
            // Cut positions change the collected producers, not the initial reverse paths.
            if (!routes.preferRim && start == 0 && !consolidate && routes.reuseDemand == 0
                    && routes.requiredCapacity == 0) {
                if (first == null) {
                    first = new CollectionRoutes(g);
                    first.jumpOccupied = g.localBridges;
                }
                tree = first;
                if (cached)
                    tree.clearBranches();
                else {
                    tree.collect(pack.taken, null, order, n);
                    cached = true;
                }
            } else
                tree.collect(pack.taken, reserved, order, n);
            float load = 0;
            int end = start;
            while (end < n && (start != 0 || end < cut)) {
                int p = order[reverse ? n - 1 - end : end];
                if (load + g.score[p] * g.unitRate > g.beltRate + .00001f)
                    break;
                if (!tree.attach(p, true))
                    return;
                load += g.score[p] * g.unitRate;
                end++;
            }
            if (end == start)
                return;
            tree.record(r);
            r.sacrificed += tree.sacrificed;
            for (int i = 0; i < g.size; i++)
                reserved[i] |= tree.used[i];
            start = end;
        }
        if (g.trace != null)
            g.trace.begin(r,
                    (consolidate ? "Single exit" : "Open exits") + " / cut " + cut + (reverse ? " reversed" : ""));
        if (g.hasResidual && r.bridgeCount > 0 && cut == n && g.unitRate * r.coverage <= g.beltRate) {
            LayoutResult local = copy(r);
            for (int[] a : r.links)
                local.links.add(a.clone());
            local.sacrificed = r.sacrificed;
            local.bridgeCount = r.bridgeCount;
            if (g.trace != null)
                g.trace.begin(local, "Refinement");
            CapacityRouter.compact(g, local);
            if (g.trace != null)
                g.trace.stage(local, "Compaction");
            if (local.links.size() < r.links.size())
                consider(local);
            else if (g.trace != null)
                g.trace.discard(local);
        }
        consider(r);
    }

    private void consider(LayoutResult r) {
        boolean valid = quality.assess(r);
        criterion = "First feasible";
        boolean wins = valid && (best == null || better(r, best));
        if (g.trace != null)
            g.trace.assessed(r, valid, wins, quality, criterion);
        if (!valid)
            return;
        // Transport variants often share one packing. Reserve the second refinement
        // for a different set of anchors, regardless of enumeration order.
        if (wins) {
            LayoutResult previous = best;
            best = r;
            if (previous != null && !sameFootprint(previous, r))
                runnerUp = previous;
        } else if ((runnerUp == null || better(r, runnerUp)) && !sameFootprint(r, best)) {
            runnerUp = r;
        }
    }

    private boolean sameFootprint(LayoutResult a, LayoutResult b) {
        if (a.placements.size() != b.placements.size())
            return false;
        // Most comparisons are variants of the very same ordered packing.
        if (a.placements.equals(b.placements))
            return true;
        for (int[] anchor : a.placements) {
            boolean found = false;
            for (int[] other : b.placements)
                if (anchor[0] == other[0] && anchor[1] == other[1]) {
                    found = true;
                    break;
                }
            if (!found)
                return false;
        }
        return true;
    }

    // One extra solve at most. Only reopen a close transport decision between
    // equally productive layouts. Three penalty units correspond to two bends.
    LayoutResult challenger() {
        if (runnerUp == null || best.links.isEmpty() || best.coverage != runnerUp.coverage
                || best.placements.size() != runnerUp.placements.size()
                || Math.abs(best.overload - runnerUp.overload) > .00001f || best.ports != runnerUp.ports
                || best.sacrificed != runnerUp.sacrificed || runnerUp.penalty > best.penalty + 3f)
            return null;
        return runnerUp;
    }

    private String criterion;

    private boolean compare(boolean result, String reason) {
        criterion = reason;
        return result;
    }

    boolean better(LayoutResult a, LayoutResult b) {
        if (g.requireBridge && a.coverage == b.coverage && (a.bridgeCount > 0) != (b.bridgeCount > 0)
                && a.overload <= .00001f && b.overload <= .00001f)
            return compare(a.bridgeCount > 0, "Bridge requested");
        float gain = (a.coverage - b.coverage) * g.unitRate - a.overload + b.overload;
        if (Math.abs(gain) > .00001f)
            return compare(gain > 0, "Net output");
        if (a.coverage != b.coverage)
            return compare(a.coverage > b.coverage, "Coverage");
        if (Math.abs(a.overload - b.overload) > .00001f)
            return compare(a.overload < b.overload, "Overload");
        if (a.ports != b.ports)
            return compare(a.ports < b.ports, "Inputs");
        if (a.sacrificed != b.sacrificed)
            return compare(a.sacrificed < b.sacrificed, "Protected tiles");
        if (a.placements.size() != b.placements.size() && Math.abs(a.penalty - b.penalty) < 20)
            return compare(a.placements.size() < b.placements.size(), "Producer count");
        return compare(a.penalty < b.penalty, "Route penalty");
    }

    private void columns(int n) {
        for (int i = 1; i < n; i++) {
            int p = order[i], j = i;
            while (j > 0 && order[j - 1] % g.width > p % g.width) {
                order[j] = order[j - 1];
                j--;
            }
            order[j] = p;
        }
    }

    private void partitions(DrillCoverageSearch pack, LayoutResult base, int n, float demand, boolean split) {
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
                if (g.hasResidual && full < n && demand - sum > 0) {
                    // Give the remainder a chance to join an installed delivery line.
                    remainder = demand - sum;
                    build(pack, base, n, full, reverse != 0, true);
                    routes.singleExit = -1;
                    routes.reuseDemand = 0;
                    remainder = 0;
                }
                if (full > cut + 1)
                    partition(pack, base, n, full, reverse != 0);
            }
        }
    }
}
