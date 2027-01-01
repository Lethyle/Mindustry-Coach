/*
 * Compare reused placement sequences with an independent traversal.
 *
 * Referenced by the unit suite.
 * Uses CoverageMemo, DrillCoverageSearch and LayoutGrid.
 */
package mod.planning.layout;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import mod.planning.PlanningActivity;

class CoverageMemoTest {
    private LayoutGrid grid() {
        var g = new LayoutGrid(3, 5, 14, 14, 2, 0);
        g.requireRoute = true;
        Arrays.fill(g.free, true);
        int target = 6 * g.width + 6;
        g.target[target] = true;
        g.candidates.addAll(List.of(target, target - 1, target - g.width, target - g.width - 1));
        return g;
    }

    private List<String> placements(LayoutGrid grid, boolean reuse) {
        var search = new DrillCoverageSearch(grid);
        var memo = new CoverageMemo(grid);
        var result = new ArrayList<String>();
        while (!search.finished) {
            if (reuse ? memo.next(search) : search.advance(2048))
                result.add(Arrays.toString(Arrays.copyOf(search.chosen, search.count)));
        }
        if (reuse)
            memo.save();
        return result;
    }

    @Test
    void transportChangeOutsideDrillAreaReusesTheExactOrderedSequence() {
        var g = grid();
        placements(g, true);
        g.free[2 * g.width + 2] = false;
        long before = PlanningActivity.current.reusedPlacements.sum();
        var fresh = placements(g, false);
        assertEquals(4, fresh.size());
        assertEquals(fresh, placements(g, true));
        assertEquals(before + fresh.size(), PlanningActivity.current.reusedPlacements.sum());
    }

    @Test
    void blockedDrillOutletsCannotReusePreviousPlacements() {
        var g = grid();
        placements(g, true);
        Arrays.fill(g.free, false);
        assertTrue(placements(g, false).isEmpty());
        assertTrue(placements(g, true).isEmpty());
    }
}
