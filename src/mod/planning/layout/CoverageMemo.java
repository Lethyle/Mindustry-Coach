/*
 * Cache placement search slices without sharing route decisions between candidates.
 *
 * Referenced by LayoutSearch, DrillCoverageSearch.
 * Uses DrillCoverageSearch, LayoutGrid.
 */
package mod.planning.layout;

import java.util.*;

/**
 * Replay geometric search slices only. Every routing decision stays with the
 * current optimizer.
 */
final class CoverageMemo {
    private static final int chunk = 2048;
    private static final Map<List<?>, List<Slice>> cache = new LinkedHashMap<>(16, .75f, true);
    // Reverse indices depend on ordered candidate geometry alone. Reuse across
    // bridge settings, loss bounds and the independent lane seed workspace.
    private static final Map<List<?>, int[][]> indices = new LinkedHashMap<>(16, .75f, true);

    static int[][] footprints(LayoutGrid g) {
        // Oversized searches still build the index but skip retaining it across solves.
        List<?> key = g.size <= 16384 && g.candidates.size() <= 2048
                ? Arrays.asList(g.width, g.height, g.side, new ArrayList<>(g.candidates))
                : null;
        if (key != null) {
            synchronized (indices) {
                int[][] previous = indices.get(key);
                if (previous != null)
                    return previous;
            }
        }
        int[] sizes = new int[g.size], empty = new int[0];
        for (int p : g.candidates)
            for (int d : g.cells)
                sizes[p + d]++;
        int[][] index = new int[g.size][];
        for (int i = 0; i < g.size; i++)
            index[i] = sizes[i] == 0 ? empty : new int[sizes[i]];
        Arrays.fill(sizes, 0);
        for (int p : g.candidates)
            for (int d : g.cells)
                index[p + d][sizes[p + d]++] = p;
        if (key != null) {
            synchronized (indices) {
                indices.put(key, index);
                if (indices.size() > 16)
                    indices.remove(indices.keySet().iterator().next());
            }
        }
        return index;
    }

    private final List<?> key;
    private final List<Slice> slices = new ArrayList<>();
    private int cursor, available;

    private static final class Slice {
        final long nodes;
        final int misses;
        final boolean finished;
        final int[] placement;

        Slice(DrillCoverageSearch s, boolean found) {
            nodes = s.nodes;
            misses = s.misses;
            finished = s.finished;
            placement = found ? Arrays.copyOf(s.chosen, s.count) : null;
        }
    }

    CoverageMemo(LayoutGrid g) {
        // Only these masks affect geometric feasibility. Bridge-enabled searches use
        // different target ordering and may accept enclosed lanes.
        if (!g.fixed.isEmpty() || g.size > 16384 || !g.requireRoute) {
            key = null;
            return;
        }
        BitSet masks = new BitSet();
        for (int p = 0; p < g.size; p++) {
            if (g.target[p])
                masks.set(p);
            if (g.free[p])
                masks.set(p + g.size);
            if (g.destination[p])
                masks.set(p + 2 * g.size);
            if (g.connected[p])
                masks.set(p + 3 * g.size);
            if (g.axis[p] != 0)
                masks.set(p + 4 * g.size);
            if (g.residual[p] > 0)
                masks.set(p + 5 * g.size);
        }
        key = Arrays.asList(g.width, g.height, g.left, g.bottom, g.side, g.offset, g.bridgeRange,
                new ArrayList<>(g.candidates), masks);
        synchronized (cache) {
            List<Slice> previous = cache.get(key);
            if (previous != null)
                slices.addAll(previous);
            available = slices.size();
        }
    }

    boolean next(DrillCoverageSearch s) {
        if (key == null)
            return s.advance(chunk);
        if (Thread.currentThread().isInterrupted())
            throw new java.util.concurrent.CancellationException();
        if (cursor < available) {
            SearchAudit.count("memoSlice");
            Slice step = slices.get(cursor++);
            s.nodes = step.nodes;
            s.misses = step.misses;
            s.finished = step.finished;
            if (step.placement != null)
                s.restore(step.placement);
            return step.placement != null;
        }
        return compute(s);
    }

    private boolean compute(DrillCoverageSearch s) {
        if (cursor != 0) {
            // New routing constraints can request more than the cached prefix.
            // Reconstruct the exact traversal state once before extending it.
            s.restore(new int[0]);
            s.nodes = 0;
            s.misses = s.initialLoss;
            for (int i = 0; i < cursor; i++)
                s.advance(chunk);
            cursor = available = 0;
        }
        boolean found = s.advance(chunk);
        slices.add(new Slice(s, found));
        return found;
    }

    void save() {
        if (key == null || cursor != 0 || slices.size() < 8 || slices.size() > 600)
            return;
        synchronized (cache) {
            List<Slice> old = cache.get(key);
            if (old == null || old.size() < slices.size())
                cache.put(key, slices);
            if (cache.size() > 16)
                cache.remove(cache.keySet().iterator().next());
        }
    }
}
