/*
 * Check parallel planning for repeatable results.
 *
 * Referenced by the JUnit regression suite.
 * Uses BuildPlan, MiningLayout, LayoutGrid.
 */
package mod.mining;

import mod.planning.BuildPlan;
import mod.planning.layout.*;
import java.util.List;

/** A full trunk has no spare capacity. Try a separate belt beside it. */
public class ParallelRouteTest {
    private static MiningLayout solve(LayoutGrid g) {
        var layout = new MiningLayout(new LayoutSearch(g).solve(1), null);
        layout.total = 1;
        layout.plan = new BuildPlan(List.of());
        return layout;
    }

    @org.junit.jupiter.api.Test
    void avoidsSaturatedLines() {
        var g = new LayoutGrid(0, 0, 45, 17, 1, 0);
        g.unitRate = .4f;
        g.beltRate = 5;
        for (int y = 1; y < 16; y++)
            for (int x = 1; x < 44; x++)
                g.free[45 * y + x] = true;
        for (int y = 7; y <= 9; y++)
            for (int x = 40; x <= 42; x++) {
                g.destination[45 * y + x] = true;
                g.free[45 * y + x] = false;
            }
        for (int x = 10; x < 40; x++) {
            int p = 45 * 8 + x;
            g.free[p] = false;
            g.installedPath[p] = true;
            g.requiredTarget[p] = p + 1;
        }
        int source = 45 * 11 + 4;
        g.fixed.add(source);
        g.target[source] = true;
        g.score[source] = 1;
        var original = solve(g);
        var routes = MiningVariants.routes(original, original.transportPreview(), g, ParallelRouteTest::solve);
        boolean parallel = false;
        for (var option : routes.options) {
            long length = option.links.stream().filter(a -> a[1] == 9 && a[0] >= 10 && a[0] < 40).count();
            if (option.links.stream().anyMatch(a -> g.installedPath[a[1] * 45 + a[0]]))
                throw new AssertionError("Used full line");
            System.out.println("Adjacent tiles " + length);
            parallel |= length >= 25;
        }
        if (!parallel || routes.options.size() < 2)
            throw new AssertionError("Missing parallel alternative");
    }
}
