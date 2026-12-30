/*
 * Validate collector connectivity against grid constraints.
 *
 * Referenced by the JUnit regression suite.
 * Uses LayoutGrid, LayoutResult, ProductionGraph.
 */
package mod.planning.layout;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import java.util.*;

public class CollectorRoutingTest {
    private final LayoutResult plan = new LayoutResult();
    private ProductionGraph graph;
    private final LayoutGrid g = new LayoutGrid(0, 0, 30, 30, 1, 0);

    @BeforeEach
    void parallelCollectors() {
        g.beltRate = 5;
        g.unitRate = 3;
        for (int y = 1; y < 29; y++)
            for (int x = 1; x < 29; x++)
                g.free[y * g.width + x] = true;
        for (int y : new int[] { 10, 15 }) {
            g.score[9 + y * g.width] = 1;
            plan.placements.add(new int[] { 9, y });
            g.destination[25 + y * g.width] = true;
            for (int x = 10; x < 25; x++)
                plan.links.add(new int[] { x, y, x + 1, y, x == 24 ? 1 : 0, 0 });
        }
        graph = ProductionGraph.analyze(g, plan, 1);
    }

    @Test
    void reportsOverloadWhenCombiningPorts() {
        assert graph.outputs.size() == 2;
        assert CollectorRouting.route(g, graph, 0, -1, false) == null;
        var reduced = CollectorRouting.route(g, graph, 1, -1, false);
        assert reduced != null && Math.abs(reduced.overload - 1) < .001;
    }

    @Test
    void routesEachDirectionDeterministically() {
        for (int dir = 0; dir < 4; dir++) {
            var a = CollectorRouting.route(g, graph, 2, dir, false);
            var b = CollectorRouting.route(g, graph, 2, dir, false);
            assert a != null : dir;
            assert Arrays.deepEquals(a.links.toArray(), b.links.toArray());
            assert Arrays.deepEquals(a.placements.toArray(), plan.placements.toArray());
            var ports = ProductionGraph.analyze(g, a, 1).outputs;
            assert ports.size() == 2;
            for (var o : ports) {
                if (dir == 1 || dir == 3)
                    assert o.exit.y == (dir == 1 ? 16 : 9) : "Turn on wrong side";
                else
                    assert o.exit.x == (dir == 0 ? 10 : 8) : "Turn on wrong side";
                assert o.exit.tx - o.exit.x + 30 * (o.exit.ty - o.exit.y) == new int[] { 1, 30, -1, -30 }[dir];
            }
        }
    }

    @Test
    void rejectsBlockedCollectionSide() {
        // The entire southern edge is walled. Turning south in free space
        // farther north cannot satisfy the requested collection direction.
        for (int x = 1; x < 29; x++)
            g.free[x + 9 * g.width] = false;
        assert CollectorRouting.route(g, graph, 2, 3, false) == null;
    }

    @Test
    void lockedCollectorsSurviveDestinationChange() {
        Arrays.fill(g.destination, false);
        assert CollectorRouting.route(g, graph, 2, -1, true) == null;
        g.destination[23 * g.width + 22] = g.destination[23 * g.width + 23] = true;
        var locked = CollectorRouting.route(g, graph, 2, -1, true);
        assert locked != null;
        for (var link : ProductionGraph.analyze(g, locked, 1).collection)
            assert link.x == 10 && link.tx == 11 && link.ty == link.y;
    }

    @Test
    void honorsSearchCancellation() {
        Arrays.fill(g.destination, false);
        g.destination[23 * g.width + 22] = g.destination[23 * g.width + 23] = true;
        CollectorRouting.route(g, graph, 2, -1, true);
        g.cancelled = () -> true;
        try {
            CollectorRouting.route(g, graph, 2, -1, true);
            throw new AssertionError("Cancellation ignored");
        } catch (java.util.concurrent.CancellationException expected) {
        }
    }
}
