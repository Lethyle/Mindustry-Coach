/*
 * Insert a collection waypoint into a physical run without anchoring it to the old marker.
 *
 * Referenced by CollectionEdit.
 * Uses ConveyorEdit, EditRoutingWindow and BeltSplice.
 */
package mod.mining;

import java.util.*;
import arc.math.geom.Point2;
import mindustry.Vars;
import mod.planning.QueueTiles;
import mod.planning.layout.ProductionGraph.Link;
import static mod.mining.ConveyorEdit.*;

final class HandoffRoute {
    private final ConveyorEdit edit;
    private final List<Link> run = new ArrayList<>();
    private final Set<Integer> merges = new HashSet<>();
    private final Set<Integer> blocked = new HashSet<>();
    private final Set<Integer> pinned = new HashSet<>();

    HandoffRoute(ConveyorEdit edit) {
        this.edit = edit;
        for (var end : edit.base.graph().collectionEnds())
            if (end != edit.handoff)
                pinned.add(key(end));
        edit.base.forks.values().forEach(pinned::addAll);
        // Follow a unique ordinary feeder through a bridge merge. Do not
        // choose arbitrarily between two independent upstream branches.
        var feeds = new HashMap<Integer, Link>();
        var multiple = new HashSet<Integer>();
        var destinations = new HashSet<Integer>();
        for (var e : edit.edges.values()) {
            // edit.fixed also includes the marker itself. Only actual extra
            // inputs constrain the splice, including bridge receivers.
            if (!destinations.add(next(e)))
                merges.add(next(e));
            if (plain(e) && feeds.put(next(e), e) != null)
                multiple.add(next(e));
        }
        Link head = edit.origin;
        var seen = new HashSet<Link>();
        while (seen.add(head) && !multiple.contains(key(head)) && feeds.containsKey(key(head)))
            head = feeds.get(key(head));
        seen.clear();
        for (Link e = head; e != null && plain(e) && seen.add(e); e = edit.edges.get(next(e)))
            run.add(e);
        for (Link e : run)
            blocked.add(key(e));
    }

    private boolean plain(Link e) {
        int p = key(e);
        return e.kind == 0 && !pinned.contains(p) && !edit.base.devices.containsKey(p) && !QueueTiles.contains(p)
                && Vars.world.build(p) == null && edit.edges.containsKey(next(e));
    }

    private static final class Cut {
        final int start, end, cost;

        Cut(int start, int end, int cost) {
            this.start = start;
            this.end = end;
            this.cost = cost;
        }
    }

    // Prefer reconnecting near the cursor and preserving the downstream
    // tail. Start at the last physical feed, so dragging toward a distant
    // switchback can straighten the approach rather than add another loop.
    private void cuts(PriorityQueue<Cut> candidates, int cursor) {
        int start = 0, pickup = 0;
        for (int i = 0; i < run.size(); i++) {
            Link e = run.get(i);
            if (merges.contains(key(e)))
                start = pickup = i;
            if (edit.rim.contains(key(e)))
                pickup = i;
            int distance = Math.abs(e.tx - Point2.x(cursor)) + Math.abs(e.ty - Point2.y(cursor));
            candidates.add(new Cut(pickup, i, distance));
            if (start != pickup)
                candidates.add(new Cut(start, i, distance + i - start));
        }
    }

    boolean preview(int cursor) {
        if (!run.contains(edit.origin))
            return edit.reject("protected-anchor");
        var candidates = new PriorityQueue<Cut>(
                Comparator.comparingInt((Cut c) -> c.cost).thenComparingInt(c -> c.start).thenComparingInt(c -> c.end));
        // The waypoint needs two distinct neighbours, even if an existing
        // belt becomes a junction. Avoid searching every cut for a dead end.
        int exits = 0;
        for (int d = 0; d < 4; d++) {
            int p = near(cursor, d);
            if (edit.edges.containsKey(p) || !edit.occupied.contains(p))
                exits++;
        }
        if (exits < 2)
            return edit.reject("waypoint-unreachable");
        cuts(candidates, cursor);
        // The physical route, not the marker, determines which old tiles are free.
        // Leave the gesture's occupied set untouched for subsequent on-belt moves.
        while (!candidates.isEmpty()) {
            Cut c = candidates.remove();
            Link a = run.get(c.start), b = run.get(c.end);

            Link anchor = edit.edges.get(next(b));
            if (anchor.kind != 0 || edit.base.devices.containsKey(next(b)))
                continue;
            var w = edit.routingWindow(edit.target, a.x, a.y, b.tx, b.ty);
            w.openRun = blocked;
            var avoid = new HashSet<>(blocked);
            for (int i = c.start; i <= c.end; i++)
                avoid.remove(key(run.get(i)));
            for (int pass = 1; pass >= 0; pass--) {
                int from = pass == 0 ? key(a) : next(b), to = pass == 0 ? next(b) : key(a);
                w.forbidden.clear();
                w.forbidden.addAll(avoid);
                w.forbidden.add(to);
                var leg = w.route(from, cursor, false);
                if (leg == null)
                    continue;
                w.forbidden.remove(to);
                w.forbidden.addAll(leg);
                var tail = w.route(cursor, to, false);
                if (tail == null)
                    continue;
                leg.addAll(tail.subList(1, tail.size()));
                if (pass == 1)
                    Collections.reverse(leg);
                edit.junctions.clear();
                if (!edit.validateDevices(leg, key(a), false, w))
                    continue;
                w.openRun = Collections.emptySet();
                return publish(c, leg);
            }
            w.openRun = Collections.emptySet();
        }
        return edit.reject("waypoint-unreachable");
    }

    private boolean publish(Cut c, List<Integer> tiles) {
        var patch = new BeltSplice(edit);
        patch.removed.addAll(run);
        for (int i = 0; i < run.size(); i++) {
            if (i == c.start)
                for (int j = 1; j < tiles.size(); j++) {
                    int p = tiles.get(j - 1), q = tiles.get(j);
                    patch.path.add(new int[] { Point2.x(p), Point2.y(p), Point2.x(q), Point2.y(q), 0,
                            edit.junctions.contains(p) ? 2 : 0 });
                }
            if (i < c.start || i > c.end) {
                Link e = run.get(i);
                edit.retained.add(key(e));
                patch.path.add(new int[] { e.x, e.y, e.tx, e.ty, 0, 0 });
            }
        }
        edit.rejection = null;
        edit.patch = patch;
        edit.path = Collections.unmodifiableList(patch.path);
        return true;
    }
}
