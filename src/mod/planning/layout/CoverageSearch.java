package mod.planning.layout;

import java.util.*;
import java.util.concurrent.CancellationException;

/**
 * Resumable exact-loss enumeration. Each frame branches on the least flexible
 * uncovered target. An omitted cell cannot be claimed later in that branch.
 */
final class CoverageSearch {
    private final LayoutGrid g;
    private final int[][] options;
    private final int[] targets, pivot, cursor, move, loss;
    final boolean[] taken;
    private final boolean[] omitted;
    final int[] chosen;
    int count, depth, misses;
    long nodes;
    boolean finished;

    CoverageSearch(LayoutGrid grid) {
        this(grid, java.util.stream.IntStream.range(0, grid.size).filter(p -> grid.target[p]).toArray());
        misses = loss[0] = CoverageBounds.minimumLoss(g, targets);
    }

    CoverageSearch(LayoutGrid grid, int[] subset) {
        g = grid;
        taken = new boolean[g.size];
        omitted = new boolean[g.size];
        targets = subset;
        int n = targets.length + 1;
        pivot = new int[n];
        cursor = new int[n];
        move = new int[n];
        loss = new int[n];
        chosen = new int[n + g.fixed.size()];
        options = new int[targets.length][];
        // Index placements by target once instead of scanning the entire candidate list
        // per node.
        int[] sizes = new int[g.size];
        for (int p : g.candidates)
            for (int d : g.cells)
                sizes[p + d]++;
        int[][] index = new int[g.size][];
        for (int i = 0; i < targets.length; i++)
            options[i] = index[targets[i]] = new int[sizes[targets[i]]];
        Arrays.fill(sizes, 0);
        for (int p : g.candidates)
            for (int d : g.cells)
                if (index[p + d] != null)
                    index[p + d][sizes[p + d]++] = p;
        for (int p : g.fixed) {
            if (!fits(p)) {
                finished = true;
                return;
            }
            place(p);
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

    private boolean accessible() {
        for (int i = 0; i < count; i++) {
            int p = chosen[i];
            if (g.connected[p])
                continue;
            boolean found = false;
            for (int d : g.rim) {
                int q = p + d;
                if (!taken[q] && (g.destination[q] || g.free[q] && g.axis[q] == 0)) {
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
            if (p < 0)
                omitted[-p] = false;
            else {
                count--;
                for (int d : g.cells)
                    taken[p + d] = false;
            }
        }
    }

    // A yielded witness remains valid until the next advance.
    boolean advance(int work) {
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
                    int possible = 0;
                    for (int p : options[i])
                        if (fits(p) && ++possible >= min)
                            break;
                    if (possible == 0 && ++forced > loss[depth])
                        break;
                    if (possible < min) {
                        k = i;
                        min = possible;
                    }
                }
                if (forced > loss[depth]) {
                    back();
                    continue;
                }
                if (k < 0) {
                    pivot[depth] = -2;
                    if (loss[depth] == 0 && count > 0)
                        return true;
                    continue;
                }
                pivot[depth] = k;
                cursor[depth] = 0;
            }
            int k = pivot[depth], p = 0;
            while (cursor[depth] < options[k].length) {
                int a = options[k][cursor[depth]++];
                if (fits(a)) {
                    p = a;
                    break;
                }
            }
            if (p != 0)
                place(p);
            else if (loss[depth] > 0 && cursor[depth] == options[k].length) {
                cursor[depth]++;
                p = -targets[k];
                omitted[-p] = true;
            } else {
                back();
                continue;
            }
            depth++;
            move[depth] = p;
            pivot[depth] = -1;
            loss[depth] = loss[depth - 1] - (p < 0 ? 1 : 0);
            if (p > 0 && !accessible())
                back();
        }
        return false;
    }
}
