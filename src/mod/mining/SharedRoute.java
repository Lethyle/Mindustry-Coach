/*
 * Limit new traffic to the spare capacity of each shared downstream belt.
 *
 * Referenced by FlowCapture and MiningPlanAdapter.
 * Uses TransportNetwork paths captured on the game thread.
 */
package mod.mining;

import java.util.*;
import arc.math.geom.Point2;
import mod.planning.layout.TransportNetwork.Path;
import mod.planning.QueueTiles;
import mindustry.Vars;

final class SharedRoute {
    static Map<Integer, Path> exits(MiningLayout layout) {
        if (layout.input == null || layout.input.handoffs.isEmpty())
            return Collections.emptyMap();
        var result = new LinkedHashMap<Integer, Path>();
        for (var link : layout.links) {
            int pos = Point2.pack(link[2], link[3]);
            Path path = layout.input.handoffs.get(pos);
            if (path != null)
                result.put(pos, path);
        }
        for (var drill : layout.drills) {
            int left = drill[0] + layout.input.offset, bottom = drill[1] + layout.input.offset,
                    size = layout.input.side;
            for (int i = 0; i < size; i++) {
                direct(layout, result, left - 1, bottom + i, 2);
                direct(layout, result, left + size, bottom + i, 0);
                direct(layout, result, left + i, bottom - 1, 3);
                direct(layout, result, left + i, bottom + size, 1);
            }
        }
        for (var link : layout.links)
            result.remove(Point2.pack(link[0], link[1]));
        result.values().removeIf(path -> path.repaired && !complete(layout, path));
        return result;
    }

    // An edit may have removed or redirected one of the proposed repairs.
    private static boolean complete(MiningLayout layout, Path path) {
        for (Path p = path; p != null; p = p.next) {
            if (p.missing == 0)
                continue;
            int dx = arc.math.geom.Geometry.d4x(p.rotation), dy = arc.math.geom.Geometry.d4y(p.rotation);
            for (int i = 1; i <= p.missing; i++) {
                int x = Point2.x(p.pos) + dx * i, y = Point2.y(p.pos) + dy * i;
                if (layout.links.stream()
                        .noneMatch(a -> a[0] == x && a[1] == y && a[2] == x + dx && a[3] == y + dy && a[5] == 0))
                    return false;
            }
        }
        return true;
    }

    private static void direct(MiningLayout layout, Map<Integer, Path> result, int x, int y, int direction) {
        int pos = Point2.pack(x, y);
        var path = layout.input.handoffs.get(pos);
        if (path != null && path.rotation != (direction + 2) % 4
                && layout.input.residual[(y - layout.input.bottom) * layout.input.width + x - layout.input.left] > 0)
            result.put(pos, path);
    }

    static int pending(Collection<Path> paths) {
        int count = 0;
        var seen = new HashSet<Integer>();
        for (Path start : paths) {
            for (Path p = start; p != null && seen.add(p.pos); p = p.next) {
                if (QueueTiles.removing(p.pos))
                    return -1;
                var plan = QueueTiles.pending(p.pos);
                if (plan != null) {
                    if (plan.block != p.block || plan.rotation != p.rotation)
                        return -1;
                    count++;
                } else {
                    var b = Vars.world.build(p.pos);
                    if (b == null || b.team != Vars.player.team() || mod.planning.PlanStep.blockOf(b) != p.block
                            || b.rotation != p.rotation)
                        return -1;
                    if (b instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild)
                        count++;
                }
            }
        }
        return count;
    }

    // One clock per physical bottleneck, shared even when outputs join at different
    // tiles.
    private final Map<Integer, Gate> gates = new HashMap<>();

    static final class Gate {
        final double period;
        double next;

        Gate(float capacity) {
            period = 60d / capacity;
        }

        boolean accepts(int tick) {
            return Double.isFinite(period) && period > 0 && tick >= next;
        }

        void take(int tick) {
            next = (tick - next >= 1 ? tick : next) + period;
        }
    }

    void add(FlowNetwork.Spec spec, Path start) {
        var limits = new ArrayList<Gate>();
        for (Path p = start; p != null; p = p.next) {
            if (p.next == null || p.capacity < p.next.capacity) {
                float capacity = p.capacity;
                limits.add(gates.computeIfAbsent(p.pos, k -> new Gate(capacity)));
            }
        }
        spec.localBuilding = network -> network.new Sink(spec.receiver) {
            @Override
            boolean acceptItem(FlowNetwork.Building from, mindustry.type.Item item) {
                for (var gate : limits)
                    if (!gate.accepts(network.tick))
                        return false;
                return super.acceptItem(from, item);
            }

            @Override
            void handleItem(FlowNetwork.Building from, mindustry.type.Item item) {
                for (var gate : limits)
                    gate.take(network.tick);
                super.handleItem(from, item);
            }
        };
    }
}
