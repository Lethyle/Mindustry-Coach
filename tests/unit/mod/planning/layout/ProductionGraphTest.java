/*
 * Verify transport graph partitioning and link ownership.
 *
 * Referenced by the JUnit regression suite.
 * Uses LayoutGrid, LayoutFixture, RouteCoordination.
 */
package mod.planning.layout;

import org.junit.jupiter.api.Test;
import java.util.*;

public class ProductionGraphTest {
    @Test
    void retainsPinnedReceiverAcrossSerialization() throws Exception {
        var pinned = new LayoutGrid(0, 0, 12, 12, 1, 0);
        int center = 6 * pinned.width + 6;
        for (int d : new int[] { 1, -1, pinned.width, -pinned.width }) {
            pinned.destination[center + d] = true;
            pinned.footprint.set(center);
            var copy = LayoutFixture.read(new java.io.ByteArrayInputStream(new LayoutFixture(pinned, 0).encode())).grid;
            if (!copy.throughPort(center - d, center - 2 * d) || copy.throughPort(center + d, center)
                    || RouteCoordination.entrance(copy, center + 2 * d))
                throw new AssertionError("Pinned entrance lost the physical receiver");
            pinned.destination[center + d] = false;
        }
    }

    @Test
    void compactionSlidesTowardProducer() {
        var run = new LayoutGrid(0, 0, 12, 12, 1, 0);
        for (int y = 1; y < 11; y++)
            Arrays.fill(run.free, y * 12 + 1, y * 12 + 11, true);
        run.unitRate = 1;
        run.beltRate = 5;
        run.destination[5 * 12 + 9] = true;
        run.free[5 * 12 + 9] = false;
        var path = new LayoutResult();
        for (int x : new int[] { 2, 5 }) {
            path.placements.add(new int[] { x, 3 });
            run.score[3 * 12 + x] = 1;
        }
        path.links.add(new int[] { 2, 4, 2, 5, 0, 0 });
        for (int x = 2; x < 9; x++)
            path.links.add(new int[] { x, 5, x + 1, 5, x == 8 ? 1 : 0, 0 });
        path.links.add(new int[] { 6, 3, 6, 4, 0, 0 });
        path.links.add(new int[] { 6, 4, 6, 5, 0, 0 });
        CollectorNetworkSearch.compact(run, path);
        if (path.links.stream().noneMatch(a -> a[0] == 5 && a[1] == 4))
            throw new AssertionError("Multi-tile slide missed the producer");

    }

    private final LayoutGrid g = new LayoutGrid(0, 0, 12, 10, 1, 0);

    private ProductionGraph collector() {
        Arrays.fill(g.free, true);
        g.unitRate = 3;
        g.beltRate = 5;
        LayoutResult plan = new LayoutResult();
        for (int x : new int[] { 2, 4 }) {
            g.score[x + 3 * g.width] = 1;
            plan.placements.add(new int[] { x, 3 });
        }
        g.destination[9 + 4 * g.width] = true;
        for (int x = 2; x < 9; x++)
            plan.links.add(new int[] { x, 4, x + 1, 4, x == 8 ? 1 : 0, 0 });
        return ProductionGraph.analyze(g, plan, 1);
    }

    @Test
    void displayedRatesPreserveMeasurements() {
        var graph = collector();
        Map<ProductionGraph.Link, Float> raw = new IdentityHashMap<>();
        for (var part : List.of(graph.collection, graph.delivery))
            for (var e : part)
                raw.put(e, (float) e.x);
        var displayed = FlowEstimate.completed(graph, raw, 10).displayed;
        for (var e : raw.keySet())
            if (displayed.get(e) != e.x || raw.get(e) != e.x)
                throw new AssertionError("Wrong stream rate or modified measurement");
    }

    @Test
    void disconnectPausesExitWithoutChangingCollection() {
        var graph = collector();
        var port = graph.outputs.get(0);
        if (port.upstream.size() != 2 || port.exit.demand != 6 || port.exit.flow != 5 || port.exit.x != 4
                || graph.collection.size() != 3)
            throw new AssertionError("Failed to separate collector");
        var paused = graph.tails(Collections.emptyList());
        if (!paused.delivery.isEmpty() || paused.outputs.get(0) != port || paused.collection != graph.collection)
            throw new AssertionError("Disconnect changed the collection");
        var closed = FlowEstimate.simulate(paused, .03f, Set.of(arc.math.geom.Point2.pack(port.exit.x, port.exit.y)));
        if (closed.get(port.exit) != 0 || graph.delivery.size() != 4)
            throw new AssertionError("Paused exit still discharged");
    }

    @Test
    void bypassPreservesOriginalExit() {
        var graph = collector();
        var port = graph.outputs.get(0);
        var bypass = graph.bypass(graph.collection.get(1), List.of(new ProductionGraph.Link(3, 5, 4, 5, 0, 0, 5)));
        if (bypass.outputs.get(0) != port || graph.collection.size() != 3 || bypass.collection.size() != 4)
            throw new AssertionError("Crossfeed mutated the base or its exit");
    }

    @Test
    void reroutingPreservesProduction() {
        var graph = collector();
        g.destination[5 + 6 * g.width] = true;
        var changed = graph.withDelivery(g,
                List.of(new ProductionGraph.Link(5, 4, 5, 5, 0, 0, 0), new ProductionGraph.Link(5, 5, 5, 6, 0, 0, 0)));
        if (changed.delivery.size() != 2 || changed.delivery.get(1).flow != 5 || graph.delivery.size() != 4
                || changed.producers.size() != 2 || changed.outputs.get(0).exit.x != 4)
            throw new AssertionError("Reroute changed production");
        try {
            graph.withDelivery(g, List.of());
            throw new AssertionError("Accepted disconnection");
        } catch (IllegalArgumentException expected) {
            if (!expected.getMessage().contains("downstream"))
                throw expected;
        }
    }
}
