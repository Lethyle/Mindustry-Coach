package mod.planning.layout;

import java.util.*;
import java.io.*;

/**
 * Offline only. Run at project root with the production jar and desktop.jar.
 * Modes: 0 legal packing, 1 open rim, 2 production routing heuristic. Only 0
 * and 1 are exhaustive upper bounds. Stop at the first witness for the smallest
 * achievable omission count. No route optimality claim.
 */
@SuppressWarnings({ "unchecked", "rawtypes" })
public class ForestProof {
    static LayoutGrid load(int count) throws Exception {
        var m = new HashMap<String, Object>();
        try (var in = new ObjectInputStream(new FileInputStream("runtime/coverageLab/" + count + ".bin"))) {
            try {
                while (true)
                    m.put(in.readUTF(), in.readObject());
            } catch (EOFException end) {
            }
        }
        var g = new LayoutGrid((int) m.get("left"), (int) m.get("bottom"), (int) m.get("width"), (int) m.get("height"),
                (int) m.get("side"), (int) m.get("offset"));
        for (var f : LayoutGrid.class.getFields()) {
            var v = m.get(f.getName());
            if (v == null)
                continue;
            if (v.getClass().isArray())
                System.arraycopy(v, 0, f.get(g), 0, java.lang.reflect.Array.getLength(v));
            else if (v instanceof List l)
                ((List) f.get(g)).addAll(l);
            else if (!java.lang.reflect.Modifier.isFinal(f.getModifiers()))
                f.set(g, v);
        }
        return g;
    }

    public static void main(String[] args) throws Exception {
        for (int count : new int[] { 18, 54, 57, 72 }) {
            var g = load(count);
            var times = new long[7];
            for (int i = -2; i < 7; i++) {
                long t = System.nanoTime();
                var r = new LayoutSearch(g).solve(count);
                if (i >= 0)
                    times[i] = System.nanoTime() - t;
                if (i == 0)
                    System.out.println(count + " live " + r.coverage + " drills " + r.placements.size() + " links "
                            + r.links.size() + " candidates " + g.candidates.size());
            }
            Arrays.sort(times);
            System.out.println("median ms " + times[3] / 1e6);
            for (int mode = 0; mode <= 2; mode++) {
                long t = System.nanoTime();
                var search = new OfflineSearch(g);
                search.mode = mode;
                var r = search.solve();
                System.out.println(count + " mode " + mode + " coverage " + r.coverage + " nodes " + search.nodes
                        + " leaves " + search.leaves + " ms " + (System.nanoTime() - t) / 1e6 + " links "
                        + r.links.size() + " bridges " + r.bridgeCount);
                System.out.println(Arrays.deepToString(r.placements.toArray()));
            }
        }
    }
}

/**
 * Iterative deepening on missed target tiles. Each skipped cell is excluded
 * from later footprints, so each packing has one search path per loss limit.
 */
final class OfflineSearch {
    private final LayoutGrid g;
    private final int[] targets, chosen;
    private final int[][] options;
    private final boolean[] taken, omitted;
    private final CollectionRoutes routes, second;
    long nodes, leaves;
    int mode;
    private LayoutResult best;

    OfflineSearch(LayoutGrid grid) {
        g = grid;
        taken = new boolean[g.size];
        omitted = new boolean[g.size];
        targets = java.util.stream.IntStream.range(0, g.size).filter(p -> g.target[p]).toArray();
        chosen = new int[targets.length];
        options = new int[targets.length][];
        for (int i = 0; i < targets.length; i++) {
            int t = targets[i];
            options[i] = g.candidates.stream().filter(p -> {
                for (int d : g.cells)
                    if (p + d == t)
                        return true;
                return false;
            }).sorted(Comparator.comparingInt((Integer p) -> -g.score[p]).thenComparingInt(p -> p)).mapToInt(p -> p)
                    .toArray();
        }
        routes = new CollectionRoutes(g);
        second = new CollectionRoutes(g);
        routes.jumpOccupied = second.jumpOccupied = g.localBridges;
    }

    LayoutResult solve() {
        int count = 0, covered = 0;
        for (int p : g.fixed) {
            if (!fits(p) || count >= chosen.length)
                return null;
            chosen[count++] = p;
            for (int d : g.cells)
                taken[p + d] = true;
            covered += g.score[p];
        }
        for (int loss = 0; loss <= targets.length - 1 && best == null && !stop(); loss++)
            visit(count, loss, covered);
        return best;
    }

    private boolean stop() {
        return best != null;
    }

    private boolean fits(int p) {
        for (int d : g.cells)
            if (taken[p + d] || omitted[p + d])
                return false;
        return true;
    }

    private boolean accessible(int n) {
        for (int i = 0; i < n; i++) {
            boolean found = false;
            for (int d : g.rim) {
                int q = chosen[i] + d;
                if (!taken[q] && g.free[q] && g.axis[q] == 0) {
                    found = true;
                    break;
                }
            }
            if (!found)
                return false;
        }
        return true;
    }

    private void visit(int n, int loss, int covered) {
        nodes++;
        int pivot = -1, min = Integer.MAX_VALUE;
        for (int i = 0; i < targets.length; i++)
            if (!taken[targets[i]] && !omitted[targets[i]]) {
                int count = 0;
                for (int p : options[i])
                    if (fits(p) && ++count >= min)
                        break;
                if (count < min) {
                    min = count;
                    pivot = i;
                    if (count == 0)
                        break;
                }
            }
        if (pivot < 0) {
            if (loss != 0 || n == 0)
                return;
            leaves++;
            if (mode < 2) {
                best = new LayoutResult();
                best.coverage = covered;
                for (int i = 0; i < n; i++)
                    best.placements.add(new int[] { g.anchorX(chosen[i]), g.anchorY(chosen[i]) });
            } else
                evaluate(n, covered);
            return;
        }
        for (int p : options[pivot])
            if (fits(p)) {
                for (int d : g.cells)
                    taken[p + d] = true;
                chosen[n] = p;
                if (mode == 0 || accessible(n + 1))
                    visit(n + 1, loss, covered + g.score[p]);
                for (int d : g.cells)
                    taken[p + d] = false;
                if (stop())
                    return;
            }
        if (loss > 0 && !stop()) {
            omitted[targets[pivot]] = true;
            visit(n, loss - 1, covered);
            omitted[targets[pivot]] = false;
        }
    }

    private void evaluate(int n, int covered) {
        int capacity = (int) Math.floor((g.beltRate + .00001f) / g.unitRate);
        if (covered > 2 * capacity)
            return;
        routes.connect(taken, null, 1, false);
        int[] order = Arrays.copyOf(chosen, n);
        boolean split = covered > capacity;
        if (split)
            Arrays.sort(order);
        for (int attempt = 0; attempt < (split ? 2 : 1); attempt++) {
            if (attempt > 0)
                routes.connect(taken, null, 1, false);
            int cut = 0, load = 0;
            for (; cut < n; cut++) {
                int p = order[attempt == 0 ? cut : n - 1 - cut];
                if (load + g.score[p] > capacity)
                    break;
                if (!routes.attach(p, true))
                    return;
                load += g.score[p];
            }
            if (covered - load > capacity)
                continue;
            if (split) {
                second.connect(taken, routes.used, 1, false);
                boolean ok = true;
                for (int i = cut; i < n; i++)
                    if (!second.attach(order[attempt == 0 ? i : n - 1 - i], true)) {
                        ok = false;
                        break;
                    }
                if (!ok)
                    continue;
            }
            LayoutResult result = new LayoutResult();
            result.coverage = covered;
            routes.record(result);
            if (split)
                second.record(result);
            result.sacrificed = routes.sacrificed + (split ? second.sacrificed : 0);
            for (int p : order)
                result.placements.add(new int[] { g.anchorX(p), g.anchorY(p) });
            if (!split)
                CapacityRouter.refine(g, result);
            if (result.links.isEmpty())
                continue;
            best = result;
            return;
        }
    }
}
