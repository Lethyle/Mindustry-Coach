/*
 * Check packing when exhaustive ore coverage is unavailable.
 *
 * Referenced by the JUnit regression suite.
 * Uses LayoutGrid, LayoutSearch, LayoutResult.
 */
package mod.planning.layout;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.Arrays;

/**
 * Exercise loss budgeting, split delivery, and dependencies on repaired belt
 * segments.
 */
public class PartialCoverTest {
    private LayoutGrid deposit() {
        LayoutGrid g = new LayoutGrid(0, 0, 14, 12, 1, 0);
        for (int y = 1; y < 11; y++)
            for (int x = 1; x < 13; x++)
                g.free[y * 14 + x] = true;
        for (int y : new int[] { 3, 8 }) {
            int p = y * 14 + 2;
            g.candidates.add(p);
            g.target[p] = true;
            g.score[p] = 1;
            g.destination[p + 9] = true;
            g.free[p + 9] = false;
        }
        g.target[20] = true; // no legal placement
        g.unitRate = 1;
        g.beltRate = 1;
        return g;
    }

    @Test
    void replaysPartialCoverageDeterministically() {
        var g = deposit();
        var search = new LayoutSearch(g);
        var r = search.solve(3);
        if (r.coverage != 2 || r.links.stream().filter(a -> a[4] == 1).count() != 2)
            throw new AssertionError("split");
        if (!Arrays.deepEquals(r.links.toArray(), search.solve(3).links.toArray()))
            throw new AssertionError("unstable");
    }

    @Test
    void packsBothSourcesOntoOneFasterBelt() {
        var g = deposit();
        g.beltRate = 2;
        var packed = new LayoutSearch(g).solve(3);
        if (packed.coverage != 2 || packed.ports != 1 || packed.overload > 0.00001f)
            throw new AssertionError("full belt");
    }

    @Test
    void continuesFromFixedDrill() {
        var g = deposit();
        g.fixed.add(g.candidates.remove(0));
        var continued = new LayoutSearch(g).solve(3);
        if (continued.coverage != 2 || continued.placements.size() != 2
                || continued.links.stream().filter(a -> a[4] == 1).count() != 2)
            throw new AssertionError("fixed partial");
    }

    @Test
    void includesRepairsOnlyOnce() {
        var g = deposit();
        g.fixed.add(g.candidates.remove(0));
        var repair = new LayoutResult();
        repair.links.add(new int[] { 1, 2, 2, 2, 0, 0 });
        g.repair[30] = 32;
        g.requiredTarget[32] = 33;
        g.requiredTarget[33] = 34;
        g.installedPath[34] = true;
        g.isolation[30] = 34;
        g.requiredTarget[34] = 35;
        SideFeedIsolation.includeRepairs(g, repair);
        SideFeedIsolation.includeRepairs(g, repair);
        if (repair.links.size() != 4 || repair.links.get(1)[0] != 4 || repair.links.get(2)[0] != 5
                || repair.links.get(3)[5] != 2)
            throw new AssertionError("gap");
    }

    @ParameterizedTest(name = "gap {0}")
    @ValueSource(ints = { 0, 1, 2, 3, 4 })
    void mergesParallelBranchesOnlyWhenClearAndWithinCapacity(int gap) {
        LayoutGrid g = new LayoutGrid(0, 0, 14, 12, 1, 0);
        g.unitRate = 1;
        g.beltRate = 2;
        LayoutResult r = new LayoutResult();
        for (int y : new int[] { 4, 5 + gap }) {
            g.score[y * 14 + 2] = 1;
            r.placements.add(new int[] { 2, y });
            for (int x = 3; x < 11; x++)
                r.links.add(new int[] { x, y, x + 1, y, x == 10 ? 1 : 0, 0 });
            g.destination[y * 14 + 11] = true;
        }
        if (!new RouteQuality(g).assess(r))
            throw new AssertionError("invalid fixture");
        for (int y = 5; y < 5 + gap; y++)
            g.free[y * 14 + 3] = true;
        LayoutResult merged = new TrunkMerge(g).reduce(r);
        if (merged.links.size() != 9 + gap || merged.ports != 1 || merged.overload > 0)
            throw new AssertionError("parallel belts");
        if (gap > 0) {
            g.free[5 * 14 + 3] = false;
            if (new TrunkMerge(g).reduce(r).ports != 2)
                throw new AssertionError("blocked gap");
            g.free[5 * 14 + 3] = true;
        }
        g.beltRate = 1;
        if (new TrunkMerge(g).reduce(r).ports != 2)
            throw new AssertionError("overloaded merge");
    }
}
