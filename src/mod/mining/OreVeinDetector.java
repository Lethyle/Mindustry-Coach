/*
 * Group ore tiles into deposits and resolve underlying sand candidates.
 *
 * Referenced by MiningPlanner.
 * Uses OreVein.
 */
package mod.mining;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

final class OreVeinDetector {
    // A selected overlay owns the connected sand floor at its boundary.
    // Use the same eight neighbors as deposit discovery, including diagonals.
    static java.util.Set<OreVein> underlyingSand(OreVein selected, List<OreVein> deposits, int width, int height,
            byte[] floors) {
        if (floors == null || selected.sand())
            return java.util.Collections.emptySet();
        java.util.BitSet edge = new java.util.BitSet();
        for (int p : selected.tiles) {
            if (floors[p] == 0 || floors[p] == selected.oreType)
                continue;
            int x = p % width, y = p / width;
            for (int j = Math.max(0, y - 1); j <= Math.min(height - 1, y + 1); j++)
                for (int i = Math.max(0, x - 1); i <= Math.min(width - 1, x + 1); i++) {
                    int q = j * width + i;
                    if (floors[q] == floors[p])
                        edge.set(q);
                }
        }
        if (edge.isEmpty())
            return java.util.Collections.emptySet();
        java.util.Set<OreVein> result = new java.util.HashSet<>();
        for (OreVein v : deposits)
            if (v.sand())
                for (int p : v.tiles)
                    if (edge.get(p) && floors[p] == v.oreType) {
                        result.add(v);
                        break;
                    }
        return result;
    }

    static List<OreVein> detect(int width, int height, byte[] ore) {
        int total = width * height;
        boolean[] visited = new boolean[total];
        List<OreVein> veins = new ArrayList<>();
        int[] dx = new int[] { 1, -1, 0, 0, 1, -1, 1, -1 };
        int[] dy = new int[] { 0, 0, 1, -1, 1, 1, -1, -1 };

        for (int pos = 0; pos < total; pos++) {
            int oreType = ore[pos] & 0xFF;
            if (oreType == 0)
                continue;
            if (visited[pos])
                continue;
            // BFS
            OreVein v = new OreVein();
            v.oreType = oreType;
            Deque<Integer> q = new ArrayDeque<>();
            q.add(pos);
            visited[pos] = true;
            double sx = 0, sy = 0;
            int count = 0;
            while (!q.isEmpty()) {
                int cur = q.removeFirst();
                v.tiles.add(cur);
                int cx = cur % width;
                int cy = cur / width;
                sx += cx;
                sy += cy;
                count++;
                for (int di = 0; di < dx.length; di++) {
                    int nx = cx + dx[di];
                    int ny = cy + dy[di];
                    if (nx < 0 || nx >= width || ny < 0 || ny >= height)
                        continue;
                    int npos = ny * width + nx;
                    if (visited[npos])
                        continue;
                    if ((ore[npos] & 0xFF) != oreType)
                        continue;
                    visited[npos] = true;
                    q.add(npos);
                }
            }
            v.centroidX = sx / count;
            v.centroidY = sy / count;
            veins.add(v);
        }
        return veins;
    }
}
