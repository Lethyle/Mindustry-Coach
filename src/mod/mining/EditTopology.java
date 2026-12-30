/*
 * Index links and drill footprints for repeated gestures on one published graph.
 *
 * Referenced by ConveyorEdit.
 * Uses MiningLayout, ProductionGraph.
 */
package mod.mining;

import java.util.*;
import mindustry.world.*;
import mod.planning.*;
import mod.planning.layout.*;
import mod.planning.layout.ProductionGraph.Link;
import static arc.math.geom.Point2.pack;
import static mod.mining.ConveyorEdit.*;

final class EditTopology {
    final ProductionGraph graph;
    final Map<Integer, List<Integer>> forks;
    final Map<Integer, Link> edges = new HashMap<>(), incoming = new HashMap<>();
    final Set<Integer> merges = new HashSet<>(), producers = new HashSet<>(), rim = new HashSet<>();

    EditTopology(MiningLayout layout, Map<Integer, List<Integer>> forks) {
        this.graph = layout.graph();
        this.forks = forks;
        for (var group : Arrays.asList(graph.collection, graph.delivery))
            for (var link : group) {
                int p = key(link);
                edges.put(p, link);
                if (incoming.put(next(link), link) != null)
                    merges.add(next(link));
            }
        // Side outlets are anchored at the device but their first belt can turn.
        for (var fork : forks.entrySet())
            for (int side : fork.getValue()) {
                Link parentLink = edges.get(fork.getKey());
                if (parentLink != null && incoming.putIfAbsent(side, parentLink) != null)
                    merges.add(side);
            }
        for (var drill : layout.drills)
            for (int i = 0; i < layout.drill.size; i++)
                for (int j = 0; j < layout.drill.size; j++) {
                    int p = pack(drill[0] + layout.drill.sizeOffset + i, drill[1] + layout.drill.sizeOffset + j);
                    producers.add(p);
                    for (int d = 0; d < 4; d++)
                        rim.add(near(p, d));
                }
    }
}
