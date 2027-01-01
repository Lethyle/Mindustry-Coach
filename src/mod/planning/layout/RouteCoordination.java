/*
 * Reconsider routes when neighbouring operations compete for the same space.
 *
 * Referenced by MiningReplan, PlanCoordinator, MiningModules.
 * Uses LayoutGrid, LayoutResult, PlanCoordinator.
 */
package mod.planning.layout;

import java.util.function.*;

/**
 * Discover independent neighbors along each successive route. Retry from the
 * original geometry so discovery order cannot accumulate edits.
 */
public final class RouteCoordination {
    private RouteCoordination() {
    }

    public static LayoutResult resolve(LayoutGrid g, BiConsumer<LayoutGrid, LayoutResult> discover,
            Supplier<LayoutResult> initial, UnaryOperator<LayoutResult> retry) {
        g.production.clear();
        g.corridor.clear();
        g.interactions = "";
        LayoutResult original = initial.get(), route = original;
        while (discover != null && route != null && !route.links.isEmpty()) {
            int count = reservations(g);
            long t = System.nanoTime();
            discover.accept(g, route);
            mod.planning.PlanTiming.record("neighbors", System.nanoTime() - t);
            if (count == reservations(g))
                break;
            LayoutResult next = retry.apply(original);
            if (next == null || next == route)
                break;
            route = next;
        }
        return route;
    }

    // Each tile grows monotonically from free to corridor to production.
    private static int reservations(LayoutGrid g) {
        return 2 * g.production.cardinality() - g.corridor.cardinality();
    }

    public static LayoutResult fixedRows(LayoutGrid g, LayoutResult original, Supplier<LayoutResult> retry) {
        var coordinator = new PlanCoordinator(g, original, g, new LayoutResult());
        return coordinator.protectFixed(retry);
    }

    // FIFO ties preserve direction order for equal conflict, cost and alignment
    // scores.
    private static final class Path implements Comparable<Path> {
        final int cell, conflicts, effort, parallel, order, distance;

        Path(int cell, int conflicts, int effort, int parallel, int order, int distance) {
            this.distance = distance;
            this.cell = cell;
            this.conflicts = conflicts;
            this.effort = effort;
            this.parallel = parallel;
            this.order = order;
        }

        public int compareTo(Path other) {
            return compare(other.conflicts, other.effort, other.parallel, other.order, other.distance);
        }

        int compare(int conflicts, int effort, int parallel, int order, int distance) {
            int diff = Integer.compare(this.conflicts, conflicts);
            if (diff == 0)
                diff = Integer.compare(this.effort + this.distance, effort + distance);
            if (diff == 0)
                diff = Integer.compare(this.distance, distance);
            if (diff == 0)
                diff = Integer.compare(parallel, this.parallel);
            return diff == 0 ? Integer.compare(this.order, order) : diff;
        }
    }

    static int conflict(LayoutGrid g, int p) {
        // A proposed corridor is negotiable even when it overlaps the reservation mask.
        return g.production.get(p) && !g.corridor.get(p) ? 1 : 0;
    }

    static boolean entrance(LayoutGrid g, int p) {
        return g.receiver(p - 1) || g.receiver(p + 1) || g.receiver(p - g.width) || g.receiver(p + g.width);
    }

    static int effort(LayoutGrid g, int p) {
        // Production and access reserve space. Speculative belts impose no detour cost.
        return 1 + (g.protectedTiles[p] ? 1 : 0);
    }

    public static java.util.BitSet producerRim(LayoutGrid g, LayoutResult r) {
        java.util.BitSet used = new java.util.BitSet();
        // An export passing alongside a different row would collect from it.
        for (int[] a : r.placements) {
            int p = (a[1] + g.offset - g.bottom) * g.width + a[0] + g.offset - g.left;
            for (int cell : g.cells) {
                used.set(p + cell);
                used.set(p + cell - 1);
                used.set(p + cell + 1);
                used.set(p + cell - g.width);
                used.set(p + cell + g.width);
            }
        }
        return used;
    }

    public static int path(LayoutGrid g, int start, int turn, int[] prev, boolean align, IntPredicate allowed) {
        return path(g, start, turn, prev, align, allowed, p -> g.destination[p]);
    }

    public static int path(LayoutGrid g, int start, int turn, int[] prev, boolean align, IntPredicate allowed,
            IntPredicate goal) {
        return path(g, start, turn, prev, align, allowed, goal, null);
    }

    /**
     * Point and footprint previews can supply an admissible distance to the goal.
     */
    public static int path(LayoutGrid g, int start, int turn, int[] prev, boolean align, IntPredicate allowed,
            IntPredicate goal, IntUnaryOperator distance) {
        return path(g, start, turn, prev, align, allowed, goal, distance, null);
    }

    static int path(LayoutGrid g, int start, int turn, int[] prev, boolean align, IntPredicate allowed,
            IntPredicate goal, IntUnaryOperator distance, java.util.Map<Integer, Integer> lanes) {
        return path(g, start, turn, prev, align, allowed, goal, distance, lanes, false);
    }

    public static int path(LayoutGrid g, int start, int turn, int[] prev, boolean align, IntPredicate allowed,
            IntPredicate goal, IntUnaryOperator distance, java.util.Map<Integer, Integer> lanes, boolean enforceAxis) {
        int[] dirs = { 1, g.width, -1, -g.width };
        Path[] best = new Path[g.size];
        var open = new java.util.PriorityQueue<Path>();
        int order = 0;
        open.add(best[start] = new Path(start, 0, 0, 0, order++, 0));
        while (!open.isEmpty()) {
            if (Thread.currentThread().isInterrupted())
                throw new java.util.concurrent.CancellationException();
            Path path = open.remove();
            int u = path.cell;
            if (best[u] != path)
                continue;
            if (goal.test(u))
                return u;
            if (g.cancelled.getAsBoolean())
                throw new java.util.concurrent.CancellationException();
            for (int k = 0; k < 4; k++) {
                int v = u + dirs[(turn + k) % 4];
                if (g.requiredTarget[u] != 0 && g.requiredTarget[u] != v)
                    continue;
                if (!goal.test(v) && (g.destination[v] || !g.free[v] || g.installedPath[v] || !allowed.test(v)))
                    continue;
                if (enforceAxis && (!g.allows(u, v - u) || !g.allows(v, v - u)))
                    continue;
                if (distance == null && best[v] != null && best[v].compareTo(path) <= 0)
                    continue;
                int conflicts = path.conflicts + conflict(g, u);
                int effort = path.effort + effort(g, u) + (g.throughPort(u, v) ? 24 : g.crossesApproach(u, v) ? 3 : 0);
                int parallel = path.parallel + (align ? alignment(g, lanes, u, v) : 0);
                int sequence = order++, remaining = distance == null ? 0 : distance.applyAsInt(v);
                if (best[v] != null && best[v].compare(conflicts, effort, parallel, sequence, remaining) <= 0)
                    continue;
                prev[v] = u;
                open.add(best[v] = new Path(v, conflicts, effort, parallel, sequence, remaining));
            }
        }
        return -1;
    }

    private static int alignment(LayoutGrid g, java.util.Map<Integer, Integer> lanes, int u, int v) {
        if (lanes != null)
            return parallel(g, lanes, u, v) ? 1 : 0;
        return alongside(g, u, v) ? 1 : 0;
    }

    static boolean parallel(LayoutGrid g, java.util.Map<Integer, Integer> lanes, int p, int target) {
        int normal = Math.abs(target - p) == 1 ? g.width : 1;
        return lanes.getOrDefault(p - normal, -1) == target - normal
                || lanes.getOrDefault(p + normal, -1) == target + normal;
    }

    static boolean alongside(LayoutGrid g, int p, int target) {
        int normal = Math.abs(target - p) == 1 ? g.width : 1;
        for (int side = -normal; side <= normal; side += 2 * normal) {
            int lane = p + side;
            if (lane >= 0 && lane < g.size && g.installedPath[lane] && g.requiredTarget[lane] == target + side)
                return true;
        }
        return false;
    }
}
