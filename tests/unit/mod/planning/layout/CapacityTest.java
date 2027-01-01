/*
 * Check delivery capacity under competing routes.
 *
 * Referenced by the JUnit regression suite.
 * Uses LayoutGrid, LayoutResult, CapacityRouter.
 */
package mod.planning.layout;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

    @ParameterizedTest(name = "{0} sources, {1} spare capacity, {2} new ports")
    @CsvSource({ "2,0,1", "3,0,2", "4,0,2", "2,2,0", "2,1,1", "1,0.5,1" })
    void respectsAvailablePortCapacity(int sources, float spare, int ports) {
        check(sources, spare, ports);
    }

    @Test
    void failedTrialsLeaveNoReservationsForLaterRoutes() {
        var grid = new LayoutGrid(0, 0, 15, 15, 1, 0);
        grid.beltRate = 2;
        grid.unitRate = 1;
        grid.score[5 * 15 + 2] = 1;
        var router = new CapacityRouter(grid);
        var failed = new LayoutResult();
        failed.placements.add(new int[] { 2, 5 });
        router.collect(failed, 1, 1);
        for (int i = 1; i < 14; i++)
            Arrays.fill(grid.free, i * 15 + 1, i * 15 + 14, true);
        grid.destination[7 * 15 + 12] = true;
        grid.free[7 * 15 + 12] = false;
        for (int turn = 0; turn < 4; turn++) {
            var fresh = new LayoutResult();
            var reused = new LayoutResult();
            fresh.placements.addAll(failed.placements);
            reused.placements.addAll(failed.placements);
            new CapacityRouter(grid).collect(fresh, turn, turn);
            router.collect(reused, turn, turn);
            org.junit.jupiter.api.Assertions.assertFalse(fresh.links.isEmpty());
            org.junit.jupiter.api.Assertions.assertEquals(Arrays.deepToString(fresh.links.toArray()),
                    Arrays.deepToString(reused.links.toArray()));
        }
    }

    @Test
    void repeatsTheSamePortLayout() {
        org.junit.jupiter.api.Assertions.assertEquals(check(4, 0, 2), check(4, 0, 2));
    }
}
