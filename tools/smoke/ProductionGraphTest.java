package mod.planning.layout;

import java.util.*;

public class ProductionGraphTest {
    public static void main(String[] args) {
        LayoutGrid g = new LayoutGrid(0, 0, 12, 10, 1, 0);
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
        var graph = ProductionGraph.analyze(g, plan, 1);
        var port = graph.outputs.get(0);
        if (port.upstream.size() != 2 || port.exit.demand != 6 || port.exit.flow != 5 || port.exit.x != 4
                || graph.collection.size() != 3)
            throw new AssertionError("Failed to separate collector");
        g.destination[5 + 6 * g.width] = true;
        var changed = graph.withDelivery(g, List.of(new ProductionGraph.Link(5, 4, 5, 5, 0, 0, 0),
                new ProductionGraph.Link(5, 5, 5, 6, 0, 0, 0)));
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
        System.out.println("PASS production, collection, replacement delivery and disconnect");
    }
}
