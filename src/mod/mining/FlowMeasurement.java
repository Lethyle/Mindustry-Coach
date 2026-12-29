/*
 * Measure successive fixed-clock windows and return node rates followed by total delivery.
 *
 * Referenced by FlowNetwork, FlowCapture.
 * Uses FlowNetwork counters, tick advancement and ProductionGraph links.
 */
package mod.mining;

import java.util.*;
import mod.mining.FlowNetwork.*;
import mod.planning.layout.ProductionGraph;
import mod.planning.layout.ProductionGraph.Link;
import static mod.mining.FlowNetwork.pos;

final class FlowMeasurement {
    // Cache completed measurements only. Node order affects drill discharge and
    // merge priority. Keep exact ordered inputs and remap counts to each graph.
    private static final Map<java.nio.IntBuffer, float[]> recent = Collections
            .synchronizedMap(new LinkedHashMap<java.nio.IntBuffer, float[]>(128, .75f, true) {
                protected boolean removeEldestEntry(Map.Entry<java.nio.IntBuffer, float[]> entry) {
                    return size() > 128;
                }
            });

    static java.nio.IntBuffer signature(FlowNetwork network, float speed) {
        var nodes = network.nodes;
        if (nodes.length > 512)
            return null;
        var key = java.nio.IntBuffer.allocate(nodes.length * 12 + 1);
        key.put(Float.floatToIntBits(speed));
        for (Building b : nodes) {
            key.put(b.block.id).put(pos(b.tile.x, b.tile.y)).put(b.rotation).put(b.tile.size).put(b.rotate ? 1 : 0)
                    .put(b.instantTransfer ? 1 : 0);
            if (b instanceof Belt)
                key.put(Float.floatToIntBits(((Belt) b).speed)).put(((Belt) b).next instanceof Sink ? 1 : 0);
            else if (b instanceof DrillNode) {
                var d = (DrillNode) b;
                key.put(d.dominantItem.id).put(d.dominantItems).put(Float.floatToIntBits(d.delay))
                        .put(Float.floatToIntBits(d.warmupSpeed)).put(d.dumpTime);
            } else if (b instanceof ItemBridgeBuild) {
                var bridge = (ItemBridgeBuild) b;
                key.put(bridge.link).put(Float.floatToIntBits(bridge.speed)).put(bridge.buffer.capacity());
            } else if (b instanceof Cross) {
                var cross = (Cross) b;
                key.put(Float.floatToIntBits(cross.speed)).put(cross.capacity);
            } else if (b instanceof Distributor)
                key.put(Float.floatToIntBits(((Distributor) b).speed));
            else if (b instanceof Gate g)
                key.put(g.invert ? 1 : 0).put(g.filter == null ? -1 : g.filter.id);
            key.put(b.block.itemCapacity);
        }
        key.flip();
        return key.asReadOnlyBuffer();
    }

    static Map<Link, Float> measure(FlowNetwork network, ProductionGraph graph, float speed) {
        var signature = network.signature;
        var key = !network.fixedOrder && signature != null && signature.get(0) == Float.floatToIntBits(speed)
                ? signature
                : null;
        float[] counts = key == null ? null : recent.get(key);
        if (counts == null) {
            counts = FlowMeasurement.sample(network, speed);
            if (key != null)
                recent.put(key, counts);
        }
        network.delivered = counts[network.nodes.length];
        // Cached counts follow node order. Rebind them to this graph's link objects.
        Map<Link, Float> rates = new IdentityHashMap<>();
        for (var part : Arrays.asList(graph.collection, graph.delivery))
            for (Link link : part) {
                Tile t = network.tiles.get(link.x, link.y);
                if (t != null)
                    rates.put(link, counts[t.build.order]);
            }
        return rates;
    }

    private static boolean steady(int a, int b) {
        // A transition between zero and positive flow breaks steady state regardless of
        // tolerance.
        return Math.abs(a - b) <= 2 && (a == 0) == (b == 0);
    }

    // Warm-up covers two sample windows or one full traversal, whichever takes
    // longer.
    static float[] sample(FlowNetwork network, float speed) {
        var nodes = network.nodes;
        network.advance(Math.max(7200, (int) Math.ceil(nodes.length / speed)));
        // A temporary steady split can persist until a slow ammunition branch fills.
        while (network.forecast != null && network.tick < 36000 && network.forecast.filling())
            network.advance(3600);
        float delivered = 0;
        int priorReceived = 0;
        int[] previous = new int[nodes.length];
        for (int window = 0; window < 6; window++) {
            network.resetCounts();
            network.advance(3600);
            // Constant aggregate output can hide alternating stalls on separate
            // branches. Require both the receiver and each node to settle.
            boolean stable = window > 0 && steady(network.received, priorReceived);
            for (int i = 0; i < nodes.length; i++) {
                int a = nodes[i].count, b = previous[i];
                if (!steady(a, b))
                    stable = false;
            }
            // Two 3,600-tick windows at 60 ticks per second.
            delivered = (priorReceived + network.received) / 120f;
            priorReceived = network.received;
            if (stable || window == 5)
                break;
            for (int i = 0; i < nodes.length; i++)
                previous[i] = nodes[i].count;
        }
        float[] counts = new float[nodes.length + 1];
        for (int i = 0; i < nodes.length; i++)
            counts[i] = (nodes[i].count + previous[i]) / 120f;
        counts[nodes.length] = delivered;
        return counts;
    }
}
