package mod.mining;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

final class OreVeinDetector {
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
