/*
 * Exercise crossing and junction rules in synthetic layouts.
 *
 * Referenced by the JUnit regression suite.
 * Uses LayoutGrid, LayoutResult, LayoutSearch.
 */
package mod.planning.layout;

import org.junit.jupiter.api.Test;

/** Isolated routing regressions. Use the same classpath as CapacityTest. */
public final class CrossingTest {
    private static LayoutGrid corridor() {
        LayoutGrid g = new LayoutGrid(0, 0, 12, 3, 1, 0);
        for (int p = 13; p < 22; p++)
            g.free[p] = true;
        g.destination[22] = true;
        g.candidates.add(13);
        g.target[13] = true;
        g.score[13] = 1;
        g.beltRate = 5;
        g.unitRate = 1;
        g.localBridges = true;
        return g;
    }

    @Test
    void usesOnlyTheCorrectJunctionChannel() {
        LayoutGrid g = corridor();
        g.axis[18] = 1;
        g.junction[18] = true;
        LayoutResult r = new LayoutSearch(g).solve(1);
        if (r.coverage != 1 || r.links.stream().noneMatch(a -> a[0] == 6 && a[5] == 2))
            throw new AssertionError("junction missing");
        g.axis[18] = g.width;
        if (new LayoutSearch(g).solve(1).coverage != 0)
            throw new AssertionError("wrong junction channel");
    }

    @Test
    void marksBothBridgeEndpoints() {
        var g = corridor();
        g.free[18] = false;
        g.bridgeRange = 4;
        g.bridgeFree[17] = g.bridgeFree[19] = true;
        g.hasSpans = true;
        g.spans[17 * 4] = 19;
        g.spans[19 * 4 + 2] = 17;
        var r = new LayoutSearch(g).solve(1);
        if (r.coverage != 1 || r.bridgeCount != 2
                || r.links.stream().noneMatch(a -> a[0] == 5 && a[2] == 7 && a[5] == 1)
                || r.links.stream().noneMatch(a -> a[0] == 7 && a[5] == 3))
            throw new AssertionError("local bridge");
    }
}
