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
    private final Map<Integer, int[]> footprints = new LinkedHashMap<>();

    public DestinationField(int w, boolean[] target, byte[] blocked) {
        width = w;
        directions = new int[] { 1, w, -1, -w };
        int n = target.length;
        next = new int[n];
        group = new int[n];
        distance = new int[n];
        Arrays.fill(distance, Integer.MAX_VALUE);

        int[] queue = new int[n];
        int tail = 0;
        // Flood each edge-connected footprint. Never fill gaps or diagonal seams.
        for (int p = 0; p < n; p++)
            if (target[p] && group[p] == 0) {
                int[] bounds = { w, n / w, 0, 0 };
                footprints.put(p + 1, bounds);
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

    // Keep the search radius independent of the current set of working belts.
    // A later connection inside it can open an entirely new handoff.
    public static final class Access {
        private final int left, bottom, right, top, walk;

        private Access(int[] bounds, int distance) {
            left = bounds[0];
            bottom = bounds[1];
            right = bounds[2];
            top = bounds[3];
            walk = distance;
        }

        public boolean reachable() {
            return walk != Integer.MAX_VALUE;
        }

        boolean reaches(int x1, int y1, int x2, int y2) {
            int dx = Math.max(0, Math.max(x1 - right, left - x2));
            int dy = Math.max(0, Math.max(y1 - top, bottom - y2));
            return dx + dy <= walk;
        }

        boolean contains(int x, int y) {
            return reaches(x, y, x, y);
        }
    }

    public Access access(List<Integer> tiles) {
        int[] b = { width, distance.length / width, 0, 0 };
        for (int p : tiles)
            include(b, p);
        return new Access(b, distance[closest(tiles)]);
    }

    public int[] window(List<Integer> tiles) {
        return window(tiles, access(tiles));
    }

    public int[] window(List<Integer> tiles, Access source) {
        int[] b = { source.left, source.bottom, source.right, source.top };
        // Keep the entire footprint of each plausible shortcut. A bridge can
        // cross a wall, so walking distance alone cannot rule out a closer core.
        for (var entry : footprints.entrySet()) {
            int[] goal = entry.getValue();
            if (source.reaches(goal[0], goal[1], goal[2], goal[3])
                    || tiles.stream().anyMatch(t -> group[t] == entry.getKey())) {
                include(b, goal[1] * width + goal[0]);
                include(b, goal[3] * width + goal[2]);
            }
        }
        for (int p : tiles) {
            while (distance[p] > 0 && distance[p] != Integer.MAX_VALUE) {
                p = next[p];
                include(b, p);
            }
        }
        return b;
    }

    public boolean multiple() {
        return footprints.size() > 1;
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
