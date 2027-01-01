/*
 * Verify planner caption alignment as controls move and reach screen edges.
 *
 * Referenced by the unit test suite.
 * Uses PlannerTooltip geometry.
 */
package mod.ui;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class PlannerTooltipTest {
    @Test
    void followsControlCenterAtDifferentWidths() {
        for (float width : new float[] { 60, 170, 390 })
            for (float x : new float[] { 250, 463, 730 })
                assertEquals(x, PlannerTooltip.centered(x, width, 960) + width / 2);
    }

    @Test
    void staysInsideTheViewport() {
        assertEquals(0, PlannerTooltip.centered(10, 160, 960));
        assertEquals(800, PlannerTooltip.centered(940, 160, 960));
        assertEquals(0, PlannerTooltip.centered(50, 180, 100));
    }

    @Test
    void flipsAboveTheControlAtTheBottom() {
        assertEquals(56, PlannerTooltip.vertical(90, 60, 30, 4, 540));
        assertEquals(74, PlannerTooltip.vertical(10, 60, 30, 4, 540));
    }
}
