/*
 * Check world-coordinate membership for compact construction footprints.
 *
 * Referenced by the integration suite.
 * Uses MiningPlanAdapter and PlanStep.
 */
package mod.mining;

import java.util.*;
import mod.planning.PlanStep;
import static mindustry.content.Blocks.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class PlanFootprintTest extends mod.GameWorld {
    @Test
    void translationPreservesFootprintsAcrossRowsAndAnchorOffsets() {
        int width = 1024;
        assertFalse(MiningPlanAdapter.footprint(Collections.emptyList(), width).test(0));
        for (int y : new int[] { 0, 960 }) {
            var steps = Arrays.asList(new PlanStep(conveyor, width - 1, y + 5), new PlanStep(laserDrill, 5, y + 1),
                    new PlanStep(mechanicalDrill, 0, y));
            var planned = MiningPlanAdapter.footprint(steps, width);
            for (int row = y - 1; row <= y + 6; row++)
                for (int x = 0; x < width; x++) {
                    boolean expected = row == y + 5 && x == width - 1 || row >= y && row < y + 3 && x >= 4 && x <= 6
                            || row >= y && row < y + 2 && x < 2;
                    assertEquals(expected, planned.test(row * width + x));
                }
        }
    }
}
