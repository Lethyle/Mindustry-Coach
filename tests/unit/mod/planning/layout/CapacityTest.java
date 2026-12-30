/*
 * Check delivery capacity under competing routes.
 *
 * Referenced by the JUnit regression suite.
 * Uses LayoutGrid, LayoutResult, CapacityRouter.
 */
package mod.planning.layout;

import java.util.Arrays;

/** Exercise the final routing pass without starting a game. */
public final class CapacityTest {
    private static String check(int count, float spare, int expectedPorts) {
        LayoutGrid grid = new LayoutGrid(0, 0, 15, 15, 1, 0);
        grid.beltRate = 2;
        grid.unitRate = 1;
        for (int y = 1; y < 14; y++)
            for (int x = 1; x < 14; x++)
                grid.free[y * 15 + x] = true;
        grid.destination[7 * 15 + 12] = true;
        grid.free[7 * 15 + 12] = false;
        int merge = 5 * 15 + 5;
        grid.residual[merge] = spare;
        if (spare > 0)
            grid.free[merge] = false;
        LayoutResult layout = new LayoutResult();
        for (int i = 0; i < count; i++) {
            layout.placements.add(new int[] { 2, 5 + i });
            grid.score[(5 + i) * 15 + 2] = 1;
        }
        CapacityRouter.refine(grid, layout);
        long ports = layout.links.stream().filter(a -> a[4] == 1).count();
        if (layout.links.isEmpty() || ports != expectedPorts)
            throw new AssertionError(count + " sources, spare " + spare + ", ports " + ports);
        return Arrays.deepToString(layout.links.toArray());
    }

    @org.junit.jupiter.api.Test
    void respectsAvailablePortCapacity() {
        check(2, 0, 1);
        check(3, 0, 2);
        check(4, 0, 2);
        check(2, 2, 0);
        check(2, 1, 1);
        check(1, 0.5f, 1);
        if (!check(4, 0, 2).equals(check(4, 0, 2)))
            throw new AssertionError("unstable");
        System.out.println("Capacity tests passed");
    }
}
