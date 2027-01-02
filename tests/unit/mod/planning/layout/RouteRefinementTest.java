/*
 * Verify route choices around existing lines, neighbors and drill pickups.
 *
 * Referenced by the unit suite.
 * Uses RouteCompaction, RouteCoordination and RouteQuality.
 */
package mod.planning.layout;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RouteRefinementTest {
    private final LayoutGrid g = new LayoutGrid(0, 0, 30, 30, 1, 0);
    private final LayoutResult plan = new LayoutResult();

    private int pos(int x, int y) {
        return x + y * g.width;
    }

    private void drill(int x, int y) {
        plan.placements.add(new int[] { x, y });
        g.score[pos(x, y)] = 1;
        g.unitRate = 1;
        g.beltRate = 5;
        plan.coverage++;
    }

    @Test
    void relocationRespectsFixedDrillsAndCancellation() {
        var grid = new LayoutGrid(0, 0, 20, 20, 2, 0);
        for (int y = 1; y < 19; y++)
            for (int x = 1; x < 19; x++)
                grid.free[y * grid.width + x] = true;
        grid.target[206] = grid.target[207] = true;
        grid.candidates.addAll(java.util.List.of(205, 206));
        grid.score[205] = 1;
        grid.score[206] = 2;
        grid.unitRate = .1f;
        grid.beltRate = 5;
        grid.destination[216] = true;
        grid.free[216] = false;
        var optimizer = new TransportOptimizer(grid);
        optimizer.best = new LayoutResult();
        optimizer.best.coverage = 1;
        optimizer.best.placements.add(new int[] { 5, 10 });
        grid.fixed.add(205);
        new DrillCoverageSearch(grid).relocate(optimizer);
        assertEquals(1, optimizer.best.coverage);
        grid.fixed.clear();
        grid.cancelled = () -> true;
        assertThrows(java.util.concurrent.CancellationException.class,
                () -> new DrillCoverageSearch(grid).relocate(optimizer));
        grid.cancelled = () -> false;
        new DrillCoverageSearch(grid).relocate(optimizer);
        assertEquals(2, optimizer.best.coverage);
        assertArrayEquals(new int[] { 6, 10 }, optimizer.best.placements.get(0));
    }

    private void corner(int sign) {
        drill(9, 10);
        drill(9, 10 + sign);
        plan.links.add(new int[] { 10, 10, 11, 10, 0, 0 });
        plan.links.add(new int[] { 11, 10, 11, 10 + sign, 0, 0 });
        plan.links.add(new int[] { 10, 10 + sign, 11, 10 + sign, 0, 0 });
        plan.links.add(new int[] { 11, 10 + sign, 12, 10 + sign, 1, 0 });
        g.destination[pos(12, 10 + sign)] = true;
        assertTrue(new RouteQuality(g).assess(plan));
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, -1 })
    void combinesBothPickupsWithoutAnExtraBelt(int sign) {
        corner(sign);
        RouteCompaction.foldCorners(g, plan);
        assertEquals(3, plan.links.size());
        assertArrayEquals(new int[] { 10, 10, 10, 10 + sign, 0, 0 }, plan.links.get(0));
        assertEquals(0, plan.overload);
        assertEquals(1, plan.ports);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void flattensAnOpenStairWithoutMovingIntoReservedSpace(boolean reserved) {
        drill(4, 10);
        int[][] points = { { 5, 10 }, { 6, 10 }, { 7, 10 }, { 8, 10 }, { 9, 10 }, { 9, 11 }, { 10, 11 }, { 10, 12 },
                { 10, 13 }, { 10, 14 } };
        for (int i = 1; i < points.length; i++) {
            int[] p = points[i - 1], q = points[i];
            plan.links.add(new int[] { p[0], p[1], q[0], q[1], i == points.length - 1 ? 1 : 0, 0 });
        }
        g.destination[pos(10, 14)] = true;
        g.free[pos(10, 10)] = true;
        if (reserved)
            g.production.set(pos(10, 10));
        assertTrue(new RouteQuality(g).assess(plan));
        float old = plan.penalty;
        RouteCompaction.compactRuns(g, plan);
        assertEquals(!reserved, plan.links.stream().anyMatch(a -> a[0] == 10 && a[1] == 10));
        assertTrue(new RouteQuality(g).assess(plan));
        assertEquals(!reserved, plan.penalty < old);
        assertEquals(0, plan.overload);
    }

    @Test
    void absorbsSidePickupEvenWhenApproachGainsABend() {
        corner(1);
        plan.placements.get(0)[0] = 8;
        g.score[pos(8, 10)] = 1;
        g.score[pos(9, 10)] = 0;
        plan.links.add(new int[] { 9, 10, 10, 10, 0, 0 });
        plan.links.set(3, new int[] { 11, 11, 11, 12, 1, 0 });
        g.destination[pos(12, 11)] = false;
        g.destination[pos(11, 12)] = true;
        assertTrue(new RouteQuality(g).assess(plan));
        RouteCompaction.foldCorners(g, plan);
        assertEquals(4, plan.links.size());
        assertTrue(plan.links.stream().noneMatch(a -> a[0] == 11 && a[1] == 10));
    }

    @Test
    void keepsTheOnlyOutletOfAnotherDrill() {
        corner(1);
        drill(11, 9);
        assertTrue(new RouteQuality(g).assess(plan));
        RouteCompaction.foldCorners(g, plan);
        assertEquals(4, plan.links.size());
    }

    @Test
    void respectsPinnedDirection() {
        corner(1);
        g.requiredTarget[pos(10, 10)] = pos(11, 10);
        RouteCompaction.foldCorners(g, plan);
        assertEquals(4, plan.links.size());
    }

    @Test
    void speculativeReservationDoesNotJustifyAnUnboundedBypass() {
        drill(9, 10);
        plan.links.add(new int[] { 10, 10, 11, 10, 1, 0 });
        g.destination[pos(11, 10)] = true;
        g.production.set(pos(10, 10));
        var bypass = new LayoutResult();
        bypass.coverage = plan.coverage;
        bypass.placements.addAll(plan.placements);
        for (int y = 11; y < 21; y++)
            bypass.links.add(new int[] { 9, y, 9, y + 1, y == 20 ? 1 : 0, 0 });
        g.destination[pos(9, 21)] = true;
        var quality = new RouteQuality(g);
        assertTrue(quality.assess(plan));
        assertTrue(quality.assess(bypass));
        assertSame(plan, RouteCoordination.fixedRows(g, plan, () -> bypass));
    }

    @Test
    void preservesHandoffWhenSpeculativeNeighborWouldRequireANewLine() {
        drill(9, 10);
        plan.links.add(new int[] { 10, 10, 11, 10, 0, 0 });
        g.residual[pos(11, 10)] = 2;
        g.production.set(pos(10, 10));
        var direct = new LayoutResult();
        direct.coverage = plan.coverage;
        direct.placements.addAll(plan.placements);
        for (int y = 10; y <= 12; y++)
            direct.links.add(new int[] { 9, y + 1, 9, y + 2, y == 12 ? 1 : 0, 0 });
        g.destination[pos(9, 14)] = true;
        var quality = new RouteQuality(g);
        assertTrue(quality.assess(plan));
        assertTrue(quality.assess(direct));
        assertSame(plan, RouteCoordination.fixedRows(g, plan, () -> direct));
        g.residual[pos(11, 10)] = 0;
        g.destination[pos(11, 10)] = true;
        assertTrue(quality.assess(plan));
        assertSame(direct, RouteCoordination.fixedRows(g, plan, () -> direct));
    }
}
