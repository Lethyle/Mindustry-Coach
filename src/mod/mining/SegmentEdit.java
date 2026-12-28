/*
 * Extend straight runs over redundant corners and reconnect valid displaced paths.
 *
 * Referenced by ConveyorEdit.
 * Uses SegmentSlide, ConveyorEdit, PlacementRules.
 */
package mod.mining;

import arc.math.geom.Point2;
import java.util.*;
import mindustry.content.Blocks;
import mindustry.world.*;
import mod.planning.*;
import mod.planning.layout.*;
import mod.planning.layout.ProductionGraph.Link;
import static arc.math.geom.Point2.pack;
import static mod.mining.ConveyorEdit.*;

final class SegmentEdit {
    private final ConveyorEdit edit;

    SegmentEdit(ConveyorEdit edit) {
        this.edit = edit;
    }

    boolean slideFree(int pos) {
        return edit.free(pos, edit.local && edit.handoff == null);
    }

    // Absorb a neighbouring parallel run only once its connecting leg
    // has shrunk to zero. Stop at a reversal or an untouched outer bend.
    private Link extend(Link edge, boolean upstream, boolean vertical, int target) {
        Link result = edge, outer = edge;
        int start = vertical ? edge.x : edge.y;
        int sign = Integer.signum(target - start);
        int limit = Math.abs(target - start), furthest = 0;
        // A short reverse step at the core can lead back into the same
        // staircase. Look past it, but never cross a return leg or a merge.
        Link e = edge;
        for (int i = 0; i < edit.replaced.size(); i++) {
            e = upstream ? edit.incoming.get(key(e)) : edit.edges.get(next(e));
            if (e == null || !edit.replaced.contains(e))
                break;
            if ((e.x == e.tx) != vertical)
                continue;
            if (!edit.parallel(e))
                break;
            int depth = ((vertical ? e.x : e.y) - start) * sign;
            if (depth > limit || depth < furthest && furthest > 0)
                return result;
            outer = e;
            if (depth >= furthest) {
                furthest = depth;
                result = e;
            }
        }
        // If the far connector continues away from the mouse, it can
        // lengthen directly instead of retaining intermediate little steps.
        int anchor = upstream ? (vertical ? edit.first.x : edit.first.y) : (vertical ? edit.last.tx : edit.last.ty);
        int other = vertical ? outer.x : outer.y;
        return (anchor - other) * sign < 0 && (other - start) * sign < 0 ? outer : result;
    }

    List<Integer> slideRun(Delivery dest) {
        var straight = edit.segment();
        if (straight.isEmpty())
            return null;
        Link a = straight.get(0), b = straight.get(straight.size() - 1);
        boolean vertical = edit.origin.x == edit.origin.tx;
        int dx = vertical ? dest.x - a.x : 0, dy = vertical ? 0 : dest.y - a.y;
        if (dx == 0 && dy == 0)
            return null;
        if (edit.sliding() && !edit.restricted) {
            int at = vertical ? dest.x : dest.y;
            Link head = extend(a, true, vertical, at), tail = extend(b, false, vertical, at);
            if (head != a || tail != b) {
                var joined = joinSlide(head, tail,
                        Arrays.asList(pack(vertical ? at : head.x, vertical ? head.y : at),
                                pack(vertical ? at : tail.tx, vertical ? tail.ty : at), next(tail)),
                        MiningDemand.available(Blocks.junction));
                if (joined != null)
                    return joined;
                // Keep the entire swept staircase when one end hits terrain.
                // The old single-leg fallback produced a long hairpin here.
                int baseLine = vertical ? a.x : a.y;
                int left = vertical ? head.x : head.y, right = vertical ? tail.tx : tail.ty;
                baseLine = at < baseLine ? Math.max(baseLine, Math.max(left, right))
                        : Math.min(baseLine, Math.min(left, right));
                int length = Math.abs(vertical ? tail.ty - head.y : tail.tx - head.x);
                int startDepth = Math.abs((vertical ? head.x : head.y) - baseLine);
                int endDepth = Math.abs((vertical ? tail.tx : tail.ty) - baseLine);
                for (int pass = MiningDemand.available(Blocks.junction) ? 1 : 0; pass >= 0; pass--) {
                    boolean cross = pass == 1;
                    var strip = new SegmentSlide(vertical ? baseLine : head.x, vertical ? head.y : baseLine, a.tx - a.x,
                            a.ty - a.y, length, at - baseLine, p -> edit.slideCell(p, vertical, cross), startDepth,
                            endDepth, false);
                    var path = strip.route();
                    if (path != null && (joined = joinSlide(head, tail, path, cross)) != null)
                        return joined;
                }
            }
        }
        return joinSlide(a, b, Arrays.asList(pack(a.x + dx, a.y + dy), pack(b.tx + dx, b.ty + dy), next(b)), false);
    }

    List<Integer> bendSlide(Delivery dest, boolean allowJunction) {
        var straight = edit.segment();
        if (straight.isEmpty())
            return null;
        Link a = straight.get(0), b = straight.get(straight.size() - 1);
        boolean vertical = a.x == a.tx;
        int delta = vertical ? dest.x - a.x : dest.y - a.y;
        var strip = new SegmentSlide(a.x, a.y, a.tx - a.x, a.ty - a.y, straight.size(), delta,
                p -> edit.slideCell(p, vertical, allowJunction));
        int column = (edit.grab().x - a.x) * (a.tx - a.x) + (edit.grab().y - a.y) * (a.ty - a.y);
        var shifted = edit.sliding() ? strip.route(column) : strip.route();
        return shifted == null ? null : joinSlide(a, b, shifted, allowJunction);
    }

    // Both the rigid translation and the obstacle-aware route splice into
    // the same anchors. Collapse overlapping return legs before validation.
    private List<Integer> joinSlide(Link a, Link b, List<Integer> shifted, boolean allowJunction) {
        boolean vertical = a.x == a.tx;
        List<Integer> tiles = new ArrayList<>();
        tiles.add(key(edit.first));
        boolean inside = false;
        for (Link e : edit.replaced) {
            if (e == a) {
                inside = true;
                for (int p : shifted)
                    if (!line(tiles, Point2.x(p), Point2.y(p)))
                        return null;
            }
            if (!inside && !line(tiles, e.tx, e.ty))
                return null;
            if (e == b)
                inside = false;
        }
        if (tiles.size() < 2 || tiles.get(0) != key(edit.first) || tiles.get(tiles.size() - 1) != next(edit.last))
            return null;
        var anchor = edit.edges.get(next(edit.last));
        if (anchor != null && (anchor.kind != 0 || edit.base.devices.containsKey(key(anchor)))
                && tiles.get(tiles.size() - 2) != key(edit.last))
            return null;
        for (Link e : edit.replaced)
            if (edit.rim.contains(key(e)) && !tiles.contains(key(e)))
                return null;
        var protection = new HashSet<Integer>();
        for (int i = 1; i + 1 < tiles.size(); i++) {
            int p = tiles.get(i);
            Link old = edit.edges.get(p);
            if (old != null && old.kind == 2 && edit.replaced.contains(old)) {
                if (tiles.get(i + 1) != next(old) || tiles.get(i - 1) != p - (next(old) - p))
                    return null;
                protection.add(p);
                continue;
            }
            if (slideFree(p) || edit.replaced.contains(edit.edges.get(p)))
                continue;
            if (!allowJunction)
                return null;
            int prev = tiles.get(i - 1), after = tiles.get(i + 1);
            int kind = edit.slideCell(p, vertical, allowJunction);
            if (after - p != p - prev || kind != ((Point2.x(p) == Point2.x(after)) == vertical ? SegmentSlide.ALONG
                    : SegmentSlide.ACROSS))
                return null;
            int side = Point2.x(p) == Point2.x(after) ? 0 : 1;
            if (tiles.contains(near(p, side)) || tiles.contains(near(p, side + 2)))
                return null;
            protection.add(p);
        }
        // Publish protection only after the entire splice passes. A rejected candidate
        // must not leak its junctions into the next attempt in the same gesture.
        edit.junctions.addAll(protection);
        return tiles;
    }
}
