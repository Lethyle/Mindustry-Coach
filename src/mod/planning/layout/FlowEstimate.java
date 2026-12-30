/*
 * Attach estimated or measured item rates to links of the production graph.
 *
 * Referenced by CandidateRanking, MiningLayout, PlacementRenderer.
 * Uses ProductionGraph.
 */
package mod.planning.layout;

import java.util.*;
import java.util.concurrent.*;
import mod.planning.layout.ProductionGraph.*;

/**
 * Fixed-delta preview on graph data alone. No game objects or world mutation on
 * the worker.
 */
public final class FlowEstimate {
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Coach-Flow");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    public static <T> Future<T> background(Callable<T> work) {
        return worker.submit(work);
    }

    private Future<?> task;

    public boolean cancelled() {
        return task != null && task.isCancelled();
    }

    public void cancel() {
        if (task != null && !finished)
            task.cancel(true);
    }

    public volatile Map<Link, Float> values, displayed;
    public volatile mod.mining.FlowAudit.Report audit;
    public volatile boolean finished;
    public volatile double received = Double.NaN;

    public static FlowEstimate completed(ProductionGraph graph, Map<Link, Float> values, float received) {
        FlowEstimate estimate = new FlowEstimate();
        estimate.values = values;
        estimate.received = received;
        estimate.displayed = values;
        estimate.finished = true;
        return estimate;
    }

    public static synchronized FlowEstimate request(ProductionGraph graph,
            java.util.function.Supplier<Map<Link, Float>> compute, java.util.function.DoubleSupplier delivered) {
        return request(graph, compute, delivered, () -> null);
    }

    public static FlowEstimate request(ProductionGraph graph, java.util.function.Supplier<Map<Link, Float>> compute,
            java.util.function.DoubleSupplier delivered,
            java.util.function.Supplier<mod.mining.FlowAudit.Report> report) {
        FlowEstimate estimate = new FlowEstimate();
        estimate.task = worker.submit(() -> {
            try {
                var measured = compute.get();
                estimate.audit = report.get();
                estimate.values = measured;
                estimate.received = delivered.getAsDouble();
                estimate.displayed = estimate.values;
            } catch (CancellationException cancelled) {
                // A different preview superseded this one.
            } catch (RuntimeException failure) {
                arc.util.Log.err(failure);
            } finally {
                estimate.finished = true;
            }
        });
        return estimate;
    }

    private static final class Belt {
        final Link link;
        final float[] pos = new float[3];
        int n, count;
        float min = 1;
        Belt next;
        boolean side, closed;

        Belt(Link link) {
            this.link = link;
        }

        boolean accept(boolean lateral) {
            if (link.kind != 0) {
                if (n >= 3)
                    return false;
                pos[n++] = 0;
                return true;
            }
            if (n >= 3 || (lateral ? min <= .7f : min < .4f))
                return false;
            for (int j = n; j > 0; j--)
                pos[j] = pos[j - 1];
            pos[0] = lateral ? .5f : 0;
            n++;
            return true;
        }

        void tick(float speed) {
            min = 1;
            if (n == 0)
                return;
            float limit = 1;
            if (next != null && !side && next.n > 0 && next.link.kind == 0 && link.kind == 0)
                limit = Math.min(limit, .6f + next.min);
            for (int i = n - 1; i >= 0; i--) {
                float gap = i == n - 1 ? speed : Math.max(0, pos[i + 1] - .4f - pos[i]);
                pos[i] = Math.min(limit, pos[i] + Math.min(speed, gap));
                if (pos[i] >= 1 && (next == null ? !closed : next.accept(side))) {
                    count++;
                    n = i;
                } else
                    min = Math.min(min, pos[i]);
            }
        }
    }

    private static final class Feed {
        final Belt[] targets;
        final boolean[] sides;
        final float increment;
        float progress;
        int cursor, stock;

        Feed(Producer p, Map<Long, Belt> map) {
            targets = new Belt[p.contacts.size()];
            sides = new boolean[targets.length];
            increment = p.supply / 60f;
            for (int i = 0; i < targets.length; i++) {
                var c = p.contacts.get(i);
                targets[i] = map.get(key(c[0], c[1]));
                var e = targets[i].link;
                sides[i] = (e.tx - e.x) * c[2] + (e.ty - e.y) * c[3] == 0;
            }
        }

        void tick() {
            if (stock < 10)
                progress += increment;
            if (progress >= 1) {
                progress--;
                stock++;
            }
            if (stock == 0)
                return;
            for (int i = 0; i < targets.length; i++) {
                int j = cursor;
                cursor = (cursor + 1) % targets.length;
                if (targets[j].accept(sides[j])) {
                    stock--;
                    break;
                }
            }
        }
    }

    private static long key(int x, int y) {
        return ((long) x << 32) ^ (y & 0xffffffffL);
    }

    public static Map<Link, Float> simulate(ProductionGraph graph, float speed) {
        return simulate(graph, speed, Collections.emptySet());
    }

    public static Map<Link, Float> simulate(ProductionGraph graph, float speed, Set<Integer> reserved) {
        if (speed <= 0 || graph.outputs.stream().anyMatch(o -> o.exit.kind < 0))
            return null;
        Map<Long, Belt> cells = new LinkedHashMap<>();
        for (var part : Arrays.asList(graph.collection, graph.delivery))
            for (var e : part)
                cells.put(key(e.x, e.y), new Belt(e));
        Belt[] belts = cells.values().toArray(new Belt[0]);
        for (Belt b : belts) {
            var e = b.link;
            b.closed = reserved.contains(arc.math.geom.Point2.pack(e.x, e.y));
            b.next = cells.get(key(e.tx, e.ty));
            if (b.next != null) {
                Link t = b.next.link;
                b.side = (t.tx - t.x) * (e.tx - e.x) + (t.ty - t.y) * (e.ty - e.y) == 0;
            }
        }
        Feed[] feeds = graph.producers.stream().map(p -> new Feed(p, cells)).toArray(Feed[]::new);
        int warm = Math.max(1800, (int) (belts.length / speed));
        for (int tick = 0; tick < warm + 3600; tick++) {
            if ((tick & 63) == 0 && Thread.currentThread().isInterrupted())
                return null;
            if (tick == warm)
                for (Belt b : belts)
                    b.count = 0;
            for (var feed : feeds)
                feed.tick();
            for (int i = 0; i < belts.length; i++)
                belts[i].tick(speed);
        }
        var result = new IdentityHashMap<Link, Float>();
        for (var b : belts)
            result.put(b.link, b.count / 60f);
        return result;
    }
}
