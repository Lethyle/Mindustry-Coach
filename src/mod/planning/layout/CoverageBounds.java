/*
 * Bound attainable ore coverage by grouping targets with overlapping drill footprints.
 *
 * Referenced by DrillCoverageSearch.
 * Uses DrillCoverageSearch, LayoutGrid.
 */
package mod.planning.layout;

import java.util.*;

/**
 * Targets sharing a possible footprint belong to the same component. Solving
 * each alone relaxes cross-component outlet conflicts, giving a safe lower
 * bound on lost coverage. The joint search still enforces those conflicts.
 */
final class CoverageBounds {
    private static int root(int[] parent, int p) {
        while (parent[p] != p) {
            parent[p] = parent[parent[p]];
            p = parent[p];
        }
        return p;
    }

    static int minimumLoss(LayoutGrid g, int[] targets) {
        if (!g.fixed.isEmpty() || targets.length < 2)
            return 0;
        int[] parent = new int[g.size];
        for (int p : targets)
            parent[p] = p;
        for (int p : g.candidates) {
            int group = -1;
            for (int d : g.cells)
                if (g.target[p + d]) {
                    int t = root(parent, p + d);
                    if (group < 0)
                        group = t;
                    else
                        parent[t] = group;
                }
        }
        Map<Integer, List<Integer>> parts = new LinkedHashMap<>();
        for (int p : targets)
            parts.computeIfAbsent(root(parent, p), unused -> new ArrayList<>()).add(p);
        if (parts.size() == 1)
            return 0;
        int loss = 0;
        for (var part : parts.values()) {
            if (part.size() == 1)
                continue;
            DrillCoverageSearch local = new DrillCoverageSearch(g, part.stream().mapToInt(Integer::intValue).toArray());
            // Only completed loss levels count. Skipping an expensive bound
            // merely leaves more work for the joint search.
            local.advance(8192);
            loss += local.misses;
        }
        return loss;
    }
}
