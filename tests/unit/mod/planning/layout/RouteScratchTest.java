/*
 * Verify rejected route trials leave no state behind.
 *
 * Referenced by the unit suite.
 * Uses RouteQuality and LayoutResult.
 */
package mod.planning.layout;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RouteScratchTest {
    @Test
    void failedTrialCannotBlockNextRoute() {
        var grid = new LayoutGrid(0, 0, 10, 10, 1, 0);
        grid.destination[45] = true;
        var quality = new RouteQuality(grid);
        var bad = new LayoutResult();
        bad.placements.add(new int[] { 3, 4 });
        bad.links.add(new int[] { 4, 4, 5, 4, 0, 0 });
        bad.links.add(new int[] { 4, 4, 5, 4, 0, 0 });
        assertFalse(quality.assess(bad));
        var good = new LayoutResult();
        good.links.add(new int[] { 3, 4, 4, 4, 0, 0 });
        good.links.add(new int[] { 4, 4, 5, 4, 0, 0 });
        assertTrue(quality.assess(good));
        assertTrue(quality.assess(good));
    }
}
