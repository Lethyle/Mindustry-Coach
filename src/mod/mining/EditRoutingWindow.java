/*
 * Search a bounded tile grid for a gesture using the editor's live crossing and clearance rules.
 *
 * Referenced by ConveyorEdit.
 * Uses ConveyorEdit, SegmentSlide, LayoutGrid.
 */
package mod.mining;

import arc.math.geom.Point2;
import java.util.*;
import mindustry.content.Blocks;
import mod.planning.layout.*;
import mod.planning.layout.ProductionGraph.Link;
import static arc.math.geom.Point2.pack;

final class EditRoutingWindow extends LayoutGrid {
    private final ConveyorEdit edit;
    final int[] prev;
    Set<Integer> openRun = Collections.emptySet();
    final Set<Integer> forbidden = new HashSet<>();

    EditRoutingWindow(ConveyorEdit edit, int x, int y, int right, int top) {
        super(x - 1, y - 1, right - x + 3, top - y + 3, 1, 0);
        this.edit = edit;
        prev = new int[size];
        for (int j = 1; j < height - 1; j++)
            Arrays.fill(free, j * width + 1, j * width + width - 1, true);
    }

    int index(int p) {
        return (Point2.y(p) - bottom) * width + Point2.x(p) - left;
    }

    int world(int p) {
        return pack(x(p), y(p));
    }

    final boolean canCross = MiningDemand.available(Blocks.junction);

    final Set<Integer> checked = new HashSet<>();

    boolean passable(int tile) {
        if (openRun.contains(tile) || edit.free(tile))
            return true;
        if (!canCross)
            return false;
        int p = index(tile);
        if (checked.add(tile)) {
            int cell = edit.slideCell(tile, false, true);
            axis[p] = cell == SegmentSlide.ALONG ? 1 : cell == SegmentSlide.ACROSS ? width : 0;
            junction[p] = axis[p] > 0;
            protectedTiles[p] = junction[p];
        }
        return junction[p];
    }

    // A validated inlet feeds the adjacent building.
    void reserveInlet(int tile) {
        if (checked.remove(tile)) {
            int p = index(tile);
            axis[p] = 0;
            junction[p] = protectedTiles[p] = false;
        }
    }

    boolean crossing(int tile) {
        int x = Point2.x(tile) - left, y = Point2.y(tile) - bottom;
        return x > 0 && y > 0 && x < width - 1 && y < height - 1 && junction[index(tile)];
    }

    List<Integer> route(int from, int to, boolean building) {
        return route(from, to, building, true);
    }

    List<Integer> route(int from, int to, boolean building, boolean crossings) {
        int start = index(from), goal = index(to);
        int left = building ? edit.target().left : x(goal), bottom = building ? edit.target().bottom : y(goal);
        int side = building ? edit.target().size : 1;
        int end = RouteCoordination.path(this, start, 0, prev, false, p -> {
            int tile = world(p);
            return !forbidden.contains(tile)
                    && (crossings ? passable(tile) : openRun.contains(tile) || edit.free(tile));
        }, p -> building ? edit.target().inside(x(p), y(p)) : p == goal,
                p -> Math.max(0, Math.max(left - x(p), x(p) - left - side + 1))
                        + Math.max(0, Math.max(bottom - y(p), y(p) - bottom - side + 1)),
                null, true);
        if (end < 0)
            return null;
        var result = new ArrayList<Integer>();
        for (int p = end;; p = prev[p]) {
            result.add(world(p));
            if (p == start)
                break;
        }
        Collections.reverse(result);
        return result;
    }

    List<Integer> reconnect(int cursor, boolean reverse, boolean building) {
        var order = new ArrayList<>(edit.replaced);
        if (reverse)
            Collections.reverse(order);
        int best = Integer.MAX_VALUE, at = 0;
        for (int i = 0; i < order.size(); i++) {
            Link e = order.get(i);
            int dist = Math.abs(e.x - Point2.x(cursor)) + Math.abs(e.y - Point2.y(cursor));
            if (e.x <= left || e.y <= bottom || e.x >= left + width - 1 || e.y >= bottom + height - 1
                    || forbidden.contains(ConveyorEdit.key(e)))
                continue;
            if (dist < best) {
                at = i;
                best = dist;
            }
        }
        if (best == Integer.MAX_VALUE)
            return null;
        var keep = new ArrayList<Integer>();
        for (int i = 0; i < at; i++)
            keep.add(ConveyorEdit.key(order.get(i)));
        forbidden.addAll(keep);
        var leg = ConveyorEdit.key(order.get(at)) == cursor ? new ArrayList<>(Collections.singletonList(cursor))
                : route(ConveyorEdit.key(order.get(at)), cursor, building);
        forbidden.removeAll(keep);
        if (leg == null)
            return null;
        keep.addAll(leg);
        if (reverse)
            Collections.reverse(keep);
        return keep;
    }

    List<Integer> throughWaypoint(int from, int cursor, int end) {
        List<Integer> tiles = null;
        if (edit.handoff != null && edit.first == edit.origin) {
            forbidden.add(from);
            tiles = reconnect(cursor, true, false);
            if (tiles != null) {
                tiles.add(end);
                forbidden.clear();
                forbidden.addAll(tiles);
                var head = route(from, cursor, false);
                if (head == null)
                    tiles = null;
                else
                    tiles.addAll(0, head.subList(0, head.size() - 1));
            }
        }
        for (int pass = 0, tries = tiles == null ? 2 : 0; pass < tries; pass++) {
            forbidden.clear();
            int a = pass == 0 ? from : end, b = pass == 0 ? end : from;
            forbidden.add(b);
            var leg = route(a, cursor, false);
            if (leg == null)
                continue;
            forbidden.clear();
            forbidden.addAll(leg);
            var tail = route(cursor, b, false);
            if (tail == null)
                continue;
            leg.addAll(tail.subList(1, tail.size()));
            if (pass == 1)
                Collections.reverse(leg);
            if (tiles == null || leg.size() < tiles.size())
                tiles = leg;
        }
        return tiles;
    }
}
