/*
 * Generate and filter alternative layouts while retaining meaningful geometric differences.
 *
 * Referenced by MiningPlanner, MiningModules, RouteNeighbors.
 * Uses MiningLayout, LayoutGrid, LayoutFixture.
 */
package mod.mining;

import java.util.*;
import java.util.function.Function;
import mod.planning.layout.*;

final class MiningVariants {
    static final int LIMIT = 5;

    static void noBridges(LayoutGrid g) {
        g.bridgeRange = 0;
        g.localBridges = g.hasSpans = false;
        Arrays.fill(g.bridgeFree, false);
        Arrays.fill(g.spans, 0);
    }

    private static LayoutGrid variant(LayoutGrid site, byte[] baseline) throws java.io.IOException {
        LayoutGrid g = LayoutFixture.read(new java.io.ByteArrayInputStream(baseline)).grid;
        // Only this operation changes across variants of a single snapshot.
        g.neighbor = site.neighbor;
        g.additionalNeighbors.addAll(site.additionalNeighbors);
        g.cancelled = site.cancelled;
        return g;
    }

    static void collect(MiningLayout main, LayoutGrid site, Function<LayoutGrid, MiningLayout> solve) {
        List<MiningLayout> choices = new ArrayList<>();
        choices.add(main);
        try {
            byte[] baseline = new LayoutFixture(site, main.total).encodeLocal();
            for (int i = 0; i < 5 && choices.size() < LIMIT; i++) {
                if (site.cancelled.getAsBoolean())
                    throw new java.util.concurrent.CancellationException();
                LayoutGrid g = variant(site, baseline);
                String name;
                if (i == 0) {
                    if (site.requireBridge || main.bridgeCount == 0)
                        continue;
                    noBridges(g);
                    name = "No new bridges";
                } else if (i == 1) {
                    if (!site.hasResidual)
                        continue;
                    for (int p = 0; p < g.size; p++)
                        if (g.residual[p] > 0) {
                            g.free[p] = g.bridgeFree[p] = false;
                            g.residual[p] = 0;
                        }
                    g.hasResidual = false;
                    name = "Independent route";
                } else {
                    int[] d = main.drills.get((i - 2) * main.drills.size() / 3);
                    int p = (d[1] + g.offset - g.bottom) * g.width + d[0] + g.offset - g.left;
                    if (g.fixed.contains(p) || !g.candidates.remove(Integer.valueOf(p)))
                        continue;
                    name = "Alternate layout";
                }
                MiningLayout alt = solve.apply(g);
                if (alt.plan == null || alt.drills.isEmpty() || alt.links.isEmpty()
                        || (g.bridgeRange == 0 && alt.bridgeCount > 0))
                    continue;
                if (choices.stream().anyMatch(old -> similar(old, alt)))
                    continue;
                alt.strategy = name;
                choices.add(alt);
            }
        } catch (java.io.IOException error) {
            arc.util.Log.err(error);
        }
        choices.sort(Comparator.comparingDouble((MiningLayout m) -> m.overload > .00001f ? m.overload : 0)
                .thenComparingInt(m -> -m.coverage));
        if (choices.get(0) != main) {
            main.strategy = "Original layout";
            choices.get(0).strategy = "Highest coverage";
        }
        var options = Collections.unmodifiableList(choices);
        for (var choice : choices)
            choice.options = options;
    }

    // Explore a lane beside an installed straight run. Close the gap only in
    // this private trial. Never change belt direction, capacity or connectivity.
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

    // Change the collector or its approach while keeping every producer fixed.
    static MiningLayout routes(MiningLayout chosen, MiningLayout seed, LayoutGrid site,
            Function<LayoutGrid, MiningLayout> solve) {
        List<MiningLayout> choices = new ArrayList<>();
        if (seed != null && !seed.links.isEmpty())
            choices.add(seed);
        try {
            byte[] baseline = new LayoutFixture(site, chosen.total).encodeLocal();
            for (int i = -1; i < 10 && choices.size() < LIMIT; i++) {
                if (site.cancelled.getAsBoolean())
                    throw new java.util.concurrent.CancellationException();
                LayoutGrid g = variant(site, baseline);
                if (i == -1) {
                    if (!besideBelts(g))
                        continue;
                } else if (i == 1) {
                    if (site.requireBridge || g.bridgeRange == 0 || chosen.bridgeCount == 0)
                        continue;
                    noBridges(g);
                } else if (i > 1) {
                    if (chosen.links.isEmpty())
                        break;
                    int[] link = chosen.links.get((i - 2) * chosen.links.size() / 8);
                    int p = (link[1] - g.bottom) * g.width + link[0] - g.left;
                    if (p < 0 || p >= g.size || g.installedPath[p])
                        continue;
                    g.free[p] = g.bridgeFree[p] = false;
                }
                MiningLayout alt = solve.apply(g);
                if (alt.plan == null || alt.links.isEmpty() || alt.coverage != chosen.coverage || alt.overload > .00001f
                        || !sameDrills(chosen, alt) || choices.stream().anyMatch(old -> similar(old, alt)))
                    continue;
                choices.add(alt.transportPreview());
            }
        } catch (java.io.IOException error) {
            arc.util.Log.err(error);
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

    static boolean similar(MiningLayout a, MiningLayout b) {
        if (a.bridgeCount != b.bridgeCount || a.drills.size() != b.drills.size())
            return false;
        Set<String> used = new HashSet<>();
        for (int[] d : a.drills)
            used.add(Arrays.toString(d));
        for (int[] d : b.drills)
            if (!used.contains(Arrays.toString(d)))
                return false;
        for (int[] e : a.links)
            used.add(Arrays.toString(e));
        int changes = 0;
        for (int[] e : b.links)
            if (!used.contains(Arrays.toString(e)))
                changes++;
        return Math.max(changes, changes + a.links.size() - b.links.size()) < Math.max(3, a.links.size() / 10);
    }
}
