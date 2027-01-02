/*
 * Connect validated collectors to spare capacity and route independent outputs.
 *
 * Referenced by MiningReplan, RouteCompaction, MiningLayout.
 * Uses LayoutResult, ProductionGraph, LayoutGrid.
 */
package mod.planning.layout;

import java.util.*;
import java.util.function.IntPredicate;
import mod.planning.layout.ProductionGraph.Link;

public final class CollectorRouting {
    private final LayoutGrid g;
    private final int[] delta, prev;
    private final BitSet face = new BitSet();
    private final BitSet occupied = new BitSet(), footprint = new BitSet();
    private final Map<Integer, int[]> links = new LinkedHashMap<>();
    private final LayoutResult result = new LayoutResult();

    private CollectorRouting(LayoutGrid grid) {
        g = grid;
        delta = new int[] { 1, g.width, -1, -g.width };
        prev = new int[g.size];
    }

    private int pos(int x, int y) {
        int i = x - g.left, j = y - g.bottom;
        return i < 1 || j < 1 || i >= g.width - 1 || j >= g.height - 1 ? -1 : j * g.width + i;
    }

    private boolean open(int p) {
        return g.free[p] && !occupied.get(p) && !g.installedPath[p] && !g.junction[p] && !g.destination[p];
    }

    private void connect(int p, int q, boolean port) {
        int kind = links.containsKey(p) ? links.get(p)[5] : 0;
        links.put(p, new int[] { g.x(p), g.y(p), g.x(q), g.y(q), g.destination[q] ? 1 : 0, kind, port ? 1 : 0 });
        occupied.set(p);
    }

    private int extend(int start, int dir, IntPredicate goal) {
        return extend(start, dir, goal, null);
    }

    private int extend(int start, int dir, IntPredicate goal, BitSet avoid) {
        int end = RouteCoordination.path(g, start, dir, prev, true, p -> open(p) && (avoid == null || !avoid.get(p)),
                goal);
        if (end < 0)
            return -1;
        for (int q = end; q != start; q = prev[q])
            connect(prev[q], q, false);
        return end;
    }

    private boolean exposed(int p, int dir) {
        int d = delta[dir], q = p + d;
        if ((!open(q) && !g.destination[q]) || g.requiredTarget[p] != 0 && g.requiredTarget[p] != q)
            return false;
        int normal = dir % 2 == 0 ? g.width : 1;
        return face.get(p) && !footprint.get(q + normal) && !footprint.get(q - normal);
    }

    private LayoutResult attempt(ProductionGraph graph, List<Link> exits, int count, int direction, boolean locked,
            boolean extendMerge, boolean group) {
        for (var a : graph.producers) {
            int p = pos(a.x + g.offset, a.y + g.offset);
            if (p < 0 || !g.fits(p))
                return null;
            result.placements.add(new int[] { a.x, a.y });
            result.coverage += g.score[p];
            for (int cell : g.cells)
                footprint.set(p + cell);
        }
        occupied.or(footprint);
        if (direction >= 0 && !locked) {
            // Only the outermost drill on each scan line can expose a usable face.
            int step = delta[direction];
            int[] edge = new int[direction % 2 == 0 ? g.height : g.width];
            for (int p = footprint.nextSetBit(0); p >= 0; p = footprint.nextSetBit(p + 1)) {
                int i = direction % 2 == 0 ? p / g.width : p % g.width;
                if (edge[i] == 0 || (step > 0 ? p > edge[i] : p < edge[i]))
                    edge[i] = p;
            }
            int normal = direction % 2 == 0 ? g.width : 1;
            for (int i = 1; i < edge.length - 1; i++) {
                int p = edge[i];
                if (p == 0)
                    continue;
                // Each lane needs room for its own bend.
                for (int sign : new int[] { -1, 1 }) {
                    for (int lane = 0; lane <= count; lane++) {
                        int row = i + sign * lane;
                        if (row <= 0 || row >= edge.length - 1)
                            break;
                        int at = p + normal * sign * lane;
                        if (edge[row] != 0 && (edge[row] - at) * Integer.signum(step) > 0)
                            break;
                        if (g.free[at + step])
                            face.set(at + step);
                    }
                }
            }
        }
        for (Link a : graph.collection) {
            int p = pos(a.x, a.y);
            if (p < 0 || occupied.get(p) || g.destination[p])
                return null;
            if (locked && g.retained.containsKey(p)) {
                if (g.retained.get(p) != pos(a.tx, a.ty))
                    return null;
            } else if (a.kind == 0 && !g.free[p] && !g.installedPath[p] || a.kind == 2 && !g.junction[p]
                    || (a.kind == 1 || a.kind == 3) && !g.bridgeFree[p])
                return null;
            links.put(p, new int[] { a.x, a.y, a.tx, a.ty, 0, a.kind });
            occupied.set(p);
            if (a.kind == 1 || a.kind == 3) {
                result.bridgeCount++;
                if (g.target[p])
                    result.bridgesOnOre++;
            }
        }
        if (direction >= 0 && !locked) {
            for (Link exit : exits) {
                int p = pos(exit.x, exit.y);
                if (p < 0 || face.get(p))
                    continue;
                int normal = direction % 2 == 0 ? g.width : 1;
                for (int side : new int[] { -normal, normal }) {
                    int[] feeder = links.get(p + side);
                    if (face.get(p + side) && feeder != null && feeder[2] == exit.x && feeder[3] == exit.y
                            && !footprint.get(p + delta[direction]))
                        face.set(p);
                }
            }
        }
        BitSet rim = RouteCoordination.producerRim(g, result);
        int turn = Math.max(0, direction);
        BitSet targets = new BitSet();
        int[] starts = new int[count];
        for (int i = 0; i < count; i++) {
            Link a = exits.get(i);
            int p = pos(a.x, a.y);
            // The last pickup may need its only free neighbour for discharge.
            int q = pos(a.tx, a.ty);
            if (extendMerge && q >= 0 && open(q)) {
                connect(p, q, false);
                occupied.set(q);
                p = q;
                targets.set(p);
            } else if (a.kind == 0) {
                targets.set(p);
            }
            starts[i] = p;
        }
        for (int i = count; i < exits.size(); i++) {
            Link a = exits.get(i);
            int start = pos(a.x, a.y);
            int end = extend(start, turn, targets::get);
            if (end < 0)
                return null;
            for (int q = end; q != start; q = prev[q])
                targets.set(q);
        }
        BitSet groupEdge = new BitSet();
        for (int i = 0; i < count; i++) {
            Link a = exits.get(i);
            int start = starts[i];
            if (locked || direction >= 0) {
                int port = start;
                if (!locked) {
                    int origin = start;
                    port = extend(start, turn, p -> face.get(p) && (groupEdge.isEmpty() || groupEdge.get(p))
                            && (p == origin || open(p)) && exposed(p, turn));
                    if (port < 0)
                        return null;
                }
                int next = locked ? pos(a.tx, a.ty) : port + delta[turn];
                if (next < 0 || !g.destination[next] && !open(next))
                    return null;
                if (group) {
                    int normal = turn % 2 == 0 ? g.width : 1;
                    groupEdge.set(port + normal);
                    groupEdge.set(port - normal);
                    groupEdge.clear(port);
                }
                connect(port, next, true);
                start = next;
            }
            if (!g.destination[start] && extend(start, turn, p -> g.destination[p], rim) < 0)
                return null;
        }
        result.links.addAll(links.values());
        for (int[] a : result.links) {
            int p = pos(a[0], a[1]), q = pos(a[2], a[3]);
            if (q < 0 || g.requiredTarget[p] != 0 && g.requiredTarget[p] != q)
                return null;
            if (g.target[p] && a[5] == 0)
                result.sacrificed++;
        }
        return result;
    }

    public static int spread(ProductionGraph graph) {
        int gap = 0;
        for (var a : graph.outputs)
            for (var b : graph.outputs)
                gap = Math.max(gap, Math.abs(a.exit.x - b.exit.x) + Math.abs(a.exit.y - b.exit.y));
        return gap;
    }

    private static int deltaFor(LayoutGrid g, int dir) {
        return (dir < 2 ? 1 : -1) * (dir % 2 == 0 ? 1 : g.width);
    }

    // Delivery reads ordered producers, pickup links and exits (including their
    // sort key). An identical exit alone says nothing about occupied pickup tiles.
    public static boolean sameInputs(ProductionGraph a, ProductionGraph b) {
        if (a.resource != b.resource || a.producers.size() != b.producers.size()
                || a.collection.size() != b.collection.size() || a.outputs.size() != b.outputs.size())
            return false;
        for (int i = 0; i < a.producers.size(); i++) {
            var x = a.producers.get(i);
            var y = b.producers.get(i);
            if (x.x != y.x || x.y != y.y)
                return false;
        }
        for (int i = 0; i < a.collection.size(); i++)
            if (!sameLink(a.collection.get(i), b.collection.get(i)))
                return false;
        for (int i = 0; i < a.outputs.size(); i++)
            if (!sameLink(a.outputs.get(i).exit, b.outputs.get(i).exit))
                return false;
        return true;
    }

    private static boolean sameLink(Link a, Link b) {
        return a.x == b.x && a.y == b.y && a.tx == b.tx && a.ty == b.ty && a.kind == b.kind && a.flow == b.flow;
    }

    public static LayoutResult route(LayoutGrid g, ProductionGraph graph, int count, int direction, boolean locked) {
        if (direction < -1 || direction > 3)
            return null;
        List<Link> exits = new ArrayList<>();
        for (var o : graph.outputs)
            if (o.exit.kind >= 0)
                exits.add(o.exit);
        if (count < 1 || count > exits.size() || locked && count != exits.size())
            return null;
        exits.sort(
                Comparator.comparingDouble((Link a) -> -a.flow).thenComparingInt(a -> a.y).thenComparingInt(a -> a.x));
        LayoutResult best = null;
        double saturation = -1;
        RouteQuality quality = new RouteQuality(g);
        // Compare joining at the pickup and just beyond it, using the same evaluator.
        int trials = exits.size() * (count < exits.size() ? 2 : 1);
        int limit = direction >= 0 && !locked && count > 1 ? 2 * trials : trials;
        int bestGap = Integer.MAX_VALUE;
        for (int i = 0; i < limit; i++) {
            if (i > 0)
                Collections.rotate(exits, -1);
            LayoutResult r = new CollectorRouting(g).attempt(graph, exits, count, direction, locked,
                    i % trials >= exits.size(), i >= trials);
            if (r == null)
                continue;
            var observer = new ProductionGraph.Builder(g);
            if (!quality.assess(r, observer))
                continue;
            var evaluated = observer.finish(graph.resource);
            int n = 0;
            double score = 0;
            boolean valid = true;
            for (var o : evaluated.outputs) {
                Link a = o.exit;
                if (a.kind < 0)
                    continue;
                n++;
                if (direction >= 0 && (a.tx - a.x) + g.width * (a.ty - a.y) != deltaFor(g, direction))
                    valid = false;
                score += a.flow * a.flow;
            }
            if (!valid || n != count || locked && evaluated.collection.size() != graph.collection.size())
                continue;
            int gap = spread(evaluated);
            if (best == null || r.overload < best.overload - .00001f
                    || Math.abs(r.overload - best.overload) < .00001f && (r.penalty < best.penalty
                            || r.penalty == best.penalty && (gap < bestGap || gap == bestGap && score > saturation))) {
                bestGap = gap;
                best = r;
                saturation = score;
            }
        }
        return best;
    }
}
