/*
 * Enumerate drill placements by branching on constrained ore tiles and tracking allowed loss.
 *
 * Referenced by LayoutSearch, TransportOptimizer, CoverageMemo.
 * Uses LayoutGrid, CoverageBounds, CoverageMemo.
 */
package mod.planning.layout;

import java.util.*;
import java.util.concurrent.CancellationException;

/**
 * Resumable exact-loss enumeration. Each frame branches on the least flexible
 * uncovered target. An omitted cell cannot be claimed later in that branch.
 */
final class DrillCoverageSearch {
    private final LayoutGrid g;
    private final int[][] options;
    private final int[] targets, pivot, cursor, move, loss;
    final boolean[] taken;
    private final boolean[] omitted;
    final int[] chosen;
    long nodes;
    boolean finished;
    int count, depth, misses, initialLoss;
    private final int[][] covering;
    private final int[] conflicts, remaining;

    // Replay only exposes the same chosen footprints and occupancy to routing.
    void restore(int[] placement) {
        Arrays.fill(taken, false);
        count = 0;
        for (int p : placement)
            place(p);
    }

    // A footprint is legal exactly when no occupied or omitted cell intersects it.
    private void block(int cell, int delta) {
        for (int p : covering[cell]) {
            int before = conflicts[p];
            conflicts[p] += delta;
            if (before == 0 || conflicts[p] == 0)
                for (int d : g.cells)
                    remaining[p + d] -= delta;
        }
    }

    DrillCoverageSearch(LayoutGrid grid) {
        this(grid, java.util.stream.IntStream.range(0, grid.size).filter(p -> grid.target[p]).toArray());
        initialLoss = misses = loss[0] = CoverageBounds.minimumLoss(g, targets);
    }

    DrillCoverageSearch(LayoutGrid grid, int[] subset) {
        g = grid;
        witness = new int[g.size];
        taken = new boolean[g.size];
        omitted = new boolean[g.size];
        targets = subset;
        optionsForBound = new boolean[g.size];
        for (int q : subset)
            optionsForBound[q] = true;
        if (grid.bridgeRange == 0 && subset.length > 0) {
            double cx = Arrays.stream(subset).map(g::x).average().getAsDouble();
            double cy = Arrays.stream(subset).map(g::y).average().getAsDouble();
            int[] sorted = Arrays.stream(subset).boxed()
                    .sorted(Comparator.comparingDouble(p -> Math.abs(g.x(p) - cx) + Math.abs(g.y(p) - cy)))
                    .mapToInt(Integer::intValue).toArray();
            System.arraycopy(sorted, 0, targets, 0, targets.length);
        }
        int n = targets.length + 1;
        pivot = new int[n];
        cursor = new int[n];
        move = new int[n];
        loss = new int[n];
        chosen = new int[n + g.fixed.size()];
        options = new int[targets.length][];
        covering = CoverageMemo.footprints(g);
        conflicts = new int[g.size];
        remaining = new int[g.size];
        for (int i = 0; i < g.size; i++)
            remaining[i] = covering[i].length;
        for (int i = 0; i < targets.length; i++)
            options[i] = covering[targets[i]];
        for (int p : g.fixed) {
            if (!fits(p)) {
                finished = true;
                return;
            }
            place(p);
            for (int d : g.cells)
                block(p + d, 1);
        }
        pivot[0] = -1;
    }

    private void place(int p) {
        chosen[count++] = p;
        for (int d : g.cells)
            taken[p + d] = true;
    }

    private boolean fits(int p) {
        for (int d : g.cells)
            if (taken[p + d] || omitted[p + d])
                return false;
        return true;
    }

    // When dense packings trap the interior, leave one belt lane per
    // double row of drills. Try every offset on each axis deterministically.
    void laneSeed(int axis, int phase, TransportOptimizer optimizer) {
        if (finished)
            return;
        // The fallback reuses this workspace for each independent seed.
        if (!g.fixed.isEmpty())
            throw new IllegalStateException("Lane seeds require an empty site");
        count = 0;
        Arrays.fill(taken, false);
        int period = 2 * g.side + 1;
        int shift = phase / period;
        int n = g.candidates.size();
        outer: for (int index = 0; index < n; index++) {
            int p = g.candidates.get((index + shift * Math.max(1, n / 9)) % n);
            if (!fits(p))
                continue;
            for (int d : g.cells) {
                int coordinate = axis == 0 ? g.x(p + d) : g.y(p + d);
                if (Math.floorMod(coordinate, period) == phase % period)
                    continue outer;
            }
            place(p);
            if (!accessible() || !openLanes(true)) {
                count--;
                for (int d : g.cells)
                    taken[p + d] = false;
            }
        }
        for (int p : g.candidates) {
            if (!fits(p))
                continue;
            place(p);
            if (!accessible() || !openLanes(true)) {
                count--;
                for (int d : g.cells)
                    taken[p + d] = false;
            }
        }
        int coverage = 0;
        for (int i = 0; i < count; i++)
            coverage += g.score[chosen[i]];
        // A slightly smaller packing can deliver more when the best one stalls.
        if (count > 0 && (optimizer.best == null
                || (optimizer.best.coverage - coverage) * g.unitRate <= optimizer.best.overload + .00001f))
            optimizer.evaluate(this, coverage);
    }

    private int[] reached, workQueue;
    private int stamp;

    // A free rim cell can be a sealed pocket. Flood from the outside of
    // the drill cluster and from any existing sinks inside it.
    private boolean openLanes() {
        return openLanes(false);
    }

    // Row seeds must keep their service lanes open even when later routing
    // can bridge a gap. Exact search can still explore enclosed collectors.
    private boolean openLanes(boolean rowSeed) {
        if ((!rowSeed && g.bridgeRange > 0) || !g.requireRoute)
            return true;
        if (reached == null) {
            reached = new int[g.size];
            workQueue = new int[g.size];
        }
        stamp++;
        int left = g.width, right = 0, bottom = g.height, top = 0;
        for (int i = 0; i < count; i++) {
            int p = chosen[i];
            left = Math.min(left, p % g.width - 1);
            right = Math.max(right, p % g.width + g.side);
            bottom = Math.min(bottom, p / g.width - 1);
            top = Math.max(top, p / g.width + g.side);
        }
        int n = 0;
        for (int y = bottom; y <= top; y++)
            for (int x = left; x <= right; x++) {
                int p = y * g.width + x;
                if (g.destination[p] || g.residual[p] > 0
                        || ((x == left || x == right || y == bottom || y == top) && g.free[p])) {
                    workQueue[n++] = p;
                    reached[p] = stamp;
                }
            }
        for (int j = 0; j < n; j++) {
            int p = workQueue[j];
            for (int d = 0; d < 4; d++) {
                int q = p + (d == 0 ? 1 : d == 1 ? -1 : d == 2 ? g.width : -g.width);
                if (q < 0 || q >= g.size || reached[q] == stamp || taken[q] || !g.free[q] || q % g.width < left
                        || q % g.width > right || q / g.width < bottom || q / g.width > top)
                    continue;
                reached[q] = stamp;
                workQueue[n++] = q;
            }
        }
        outer: for (int i = 0; i < count; i++) {
            if (g.connected[chosen[i]])
                continue;
            for (int d : g.rim)
                if (reached[chosen[i] + d] == stamp)
                    continue outer;
            return false;
        }
        return true;
    }

    private final boolean[] optionsForBound;
    private int[] claimed;
    private int generation;
    private final int[] witness;

    // Each disjoint set of ore-only outlets costs at least one uncovered tile.
    private boolean outletBudget(int remaining) {
        if (claimed == null)
            claimed = new int[g.size];
        generation++;
        outer: for (int i = 0; i < count; i++) {
            int p = chosen[i];
            if (g.connected[p])
                continue;
            for (int d : g.rim) {
                int q = p + d;
                if (!taken[q] && (g.destination[q] || g.residual[q] > 0 || g.free[q] && g.axis[q] == 0)
                        && (!optionsForBound[q] || omitted[q] || claimed[q] == generation))
                    continue outer;
            }
            if (--remaining < 0)
                return false;
            for (int d : g.rim)
                claimed[p + d] = generation;
        }
        return true;
    }

    private boolean accessible() {
        for (int i = 0; i < count; i++) {
            int p = chosen[i];
            if (g.connected[p])
                continue;
            // Backtracking can free an old outlet. A cached witness stays valid
            // exactly while its tile is free, even across sibling branches.
            if (witness[p] != 0 && !taken[witness[p]])
                continue;
            boolean found = false;
            for (int d : g.rim) {
                int q = p + d;
                if (!taken[q] && (g.destination[q] || g.residual[q] > 0 || g.free[q] && g.axis[q] == 0)) {
                    witness[p] = q;
                    found = true;
                    break;
                }
            }
            if (!found)
                return false;
        }
        return true;
    }

    private void back() {
        if (depth == 0) {
            if (++misses >= targets.length)
                finished = true;
            loss[0] = misses;
            pivot[0] = -1;
        } else {
            int p = move[depth--];
            if (p < 0) {
                omitted[-p] = false;
                block(-p, -1);
            } else {
                for (int d : g.cells) {
                    block(p + d, -1);
                    taken[p + d] = false;
                }
                count--;
            }
        }
    }

    // A yielded witness remains valid until the next advance.
    boolean advance(int work) {
        long started = System.nanoTime();
        try {
            while (!finished && work-- > 0) {
                if (Thread.currentThread().isInterrupted())
                    throw new CancellationException();
                if (pivot[depth] == -2) {
                    back();
                    continue;
                }
                if (pivot[depth] == -1) {
                    nodes++;
                    int k = -1, min = Integer.MAX_VALUE, forced = 0;
                    for (int i = 0; i < targets.length; i++) {
                        int t = targets[i];
                        if (taken[t] || omitted[t])
                            continue;
                        int possible = remaining[t];
                        if (possible == 0 && ++forced > loss[depth])
                            break;
                        if (possible < min) {
                            k = i;
                            min = possible;
                        }
                    }
                    if (forced > loss[depth]) {
                        SearchAudit.count("lossBound");
                        back();
                        continue;
                    }
                    if (k < 0) {
                        pivot[depth] = -2;
                        if (loss[depth] == 0 && count > 0) {
                            if (openLanes()) {
                                SearchAudit.count("complete");
                                return true;
                            }
                            SearchAudit.count("closedLeaf");
                        }
                        continue;
                    }
                    pivot[depth] = k;
                    cursor[depth] = 0;
                }
                int k = pivot[depth], p = 0;
                while (cursor[depth] < options[k].length) {
                    int a = options[k][cursor[depth]++];
                    if (conflicts[a] == 0) {
                        p = a;
                        break;
                    }
                }
                if (p != 0) {
                    place(p);
                    // Inspect provisional occupancy before changing the reverse index.
                    // Failed moves need no conflict propagation or later undo.
                    String failure = !accessible() ? "inaccessible"
                            : !outletBudget(loss[depth]) ? "outletBound"
                                    : count % 4 == 0 && !openLanes() ? "closedBranch" : null;
                    if (failure != null) {
                        SearchAudit.count(failure);
                        SearchAudit.rejected(depth);

                        for (int cell : g.cells)
                            taken[p + cell] = false;
                        count--;
                        continue;
                    }
                    for (int d : g.cells)
                        block(p + d, 1);
                } else if (loss[depth] > 0 && cursor[depth] == options[k].length) {
                    cursor[depth]++;
                    p = -targets[k];
                    omitted[-p] = true;
                    block(-p, 1);
                } else {
                    back();
                    continue;
                }
                depth++;
                move[depth] = p;
                pivot[depth] = -1;
                loss[depth] = loss[depth - 1] - (p < 0 ? 1 : 0);

            }
            return false;
        } finally {
            mod.planning.PlanTiming.record("coverage", System.nanoTime() - started);
        }
    }
}
