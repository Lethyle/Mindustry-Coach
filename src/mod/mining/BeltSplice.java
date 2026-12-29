/*
 * Reshape short runs around feeders using physical neighbours across both build stages.
 *
 * Referenced by ConveyorEdit and EditCommit.
 * Uses ProductionGraph and ConveyorEdit.
 */
package mod.mining;

import arc.math.geom.Point2;
import java.util.*;
import mindustry.Vars;
import mod.planning.layout.ProductionGraph.Link;
import static mod.mining.ConveyorEdit.*;

final class BeltSplice {
    private final ConveyorEdit edit;
    final Set<Link> removed = new LinkedHashSet<>();
    final List<int[]> path = new ArrayList<>();
    boolean collection;
    Link retainedPort;
    int retainedIndex;

    BeltSplice(ConveyorEdit edit) {
        this.edit = edit;
    }

    private boolean plain(Link e) {
        return e != null && e.kind == 0 && !mod.planning.QueueTiles.contains(key(e)) && Vars.world.build(key(e)) == null
                && !edit.base.devices.containsKey(key(e)) && !edit.base.terminals.containsKey(key(e))
                && !edit.base.parkedLinks().contains(key(e)) && !edit.base.forks.containsKey(key(e))
                && edit.edges.containsKey(next(e));
    }

    private boolean port(Link e) {
        return edit.base.graph().outputs.stream().anyMatch(o -> o.exit == e);
    }

    private void connect(int a, int b) {
        path.add(new int[] { Point2.x(a), Point2.y(a), Point2.x(b), Point2.y(b), 0, 0 });
    }

    static boolean tryMove(ConveyorEdit edit, int cursor) {
        if (!edit.slide || edit.restricted || edit.endpoint || edit.branch || edit.target.building != null)
            return false;
        BeltSplice change = new BeltSplice(edit);
        Link origin = edit.origin;
        if (!edit.base.deliveryOnly && (change.trimBend(cursor) || change.shortcut(edit.edges.get(cursor), false)
                || change.collapseReturn(change.returnTarget(cursor)))) {
            edit.patch = change;
            edit.path = Collections.unmodifiableList(change.path);
            return true;
        }
        int dx = edit.output() || origin.x == origin.tx ? Point2.x(cursor) - origin.x : 0;
        int dy = edit.output() || origin.y == origin.ty ? Point2.y(cursor) - origin.y : 0;
        if (Math.abs(dx) + Math.abs(dy) != 1 || !change.plain(origin) || edit.base.deliveryOnly)
            return false;
        int dest = Point2.pack(origin.x + dx, origin.y + dy);
        int offset = dest - key(origin);
        if (!change.joinParallel(origin, offset) && !change.fold(origin, dest) && !change.share(origin, offset)
                && !change.straighten(origin, offset)
                && !(edit.fixed.contains(key(origin)) && change.corner(origin, dest)))
            return false;
        edit.patch = change;
        edit.path = Collections.unmodifiableList(change.path);
        return true;
    }

    // The drag specifies a line. Only the excursion containing the grip, between
    // the nearest two intersections with that line, can be replaced.
    private boolean trimBend(int cursor) {
        Link grab = edit.grab();
        if (edit.output() || key(grab) == cursor)
            return false;
        boolean vertical = grab.x != Point2.x(cursor);
        if (vertical && grab.y != Point2.y(cursor)
                || vertical != (edit.origin.x == edit.origin.tx) && (cursor != next(grab) || edit.corner() == null))
            return false;
        var detour = new LinkedHashSet<Link>();
        Link from = grab, to = edit.edges.get(next(grab));
        while (from != null && (vertical ? from.x != Point2.x(cursor) : from.y != Point2.y(cursor))) {
            if (!plain(from) || port(from) || edit.fixed.contains(key(from)) || !detour.add(from))
                return false;
            from = edit.incoming.get(key(from));
        }
        while (to != null && (vertical ? to.x != Point2.x(cursor) : to.y != Point2.y(cursor))) {
            if (!plain(to) || port(to) || edit.fixed.contains(key(to)) || !detour.add(to))
                return false;
            to = edit.edges.get(next(to));
        }
        if (!plain(from) || to == null || to.kind != 0 || from == to)
            return false;
        int dx = Integer.compare(to.x, from.x), dy = Integer.compare(to.y, from.y);
        int step = Point2.pack(from.x + dx, from.y + dy) - key(from);
        if (next(to) == key(to) - step)
            return false;
        boolean touches = cursor == key(to);
        for (int pos = key(from); pos != key(to); pos += step) {
            if (pos != key(from)
                    && (edit.edges.containsKey(pos) || mod.planning.QueueTiles.contains(pos) || !edit.free(pos, true)))
                return false;
            touches |= pos == cursor;
        }
        if (!touches)
            return false;
        if (port(from))
            retainedPort = from;
        collection = edit.base.graph().collection.contains(from);
        removed.add(from);
        removed.addAll(detour);
        for (int pos = key(from); pos != key(to); pos += step)
            connect(pos, pos + step);
        return true;
    }

    static boolean fallback(ConveyorEdit edit, int cursor) {
        if (edit.restricted || edit.base.deliveryOnly)
            return false;
        var a = edit.origin;
        int dest = a.x == a.tx ? Point2.pack(Point2.x(cursor), a.y) : Point2.pack(a.x, Point2.y(cursor));
        var change = new BeltSplice(edit);
        if (!change.plain(a) || !change.corner(a, dest))
            return false;
        edit.patch = change;
        edit.path = Collections.unmodifiableList(change.path);
        return true;
    }

    static boolean extendOutlet(ConveyorEdit edit, Link pick) {
        if (!edit.slide || edit.restricted || edit.base.deliveryOnly || edit.target.building != null)
            return false;
        BeltSplice change = new BeltSplice(edit);
        if (!change.shortcut(pick, true))
            return false;
        edit.patch = change;
        edit.path = Collections.unmodifiableList(change.path);
        return true;
    }

    // Reroot an ordinary feeder at the requested tile. Its path may wind
    // through several bends. Only bypass an outlet tail with no dependencies.
    private boolean shortcut(Link pick, boolean allowExtension) {
        if (!edit.output() || pick == edit.origin || !plain(pick) || !edit.incoming.containsKey(key(pick)))
            return false;
        var feed = new LinkedHashSet<Link>();
        Link e = pick;
        while (e != edit.origin) {
            if (!plain(e) || port(e) || !feed.add(e))
                return false;
            e = edit.edges.get(next(e));
        }
        if (!plain(e) || edit.edges.values().stream().noneMatch(a -> next(a) == key(edit.origin) && !feed.contains(a)))
            return false;

        // Look for a straight, shorter rejoin. Keep the existing downstream
        // route and every side feed, stopping at devices, merges or pickups.
        var tail = new LinkedHashSet<Link>();
        Link join = edit.edges.get(next(e));
        while (plain(join) && !port(join) && !feed.contains(join) && join != edit.origin) {
            // Try both shortest elbows, preferring the old discharge axis.
            // A moved merge can require a longer outlet. Never spend extra
            // belts bypassing a reachable earlier join.
            boolean vertical = e.x == e.tx;
            int distance = Math.abs(join.x - pick.x) + Math.abs(join.y - pick.y);
            boolean shorter = distance <= tail.size() && (join.x == pick.x || join.y == pick.y);
            if (shorter || allowExtension && tail.isEmpty()) {
                for (int attempt = 0; attempt < 2; attempt++) {
                    if (tail.isEmpty() && (join.x == pick.x || join.y == pick.y))
                        break;
                    if (connectOutlet(pick, join, feed, tail, attempt == 0 ? vertical : !vertical))
                        return true;
                }
            }
            if (edit.fixed.contains(key(join)) || edit.rim.contains(key(join)) || !tail.add(join))
                break;
            join = edit.edges.get(next(join));
        }
        return false;
    }

    private boolean connectOutlet(Link pick, Link join, Set<Link> feed, Set<Link> tail, boolean vertical) {
        int x = pick.x, y = pick.y;
        var leg = new ArrayList<Integer>();
        while (x != join.x || y != join.y) {
            leg.add(Point2.pack(x, y));
            if (x == join.x || vertical && y != join.y)
                y += Integer.signum(join.y - y);
            else
                x += Integer.signum(join.x - x);
            int tile = Point2.pack(x, y);
            if (tile != key(join) && (edit.edges.containsKey(tile) || !edit.free(tile, true)))
                return false;
        }
        if (leg.isEmpty() || next(join) == leg.get(leg.size() - 1))
            return false;
        removed.addAll(feed);
        removed.add(edit.origin);
        removed.addAll(tail);
        for (Link a : feed)
            connect(next(a), key(a));
        Collections.reverse(path);
        leg.add(key(join));
        for (int i = 1; i < leg.size(); i++)
            connect(leg.get(i - 1), leg.get(i));
        return true;
    }

    // A slide moves the entire return run. Follow it to the far elbow so
    // grabbing the middle or the first tile finds the same merge.
    private Link returnTarget(int cursor) {
        Link start = edit.origin;
        if (!edit.output() && plain(start)) {
            int step = next(start) - key(start);
            int shift = start.x == start.tx ? Point2.pack(Point2.x(cursor), start.y) - key(start)
                    : Point2.pack(start.x, Point2.y(cursor)) - key(start);
            if (Math.abs(shift) == 1 || Math.abs(shift) == (1 << 16)) {
                Link end = start;
                while (plain(end) && next(end) - key(end) == step)
                    end = edit.edges.get(next(end));
                if (plain(end) && next(end) - key(end) == -shift)
                    return edit.edges.get(key(end) + shift);
            }
        }
        return edit.edges.get(cursor);
    }

    // A pickup row can double back one tile above itself after moving
    // an output. Reverse the row into the requested merge and bypass the
    // return leg only if no other inlet or device needs those tiles.
    private boolean collapseReturn(Link pick) {
        if (!plain(pick) || !edit.incoming.containsKey(key(pick)))
            return false;
        int step = next(pick) - key(pick);
        var row = new ArrayList<Link>();
        Link bend = pick;
        while (plain(bend) && next(bend) - key(bend) == step) {
            if (port(bend) && bend != pick && bend != edit.origin)
                return false;
            row.add(bend);
            bend = edit.edges.get(next(bend));
        }
        final Link merge = bend;
        if (!plain(bend) || row.isEmpty() || !edit.fixed.contains(key(bend))
                || port(bend) && (!edit.output() || bend != edit.origin)
                || edit.edges.values().stream().noneMatch(e -> next(e) == key(merge) && !row.contains(e)))
            return false;
        int side = next(bend) - key(bend);
        if (side == -step)
            return false;
        Link join = edit.edges.get(key(pick) + side);
        if (!plain(join) || next(join) - key(join) != side)
            return false;
        // A non-output drag may retain a port at the new merge, never
        // discard one elsewhere along the row.
        var returning = new ArrayList<Link>();
        for (Link e = bend; e != pick; e = edit.edges.get(key(e) - step)) {
            Link back = edit.edges.get(key(e) + side);
            if (!plain(back) || port(back) || edit.fixed.contains(key(back)) || next(back) != key(back) - step)
                return false;
            returning.add(back);
        }
        if (edit.output() ? !row.contains(edit.origin) && bend != edit.origin && join != edit.origin
                : edit.origin != bend && edit.origin != join && !returning.contains(edit.origin))
            return false;
        removed.addAll(returning);
        removed.addAll(row);
        removed.add(bend);
        if (!edit.output() && port(pick))
            retainedPort = pick;
        // Commit partitions the path at the new output in traversal order.
        for (int i = row.size() - 1; i >= 0; i--) {
            Link e = row.get(i);
            connect(next(e), key(e));
        }
        connect(key(pick), key(join));
        if (retainedPort != null)
            retainedIndex = path.size() - 1;
        if (edit.output() && join == edit.origin) {
            removed.add(join);
            connect(key(join), next(join));
        }
        collection = edit.base.graph().collection.contains(pick);
        return true;
    }

    // Flip a two-edge elbow into the other free tile of its square.
    // The incoming anchor stays in place even when it receives a side feed.
    private boolean corner(Link a, int dest) {
        Link b = edit.edges.get(next(a));
        if (edit.output() || port(a) || !plain(b) || port(b) || edit.fixed.contains(key(b))
                || next(b) - key(b) != dest - key(a) || edit.edges.containsKey(dest) || !edit.free(dest, true))
            return false;
        removed.add(a);
        removed.add(b);
        connect(key(a), dest);
        connect(dest, next(b));
        collection = edit.base.graph().collection.contains(a);
        return true;
    }

    // Push a U-shaped detour onto an existing pickup. Only remove the
    // exclusive leg, stopping at the first shared downstream tile.
    private boolean joinParallel(Link origin, int offset) {
        Link lane = edit.edges.get(key(origin) + offset);
        int step = next(origin) - key(origin);
        if (edit.output() || !plain(lane))
            return false;
        Link head = origin;
        while (plain(head) && !port(head) && !edit.fixed.contains(key(head))) {
            Link prev = edit.incoming.get(key(head));
            if (!plain(prev) || next(prev) - key(prev) != step)
                break;
            head = prev;
            if (head == origin)
                return false;
        }
        Link bend = edit.edges.get(key(head) + offset);
        if (!plain(bend) || port(bend))
            return false;
        boolean returning = next(bend) == key(head);
        if (next(lane) - key(lane) != step && (returning || head != origin || next(lane) - key(lane) != offset))
            return false;
        Link across = returning ? edit.edges.get(key(bend) + step) : bend;
        if (!plain(across))
            return false;
        Set<Link> downstream = new HashSet<>();
        for (Link l = across; l != null && downstream.add(l); l = edit.edges.get(next(l))) {
            if ((returning && l == bend) || l == head)
                return false;
            if (l.kind != 0)
                break;
        }
        Set<Link> leg = new LinkedHashSet<>();
        Link l = head;
        while (!downstream.contains(l)) {
            if (!plain(l) || port(l) || edit.fixed.contains(key(l)) || !leg.add(l))
                return false;
            l = edit.edges.get(next(l));
        }
        if (!leg.contains(origin) || !downstream.contains(lane) || leg.size() < 2 || !returning && leg.size() != 2)
            return false;
        removed.addAll(leg);
        if (returning) {
            removed.add(bend);
            connect(key(bend), key(across));
        } else {
            connect(key(head), key(bend));
        }
        collection = edit.base.graph().collection.contains(returning ? bend : head);
        return true;
    }

    // Collapse a rectangular detour onto its returning feeder. Reverse the
    // short inlet so its bridge and every side pickup still have an outlet.
    private boolean fold(Link origin, int dest) {
        var inlet = edit.edges.get(dest);
        if (!plain(inlet) || port(inlet) || edit.output())
            return false;
        Link merge = edit.edges.get(next(inlet));
        Link head = origin;
        if (merge != origin) {
            head = edit.incoming.get(key(origin));
            if (!plain(head) || next(head) != key(origin) || edit.fixed.contains(key(origin)))
                return false;
            if (plain(merge) && next(merge) == key(head)) {
                if (port(merge) || edit.fixed.contains(key(merge)))
                    return false;
            } else
                return false;
        }
        if (!edit.fixed.contains(key(head)) || port(origin) || edit.incoming.get(key(head)) == null)
            return false;
        Link tail = origin;
        while (plain(tail) && !port(tail) && !removed.contains(tail)) {
            if (tail != head && edit.fixed.contains(key(tail)))
                break;
            removed.add(tail);
            if (next(tail) - key(tail) == dest - key(origin)) {
                Link join = edit.edges.get(next(tail));
                if (!plain(join) || removed.contains(join) || next(join) == dest || next(join) == key(merge)
                        || Math.abs(join.x - inlet.x) + Math.abs(join.y - inlet.y) != 1)
                    break;
                if (merge != origin
                        && (merge.x - head.x != inlet.x - origin.x || merge.y - head.y != inlet.y - origin.y))
                    break;
                // Keep the output at the head when the player drags its
                // downstream belt. Only the outgoing direction changes.
                if (port(head))
                    retainedPort = head;
                removed.add(head);
                removed.add(inlet);
                if (merge != origin) {
                    removed.add(merge);
                    connect(key(head), key(merge));
                    connect(key(merge), dest);
                } else
                    connect(key(head), dest);
                connect(dest, key(join));
                collection = edit.base.graph().collection.contains(head);
                return true;
            }
            tail = edit.edges.get(next(tail));
        }
        removed.clear();
        return false;
    }

    // Straighten a detour against a pickup lane ending at another merge.
    // The old merge must still have a live feeder after the lane changes sides.
    private boolean straighten(Link origin, int offset) {
        if (edit.output())
            return false;
        int step = next(origin) - key(origin);
        Link head = origin;
        while (!edit.fixed.contains(key(head))) {
            Link prev = edit.incoming.get(key(head));
            if (!plain(prev) || next(prev) - key(prev) != step)
                break;
            head = prev;
        }
        var old = new ArrayList<Link>();
        var lane = new ArrayList<Link>();
        Link turn = head;
        while (plain(turn) && next(turn) - key(turn) == step) {
            if (turn != head && (port(turn) || edit.fixed.contains(key(turn))))
                return false;
            Link beside = edit.edges.get(key(turn) + offset);
            if (!plain(beside) || port(beside) || edit.fixed.contains(key(beside)))
                return false;
            old.add(turn);
            lane.add(beside);
            turn = edit.edges.get(next(turn));
        }
        if (lane.isEmpty() || !plain(turn) || edit.fixed.contains(key(turn)) || next(turn) != key(turn) + offset)
            return false;
        Link join = edit.edges.get(next(turn));
        if (join == null || join.kind != 0 || next(join) - key(join) != step)
            return false;
        for (int i = 0; i + 1 < lane.size(); i++)
            if (next(lane.get(i)) != key(lane.get(i + 1)))
                return false;
        Link exit = lane.get(lane.size() - 1);
        Link other = edit.edges.get(next(exit));
        if (!plain(other) || next(exit) - key(exit) != offset || !edit.fixed.contains(key(other))
                || edit.edges.values().stream().noneMatch(e -> e != exit && next(e) == key(other)))
            return false;
        if (port(head))
            retainedPort = head;
        removed.addAll(old);
        removed.add(turn);
        removed.addAll(lane);
        connect(key(head), key(lane.get(0)));
        for (Link e : lane)
            connect(key(e), key(e) + step);
        collection = edit.base.graph().collection.contains(head);
        return true;
    }

    // Slide onto a parallel pickup row. Turn back at the existing outgoing
    // leg, leaving the rest of the neighbouring row on its original output.
    private boolean share(Link origin, int offset) {
        // Find both bends independently of which tile the player grabbed.
        Link head = origin;
        int step = next(origin) - key(origin);
        if (offset == step || offset == -step)
            return false;
        while (!port(head) && !edit.fixed.contains(key(head))) {
            Link prev = edit.incoming.get(key(head));
            if (!plain(prev) || next(prev) - key(prev) != step)
                break;
            head = prev;
        }
        var original = new ArrayList<Link>();
        var row = new ArrayList<Link>();
        Link turn = head;
        while (plain(turn) && next(turn) - key(turn) == step) {
            if (turn != head && (edit.fixed.contains(key(turn)) || port(turn)))
                return false;
            Link parallel = edit.edges.get(key(turn) + offset);
            if (!plain(parallel) || port(parallel) || next(parallel) != next(turn) + offset)
                return false;
            original.add(turn);
            row.add(parallel);
            turn = edit.edges.get(next(turn));
        }
        if (original.size() < 2 || !plain(turn) || next(turn) - key(turn) != -offset)
            return false;
        Link corner = edit.edges.get(key(turn) + offset);
        // A shared corner retains both its merge and its producer pickup.
        boolean shared = plain(corner) && next(corner) == key(turn);
        if (!plain(corner) || port(corner) || !shared && edit.fixed.contains(key(turn)))
            return false;
        removed.addAll(original);
        removed.addAll(row);
        if (!shared)
            removed.add(corner);
        connect(key(head), key(row.get(0)));
        for (Link belt : row)
            connect(key(belt), next(belt));
        if (!shared)
            connect(key(corner), key(turn));
        if (port(head) && !edit.output())
            retainedPort = head;
        collection = edit.base.graph().collection.contains(head);
        return true;
    }
}
