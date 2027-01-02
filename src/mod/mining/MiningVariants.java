/*
 * Generate and filter alternative layouts while retaining meaningful geometric differences.
 *
 * Referenced by MiningPlanner, MiningModules, RouteNeighbors.
 * Uses MiningLayout, LayoutGrid.
 */
package mod.mining;

import java.util.*;
import java.util.function.*;
import mod.planning.layout.*;

final class MiningVariants {
    static final int LIMIT = 5;

    static void noBridges(LayoutGrid g) {
        g.bridgeRange = 0;
        g.localBridges = g.hasSpans = false;
        Arrays.fill(g.bridgeFree, false);
        Arrays.fill(g.spans, 0);
    }

    private static LayoutGrid variant(LayoutGrid site) {
        LayoutGrid g = site.copyForSearch();
        // Live editing also needs the selected block.
        g.belt = site.belt;
        g.neighbor = site.neighbor;
        g.additionalNeighbors.addAll(site.additionalNeighbors);
        g.cancelled = site.cancelled;
        return g;
    }

    static void collect(MiningLayout main, LayoutGrid site, List<LayoutResult> footprints,
            BiFunction<LayoutGrid, LayoutResult, MiningLayout> solve) {
        List<MiningLayout> choices = new ArrayList<>();
        main.arrangement = 0;
        choices.add(main);
        int index = 0;
        for (var footprint : footprints) {
            if (site.cancelled.getAsBoolean())
                throw new java.util.concurrent.CancellationException();
            var alternate = solve.apply(variant(site), footprint);
            alternate.arrangement = ++index;
            add(choices, alternate, "Drill arrangement");
        }
        if (!site.requireBridge && main.bridgeCount > 0) {
            var grid = variant(site);
            noBridges(grid);
            add(choices, solve.apply(grid, null), "No new bridges");
        }
        if (site.hasResidual) {
            var grid = variant(site);
            for (int p = 0; p < grid.size; p++)
                if (grid.residual[p] > 0) {
                    grid.free[p] = grid.bridgeFree[p] = false;
                    grid.residual[p] = 0;
                }
            grid.hasResidual = false;
            add(choices, solve.apply(grid, null), "Independent route");
        }
        choices.sort(Comparator.comparingDouble((MiningLayout m) -> m.overload > .00001f ? m.overload : 0)
                .thenComparingInt(m -> -m.coverage));
        var options = Collections.unmodifiableList(choices);
        for (var choice : choices)
            choice.options = options;
    }

    private static void add(List<MiningLayout> choices, MiningLayout option, String strategy) {
        if (option.plan == null || option.drills.isEmpty() || option.links.isEmpty())
            return;
        option.strategy = strategy;
        choices.add(option);
    }

    // Closing the gap in a trial leaves installed belt capacity and direction
    // unchanged.
    private static boolean besideBelts(LayoutGrid g) {
        BitSet gap = new BitSet();
        for (int p = 0; p < g.size; p++) {
            if (!g.installedPath[p] || g.requiredTarget[p] <= 0)
                continue;
            int d = g.requiredTarget[p] - p;
            if (Math.abs(d) != 1 && Math.abs(d) != g.width)
                continue;
            int next = p + d;
            if (!g.installedPath[next] || g.requiredTarget[next] != next + d)
                continue;
            int normal = Math.abs(d) == 1 ? g.width : 1;
            for (int side = -1; side <= 1; side += 2) {
                int step = normal * side;
                int lane = p + step;
                if (!g.free[lane] || g.installedPath[lane] || g.protectedTiles[lane])
                    continue;
                for (int k = 2; k <= 5; k++) {
                    int q = p + step * k;
                    if (q < 0 || q >= g.size || !g.free[q] || g.installedPath[q] || g.protectedTiles[q]
                            || g.destination[q] || g.junction[q])
                        break;
                    gap.set(q);
                }
            }
        }
        for (int p = gap.nextSetBit(0); p >= 0; p = gap.nextSetBit(p + 1))
            g.free[p] = g.bridgeFree[p] = false;
        return !gap.isEmpty();
    }

    static MiningLayout routes(MiningLayout chosen, MiningLayout seed, LayoutGrid site,
            Function<LayoutGrid, MiningLayout> solve) {
        List<MiningLayout> choices = new ArrayList<>();
        if (seed != null && !seed.links.isEmpty())
            choices.add(seed);
        for (int i = -1; i <= 1; i++) {
            if (site.cancelled.getAsBoolean())
                throw new java.util.concurrent.CancellationException();
            if (i == 1 && (site.requireBridge || site.bridgeRange == 0 || chosen.bridgeCount == 0))
                continue;

            LayoutGrid g = variant(site);
            if (i == -1) {
                if (!besideBelts(g))
                    continue;
            } else if (i == 1) {
                noBridges(g);
            }
            MiningLayout alt = solve.apply(g);
            if (alt.plan == null || alt.links.isEmpty() || alt.coverage != chosen.coverage || alt.overload > .00001f
                    || !sameDrills(chosen, alt))
                continue;
            choices.add(alt.transportPreview());
        }
        if (choices.isEmpty()) {
            var empty = chosen.transportPreview();
            empty.plan = null;
            empty.links.clear();
            empty.status = "No route for these drills";
            return empty;
        }
        for (var option : choices)
            option.options = Collections.unmodifiableList(choices);
        return choices.get(0);
    }

    static boolean sameDrills(MiningLayout a, MiningLayout b) {
        return a.drills.size() == b.drills.size()
                && a.drills.stream().allMatch(d -> b.drills.stream().anyMatch(other -> Arrays.equals(d, other)));
    }

    // Compare directed construction geometry. A different drill count alone does
    // not make two otherwise identical corridors useful alternatives.
    static boolean similar(MiningLayout a, MiningLayout b) {
        if (!Objects.equals(a.destination, b.destination) || !a.reserved.equals(b.reserved)
                || !a.devices.equals(b.devices) || !a.filters.equals(b.filters))
            return false;
        int links = Math.max(a.links.size(), b.links.size());
        int drills = Math.max(a.drills.size(), b.drills.size());
        return changes(a.links, b.links) < Math.max(3, links / 10) && changes(a.drills, b.drills) <= drills / 8;
    }

    private static int changes(List<int[]> a, List<int[]> b) {
        Set<Long> keys = new HashSet<>();
        for (int[] row : a)
            keys.add(key(row));
        int common = 0;
        for (int[] row : b)
            if (keys.remove(key(row)))
                common++;
        return Math.max(a.size(), b.size()) - common;
    }

    private static long key(int[] row) {
        int start = arc.math.geom.Point2.pack(row[0], row[1]);
        int end = row.length < 4 ? 0 : arc.math.geom.Point2.pack(row[2], row[3]);
        return ((long) start << 32) | (end & 0xffffffffL);
    }
}
