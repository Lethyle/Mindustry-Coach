/*
 * Verify repeated drill row layouts and delivery routing.
 *
 * Referenced by the JUnit regression suite.
 * Uses LayoutGrid, RouteCoordination, LayoutResult.
 */
package mod.mining;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import mod.planning.layout.*;

public class ModuleTest {
    @Test
    void includesOffCenterRowsAndRejectsClippedFootprints() {
        var grid = new LayoutGrid(30, 40, 52, 52, 2, 0);
        var anchors = new BitSet();
        int center = 18 + 23 * 52, corner = 32 + 33 * 52, clipped = 39 + 33 * 52;
        anchors.set(corner);
        anchors.set(center);
        anchors.set(clipped);
        org.junit.jupiter.api.Assertions.assertEquals(List.of(center, corner),
                MiningModules.origins(grid, anchors, 55, 65, 14, 5));
    }

    @Test
    void crossesProjectedCorridorWithoutDisturbingProducers() {
        LayoutGrid g = new LayoutGrid(0, 0, 13, 9, 2, 0);
        int start = 4 * g.width + 1, end = start + 10;
        g.destination[end] = true;
        for (int y = 1; y < 8; y++) {
            for (int x = 1; x < 12; x++)
                g.free[y * g.width + x] = true;
            // A continuous field and a projected conveyor both span the map.
            g.protectedTiles[y * g.width + 3] = true;
            g.production.set(y * g.width + 6);
        }
        // Only one crossing avoids disturbing a producer.
        int gap = g.width + 6;
        g.corridor.set(gap);
        int[] prev = new int[g.size];
        int target = RouteCoordination.path(g, start, 0, prev, true, p -> true);
        if (target != end)
            throw new AssertionError("Hypothetical transport blocked delivery");
        boolean crossed = false;
        for (int p = end; p != start; p = prev[p]) {
            if (p == gap)
                crossed = true;
            else if (g.production.get(p))
                throw new AssertionError("Unnecessary production conflict");
        }
        if (!crossed)
            throw new AssertionError("Missed corridor");
    }

    @ParameterizedTest(name = "lanes = {0}")
    @ValueSource(ints = { 1, 2, 3, 4 })
    void keepsPairedRowsIndependent(int lanes) {
        LayoutGrid g = new LayoutGrid(0, 0, 72, 48, 2, 0);
        BitSet legal = new BitSet();
        for (int y = 1; y < 47; y++)
            for (int x = 1; x < 71; x++) {
                int p = y * g.width + x;
                g.free[p] = x < 64;
                g.destination[p] = x == 64;
                g.score[p] = 4;
                legal.set(p);
            }
        LayoutResult result = MiningModules.rows(g, legal, 10 + 10 * g.width, 0, 7, lanes);
        if (result.placements.size() != 14 * lanes || !MiningModules.route(g, result, 0, 14, lanes))
            throw new AssertionError("Missing rows");
        g.beltRate = 5;
        g.unitRate = .1f;
        ProductionGraph graph = ProductionGraph.analyze(g, result, 4);
        if (graph.outputs.size() != lanes || graph.collection.size() != lanes * 14
                || graph.delivery.size() + graph.collection.size() != result.links.size())
            throw new AssertionError("Wrong collection boundary");
        for (var output : graph.outputs)
            if (output.upstream.size() != 14 || output.exit.flow != 5)
                throw new AssertionError("Incorrect port dependencies or saturation");
        var reversed = graph.reverseRows().orElseThrow();
        for (var o : reversed.outputs)
            assert o.exit.x == 10 && o.exit.tx == 9;
        assert CollectorRouting.route(g, graph, 1, -1, false) != null : lanes;
        Set<Integer> cells = new HashSet<>();
        int exits = 0;
        for (int[] link : result.links) {
            if (!cells.add(link[0] + link[1] * g.width) || link[2] != link[0] + 1 || link[3] != link[1])
                throw new AssertionError("Shared or crooked lane");
            exits += link[4];
        }
        RouteIndex<Integer> index = new RouteIndex<>(g.width, g.height);
        int obstruction = 35 + 12 * g.width;
        index.add(obstruction, List.of(obstruction));
        var discover = index.discover(-1, 0, Integer::compare, (grid, tile) -> {
            grid.production.set(tile);
            // Production without a corridor marks a real obstruction.
        });
        var rows = MiningModules.rows(g, legal, 10 + 10 * g.width, 0, 7, lanes);
        var alternate = MiningModules.coordinated(g, rows, 0, 14, lanes, discover);
        if (!g.production.get(obstruction)
                || alternate.links.stream().anyMatch(a -> a[0] + a[1] * g.width == obstruction)
                || alternate.links.stream().filter(a -> a[4] == 1).count() != lanes
                || !alternate.placements.equals(rows.placements))
            throw new AssertionError("Coordination lost a lane or ignored the neighbor");
        // A hypothetical belt on the same tile must leave the straight route available.
        var soft = MiningModules.coordinated(g, rows, 0, 14, lanes,
                index.discover(-1, 0, Integer::compare, (grid, tile) -> {
                    grid.production.set(tile);
                    grid.corridor.set(tile);
                }));
        if (!g.corridor.get(obstruction) || soft.links.stream().noneMatch(a -> a[0] + a[1] * g.width == obstruction))
            throw new AssertionError("Hypothetical corridor displaced a straight lane");
        if (exits != lanes)
            throw new AssertionError("Lost output");
    }
}
