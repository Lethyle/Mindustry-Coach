/*
 * Displace a straight run inside its swept rectangle and scope successive splits by the original
 * press.
 *
 * Referenced by ConveyorEdit, EditRoutingWindow.
 */
package mod.mining;

import java.util.*;
import java.util.function.IntUnaryOperator;
import static arc.math.geom.Point2.pack;

/**
 * Slide in the rectangle swept by a straight segment. Columns follow the belt,
 * depth follows the drag. Each column can be crossed once, at any depth.
 * Two linear sweeps per column find the best entry from either direction.
 */
final class SegmentSlide {
    static final int WALL = 0, OPEN = 1, ALONG = 2, ACROSS = 3, CLEARANCE = 4;
    private static final long INF = Long.MAX_VALUE / 4;

    private final int length, depth, stride, start, finish;
    private final int[] world;
    private final byte[] cell;

    SegmentSlide(int x, int y, int dx, int dy, int length, int offset, IntUnaryOperator classify) {
        this(x, y, dx, dy, length, offset, classify, 0, 0, true);
    }

    // A staircase can enter and leave the swept strip at different depths.
    SegmentSlide(int x, int y, int dx, int dy, int length, int offset, IntUnaryOperator classify, int entry, int exit,
            boolean straight) {
        this.length = length;
        depth = Math.abs(offset);
        stride = depth + 1;
        start = entry;
        finish = length * stride + exit;
        world = new int[(length + 1) * stride];
        cell = new byte[world.length];
        int sign = Integer.signum(offset);
        for (int i = 0; i <= length; i++)
            for (int j = 0; j <= depth; j++) {
                int p = i * stride + j;
                world[p] = pack(x + i * dx + j * sign * Math.abs(dy), y + i * dy + j * sign * Math.abs(dx));
                cell[p] = (byte) (straight && j == 0 || p == start || p == finish ? OPEN
                        : classify.applyAsInt(world[p]));
            }
    }

    List<Integer> route() {
        return route(-1);
    }

    List<Integer> route(int grab) {
        int end = length * stride;
        long[] cost = new long[world.length];
        int[] parent = new int[world.length];
        Arrays.fill(cost, INF);
        cost[start] = 0;
        for (int col = 0; col <= end; col += stride) {
            if (col > 0) {
                for (int p = col; p <= col + depth; p++) {
                    int q = p - stride;
                    if ((cell[p] == OPEN || cell[p] == ALONG) && cell[q] != ACROSS && cost[q] < INF) {
                        // Favour the requested row. A short detour can still beat
                        // replacing a long stretch with protective junctions.
                        cost[p] = cost[q] + 8L * (col + depth - p) + (cell[p] == ALONG ? 3 : 0);
                        parent[p] = q;
                    }
                }
            }
            for (int p = col + 1; p <= col + depth; p++)
                relax(cost, parent, p, p - 1);
            for (int p = col + depth - 1; p >= col; p--)
                relax(cost, parent, p, p + 1);
        }
        if (cost[finish] >= INF)
            return null;
        List<Integer> path = new ArrayList<>();
        boolean moved = false;
        for (int p = finish;; p = parent[p]) {
            path.add(p);
            moved |= p % stride != 0;
            if (p == start)
                break;
        }
        if (!moved)
            return null;
        recover(path, stride);
        Collections.reverse(path);
        recover(path, -stride);
        if (grab >= 0)
            selectStretch(path, grab);
        path.replaceAll(p -> world[p]);
        return path;
    }

    // Each longitudinal edge crosses at a single depth. Clip inactive runs
    // at each contact before considering deeper splits under the same press.
    private void selectStretch(List<Integer> path, int grab) {
        int[] heights = new int[length];
        for (int i = 1; i < path.size(); i++) {
            int p = path.get(i - 1);
            if (path.get(i) == p + stride)
                heights[p / stride] = p % stride;
        }
        // Compare every split to mouse-down, never to the last frame. A long drag
        // may cross several contact depths between two consecutive mouse events.
        boolean changed = false;
        levels: for (int level = 0; level < depth; level++) {
            int first = -1, last = -1;
            for (int i = 0; i < length;) {
                if (heights[i] <= level) {
                    i++;
                    continue;
                }
                int a = i;
                while (i < length && heights[i] > level)
                    i++;
                // Turning tiles belong to one run. A press strictly
                // between runs retains both neighbours.
                if (first < 0 || grab >= a)
                    first = a;
                last = i;
                if (grab <= last)
                    break;
            }
            if (first < 0)
                break;
            // Never flatten through a wall or turn on a directional tile.
            for (int i = 0; i < length; i++) {
                if (i >= first && i < last || heights[i] <= level)
                    continue;
                int p = i * stride + level;
                if (cell[p] != OPEN || cell[p + stride] != OPEN)
                    continue levels;
            }
            for (int i = 0; i < length; i++) {
                if ((i < first || i >= last) && heights[i] > level) {
                    heights[i] = level;
                    changed = true;
                }
            }
        }
        if (!changed)
            return;
        path.clear();
        int at = start;
        path.add(at);
        for (int i = 0; i <= length; i++) {
            int target = i == length ? finish : i * stride + heights[i];
            while (at != target) {
                at += Integer.compare(target, at);
                path.add(at);
            }
            if (i < length) {
                at += stride;
                path.add(at);
            }
        }
    }

    private void relax(long[] cost, int[] parent, int p, int q) {
        if ((cell[p] != OPEN && cell[p] != ACROSS) || cell[q] == ALONG)
            return;
        long value = cost[q] + (cell[p] == ACROSS ? 4 : 1);
        if (value < cost[p]) {
            cost[p] = value;
            parent[p] = q;
        }
    }

    // Only the one-tile buffer beside a producer can be reclaimed. Never
    // wrap back around a physical obstacle, or turn on a junction.
    private void recover(List<Integer> path, int side) {
        for (int i = 1; i + 1 < path.size(); i++) {
            int p = path.get(i), back = p + side;
            if (back < 0 || back >= cell.length || path.get(i - 1) != p - 1 || path.get(i + 1) != p + 1
                    || cell[back - 1] != CLEARANCE || cell[p] != OPEN || cell[back] != OPEN)
                continue;
            int k = i;
            while (k + 1 < path.size() && path.get(k + 1) == path.get(k) + 1 && cell[path.get(k + 1) + side] == OPEN)
                k++;
            if (k == i || cell[path.get(k)] != OPEN || k + 1 == path.size() || path.get(k + 1) != path.get(k) - side)
                continue;
            int last = path.get(k);
            for (int n = i + 1; n <= k; n++)
                path.set(n, path.get(n) + side);
            path.add(k + 1, last);
            path.add(i + 1, back);
            i = k + 2;
        }
    }
}
