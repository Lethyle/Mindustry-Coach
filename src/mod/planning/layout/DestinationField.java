/*
 * Compute reverse distances from destination footprints to guide delivery search.
 *
 * Referenced by MiningPlanner, RouteNeighbors, MiningModules.
 */
package mod.planning.layout;

import java.util.*;

/**
 * One reverse flood from all delivery footprints. Distances are walking
 * estimates for discovery, never a feasibility test for bridges or existing
 * routes.
 */
public final class DestinationField {
    private final int width;
    private final int[] next, distance, group;
    private final int[] directions;
    private final int[] bounds;

    public DestinationField(int w, boolean[] target, byte[] blocked) {
        width = w;
        directions = new int[] { 1, w, -1, -w };
        int n = target.length;
        next = new int[n];
        group = new int[n];
        distance = new int[n];
        Arrays.fill(distance, Integer.MAX_VALUE);
        bounds = new int[] { w, n / w, 0, 0 };
        int[] queue = new int[n];
        int tail = 0;
        // Flood each edge-connected footprint. Never fill gaps or diagonal seams.
        for (int p = 0; p < n; p++)
            if (target[p] && group[p] == 0) {
                int head = tail;
                queue[tail++] = p;
                group[p] = p + 1;
                while (head < tail) {
                    int u = queue[head++];
                    include(bounds, u);
                    distance[u] = 0;
                    for (int d : directions) {
                        int q = u + d;
                        if (adjacent(u, q) && target[q] && group[q] == 0) {
                            group[q] = p + 1;
                            queue[tail++] = q;
                        }
                    }
                }
            }
        for (int head = 0; head < tail; head++) {
            int u = queue[head];
            for (int d : directions) {
                int q = u + d;
                if (adjacent(u, q) && blocked[q] == 0 && distance[q] == Integer.MAX_VALUE) {
                    next[q] = u;
                    group[q] = group[u];
                    distance[q] = distance[u] + 1;
                    queue[tail++] = q;
                }
            }
        }
    }

    private boolean adjacent(int p, int q) {
        return q >= 0 && q < distance.length && Math.abs(q % width - p % width) + Math.abs(q / width - p / width) == 1;
    }

    private void include(int[] b, int p) {
        b[0] = Math.min(b[0], p % width);
        b[1] = Math.min(b[1], p / width);
        b[2] = Math.max(b[2], p % width);
        b[3] = Math.max(b[3], p / width);
    }

    public int closest(List<Integer> tiles) {
        int best = tiles.get(0);
        for (int p : tiles)
            if (distance[p] < distance[best])
                best = p;
        return best;
    }

    public int distance(int p) {
        return distance[p];
    }

    public int group(int p) {
        return group[p];
    }

    public int[] window(List<Integer> tiles) {
        int[] b = bounds.clone();
        for (int p : tiles) {
            include(b, p);
            while (distance[p] > 0 && distance[p] != Integer.MAX_VALUE) {
                p = next[p];
                include(b, p);
            }
        }
        return b;
    }

    public boolean interacts(int a, int b) {
        if (group[a] == group[b])
            return true;
        // Adjacent corridors may compete even if they lead to separate cores.
        for (int p = a; distance[p] > 0 && distance[p] != Integer.MAX_VALUE; p = next[p])
            for (int d : directions)
                if (adjacent(p, p + d) && group[p + d] == group[b])
                    return true;
        return false;
    }
}
