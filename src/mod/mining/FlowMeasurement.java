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
    private static final class Sample {
        final float[] rates;
        final FlowAudit.Report report;

        Sample(float[] rates, FlowAudit.Report report) {
            this.rates = rates;
            this.report = report;
        }
    }

    // Node order affects drill discharge and merge priority.
    private static final Map<java.nio.IntBuffer, Sample> recent = Collections
            .synchronizedMap(new LinkedHashMap<java.nio.IntBuffer, Sample>(128, .75f, true) {
                protected boolean removeEldestEntry(Map.Entry<java.nio.IntBuffer, Sample> entry) {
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
        Sample cached = key == null ? null : recent.get(key);
        if (cached == null) {
            float[] measured = FlowMeasurement.sample(network, speed);
            cached = new Sample(measured, network.report);
            if (key != null)
                recent.put(key, cached);
        } else
            network.report = cached.report;
        float[] counts = cached.rates;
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

    static int[] meters(FlowNetwork network) {
        var nodes = network.nodes;
        int[] inputs = new int[nodes.length], previous = new int[nodes.length], meter = new int[nodes.length];
        Arrays.fill(previous, -1);
        for (Building b : nodes) {
            meter[b.order] = b.order;
            if (b instanceof Belt belt && belt.nextc != null)
                inputs[belt.nextc.order]++;
            if (b instanceof DrillNode || b instanceof Distributor || b instanceof ItemBridgeBuild)
                for (Building neighbor : b.proximity)
                    if (neighbor instanceof Belt belt && belt.next != b)
                        inputs[belt.order]++;
            if (b instanceof Gate || b instanceof Cross)
                for (Building neighbor : b.adjacent)
                    if (neighbor instanceof Belt belt && belt.next != b)
                        inputs[belt.order]++;
        }
        var internal = new boolean[nodes.length];
        for (Building b : nodes) {
            if (!(b instanceof Belt belt))
                continue;
            Belt next = belt.nextc;
            if (next != null && inputs[next.order] == 1 && belt.speed == next.speed) {
                internal[b.order] = true;
                previous[next.order] = b.order;
            }
        }
        for (int end = 0; end < nodes.length; end++)
            if (!internal[end])
                for (int i = previous[end]; i >= 0; i = previous[i])
                    meter[i] = end;
        return meter;
    }

    // Warm-up covers two sample windows or one full traversal, whichever takes
    // longer.
    static float[] sample(FlowNetwork network, float speed) {
        var nodes = network.nodes;
        network.advance(Math.max(7200, (int) Math.ceil(nodes.length / speed)));
        // A temporary steady split can persist until a slow ammunition branch fills.
        while (network.forecast != null && network.tick < 36000 && network.forecast.filling())
            network.advance(3600);
        var audit = new FlowAudit(network, null);
        var industry = network.forecast == null ? null : network.forecast.industry;
        var downstream = industry == null ? null : new FlowAudit(industry.network, industry);
        int n = nodes.length;
        int[] meter = meters(network);
        int[][] totals = new int[FlowAudit.windows + 1][n + 1];
        int start = 0, end = 0;
        boolean converged = false;
        while (end < FlowAudit.windows) {
            network.resetCounts();
            network.advance(3600);
            audit.snapshot(++end);
            if (downstream != null)
                downstream.snapshot(end);
            int minutes = end - start;
            boolean stable = end > 1, settled = minutes % 2 == 0;
            for (int i = 0; i <= n; i++) {
                if (i < n && meter[i] != i)
                    continue;
                int count = i == n ? network.received : nodes[i].count;
                int prior = totals[end - 1][i];
                totals[end][i] = prior + count;
                if (end > 1) {
                    int last = prior - totals[end - 2][i];
                    if ((count == 0) != (last == 0) && (i == n || count + last > 2))
                        stable = false;
                }
                // Compare equal halves to distinguish persistent drift from one-item timing
                // jitter.
                if (settled) {
                    int mid = totals[start + minutes / 2][i];
                    int diff = (totals[end][i] - mid) - (mid - totals[start][i]);
                    if (Math.abs(diff) > .3 * minutes)
                        settled = false;
                }
            }
            if (!stable)
                start = end - 1;
            else if (settled) {
                converged = true;
                break;
            }
        }
        // Keep two full minutes even if the network is still changing at the time
        // limit.
        start = Math.min(start, end - 2);
        int seconds = (end - start) * 60;
        network.report = new FlowAudit.Report(network.tick - seconds * 60, network.tick, converged,
                audit.finish(start, end), downstream == null ? null : downstream.finish(start, end));
        float[] counts = new float[n + 1];
        for (int i = 0; i <= n; i++) {
            int m = i == n ? n : meter[i];
            counts[i] = (totals[end][m] - totals[start][m]) / (float) seconds;
        }
        return counts;
    }
}
