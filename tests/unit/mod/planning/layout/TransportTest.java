/*
 * Replay transport decisions against layout fixtures.
 *
 * Referenced by the JUnit regression suite.
 * Uses LayoutGrid, LayoutSearch, RouteQuality.
 */
package mod.planning.layout;

import org.junit.jupiter.api.Test;
import java.util.Arrays;

/**
 * Exercise the actual production solver against a weakly loaded trunk and
 * changed obstacles.
 */
public class TransportTest {
    private static LayoutGrid grid() {
        var g = new LayoutGrid(0, 0, 45, 17, 1, 0);
        g.unitRate = .4f;
        g.beltRate = 5;
        for (int y = 1; y < 16; y++)
            for (int x = 1; x < 44; x++)
                g.free[45 * y + x] = true;
        int core = 45 * 8 + 42;
        g.destination[core] = true;
        g.free[core] = false;
        for (int x = 10; x < 42; x++) {
            int p = 45 * 8 + x;
            g.residual[p] = 4.6f;
            g.suffix[p] = core - 1;
            g.installedPath[p] = true;
            g.requiredTarget[p] = p + 1;
        }
        for (int y : new int[] { 7, 10 }) {
            int p = 45 * y + 4;
            g.candidates.add(p);
            g.target[p] = true;
            g.score[p] = 1;
        }
        return g;
    }

    @Test
    void mergesOnlyWithinSpareCapacity() {
        for (float spare : new float[] { .8f, .39f }) {
            var busy = grid();
            for (int i = 0; i < busy.size; i++)
                if (busy.installedPath[i])
                    busy.residual[i] = spare;
            var plan = new LayoutSearch(busy).solve(2);
            if (plan.coverage != 2 || plan.overload > .00001f || (spare < .4f) == (plan.ports == 0))
                throw new AssertionError("Unexpected merge at spare " + spare + " ports " + plan.ports);
        }
    }

    @Test
    void openBeltsNeedNoDecorativeBridge() {
        var span = grid();
        Arrays.fill(span.installedPath, false);
        Arrays.fill(span.requiredTarget, 0);
        Arrays.fill(span.residual, 0);
        span.requireBridge = true;
        span.bridgeRange = 4;
        System.arraycopy(span.free, 0, span.bridgeFree, 0, span.size);
        var bridged = new LayoutSearch(span).solve(2);
        if (bridged.coverage != 2 || bridged.bridgeCount != 0 || !new RouteQuality(span).assess(bridged))
            throw new AssertionError("Decorative span on an open belt");
        Arrays.fill(span.bridgeFree, false);
        if (new LayoutSearch(span).solve(2).coverage != 2)
            throw new AssertionError("Missing plain fallback");
        span.requireBridge = false;
        span.bridgeRange = 0;
        var plain = new LayoutSearch(span).solve(2);
        if (plain.coverage != 2 || plain.bridgeCount != 0)
            throw new AssertionError("Bridge disabled");
    }

    @Test
    void removesDoglegAfterBridgeReceiver() {
        var bend = new LayoutResult();
        bend.links.addAll(Arrays.asList(new int[][] { { 40, 5, 40, 8, 0, 1 }, { 40, 8, 40, 9, 0, 3 },
                { 40, 9, 41, 9, 0, 0 }, { 41, 9, 41, 8, 0, 0 }, { 41, 8, 42, 8, 1, 0 } }));
        var empty = new LayoutGrid(0, 0, 45, 17, 1, 0);
        empty.destination[8 * 45 + 42] = true;
        empty.beltRate = 5;
        if (!new RouteQuality(empty).assess(bend))
            throw new AssertionError("invalid bend fixture");
        var shorter = new TrunkMerge(empty).reduce(bend);
        if (shorter.links.size() != 3 || !Arrays.equals(shorter.links.get(1), new int[] { 40, 8, 41, 8, 0, 3 }))
            throw new AssertionError("bridge receiver dogleg");
    }

    @Test
    void restoresRouteAfterObstacleRemoval() {
        var g = grid();
        var search = new LayoutSearch(g);
        var a = search.solve(2);
        if (a.coverage != 2 || a.links.size() > 13 || a.links.stream().anyMatch(x -> x[4] != 0))
            throw new AssertionError("parallel trunk");
        var first = a.links.get(0);
        int p = first[0] + 45 * first[1];
        g.free[p] = false;
        var detour = search.solve(2);
        g.free[p] = true;
        var restored = search.solve(2);
        if (Arrays.deepEquals(a.links.toArray(), detour.links.toArray())
                || !Arrays.deepEquals(a.links.toArray(), restored.links.toArray()))
            throw new AssertionError("round trip");
    }

    @Test
    void resumedSearchMatchesSinglePass() {
        var g = grid();
        var slow = new DrillCoverageSearch(g);
        var fast = new DrillCoverageSearch(g);
        while (!slow.finished && !slow.advance(1)) {
        }
        if (slow.finished || !fast.advance(1000) || !Arrays.equals(fast.chosen, slow.chosen))
            throw new AssertionError("resume");
    }

    @Test
    void honorsCancellation() {
        var g = grid();
        var search = new LayoutSearch(g);
        search.solve(2);
        g.cancelled = () -> true;
        try {
            search.solve(2);
            throw new AssertionError("cancel");
        } catch (java.util.concurrent.CancellationException expected) {
        }
    }
}
