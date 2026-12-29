/*
 * Move handoffs by reusing or reversing existing feeds before rerouting the inlet.
 *
 * Referenced by ConveyorEdit.
 * Uses ConveyorEdit, MiningLayout, ProductionGraph.
 */
package mod.mining;

import arc.math.geom.Point2;
import java.util.*;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.world.*;
import mod.planning.*;
import mod.planning.layout.*;
import mod.planning.layout.ProductionGraph.Link;
import static arc.math.geom.Point2.pack;
import static mod.mining.ConveyorEdit.*;

final class CollectionEdit {
    private final ConveyorEdit edit;

    CollectionEdit(ConveyorEdit edit) {
        this.edit = edit;
    }

    // Off-belt routing spans both build stages. Merge tiles anchor the physical
    // route.
    private HandoffRoute route;

    boolean detour(int cursor) {
        if (!edit.free(cursor))
            return edit.reject("occupied-waypoint");
        if (route == null)
            route = new HandoffRoute(edit);
        return route.preview(cursor);
    }

    // Join only feeders that already share a delivery trunk. Moving the stage
    // boundary to their first common tile leaves every physical belt intact.
    boolean merge(Link other) {
        var graph = edit.base.graph();
        if (graph.outputs.stream().anyMatch(o -> o.exit == other)
                && graph.outputs.stream().anyMatch(o -> o.exit == edit.origin))
            return false;
        var routes = new HashSet<>(graph.delivery);
        var left = trunk(edit.origin, routes);
        var right = trunk(other, routes);
        for (var join : right) {
            if (!left.contains(join))
                continue;
            var run = new ArrayList<Link>();
            for (var arm : Arrays.asList(left, right))
                for (var e : arm) {
                    if (e == join)
                        break;
                    run.add(e);
                }
            run.add(join);
            edit.mergedAt = join;
            edit.redirected.addAll(run);
            return boundary(run);
        }
        return false;
    }

    private Set<Link> trunk(Link start, Set<Link> routes) {
        var run = new LinkedHashSet<Link>();
        for (Link e = start; e != null && e.kind == 0 && edit.edges.containsKey(next(e)); e = edit.edges.get(next(e))) {
            int tile = key(e);
            if (edit.base.devices.containsKey(tile) || Vars.world.build(tile) != null || QueueTiles.contains(tile)
                    || e != start && !routes.contains(e) || !run.add(e))
                break;
        }
        return run;
    }

    // Relabeling moves the build-stage boundary without replacing belts.
    boolean relabel(Link pick) {
        return relabel(pick, false);
    }

    // With preserveFeeds, delivery belts can retain incoming collection branches.
    boolean relabel(Link pick, boolean preserveFeeds) {
        if (pick == null || edit.first != edit.origin || pick.kind != 0 || edit.base.devices.containsKey(key(pick))
                || edit.base.graph().outputs.stream().anyMatch(port -> port.exit == pick))
            return false;
        var keep = new ArrayList<Link>();
        var graph = edit.base.graph();

        // Directed links determine reachability across alternating build stages.
        if (downstream(pick, keep)) {
            if (!edit.edges.containsKey(next(pick)))
                return false;
            edit.redirected.addAll(keep);
            for (Link e : edit.replaced)
                if (!keep.contains(e))
                    keep.add(e);
        } else {
            keep.clear();
            // Passing an existing merge does not require reversing the trunk.
            // Leave all side feeds in place on an ordinary boundary drag.
            boolean passMerge = edit.slide && !edit.restricted && edit.target.building == null;
            for (Link e = pick; e != edit.origin; e = edit.edges.get(next(e))) {
                if (e == null || e.kind != 0 || keep.contains(e) || Vars.world.build(key(e)) != null
                        || edit.base.devices.containsKey(key(e)) || mod.planning.QueueTiles.contains(key(e))
                        || !preserveFeeds && !passMerge && e != pick && edit.fixed.contains(key(e))
                                && (edit.restricted || !edit.rim.contains(key(e))))
                    return false;
                keep.add(e);
            }
            for (var port : graph.outputs)
                if (keep.contains(port.exit))
                    return false;

            // A restricted drag keeps a real convergence at the selected tile.
            // An ordinary pickup-row drag can leave a feeder on delivery.
            Link side = null;
            for (Link e : edit.edges.values()) {
                if (preserveFeeds
                        || !edit.restricted && (edit.rim.contains(key(edit.origin)) || edit.rim.contains(key(pick)))
                        || next(e) != key(edit.origin) || keep.contains(e))
                    continue;
                if (side != null || keep.size() != 1 || !edit.parallel(pick) || edit.parallel(e)
                        || edit.fixed.contains(key(e)) || !graph.collection.contains(e))
                    return false;
                side = e;
            }
            // Slide a single side feeder into the new merge instead of
            // reversing the trunk and routing it around its former exit.
            if (side != null) {
                var inlet = new ConveyorEdit(edit.base, side, false, false, null, Collections.emptyList());
                inlet.occupied.remove(key(pick));
                var tiles = inlet.segments.slideRun(edit.target);
                if (tiles == null || tiles.size() < 3 || tiles.get(tiles.size() - 2) != key(pick))
                    return false;
                edit.redirected.addAll(inlet.replaced);
                edit.redirected.add(pick);
                return joinInlet(tiles);
            }
            edit.redirected.addAll(keep);
            keep.addAll(edit.replaced);
        }
        return boundary(keep);
    }

    private boolean boundary(List<Link> keep) {
        edit.boundary = keep;
        var run = new ArrayList<int[]>();
        for (Link e : keep)
            run.add(new int[] { e.x, e.y, e.tx, e.ty, 0, e.kind });
        edit.path = Collections.unmodifiableList(run);
        return true;
    }

    private boolean downstream(Link pick, List<Link> run) {
        for (Link e = edit.origin; e != null && !run.contains(e); e = edit.edges.get(next(e))) {
            int tile = key(e);
            if (e.kind != 0 || edit.base.devices.containsKey(tile) || Vars.world.build(tile) != null
                    || QueueTiles.contains(tile))
                return false;
            for (var port : edit.base.graph().outputs)
                if (port.exit == e && e != edit.origin)
                    return false;
            run.add(e);
            if (e == pick)
                return true;
        }
        return false;
    }

    // Translate the first delivery leg with the merge. Extend the next
    // straight back to meet it, leaving the rest of the delivery intact.
    private List<int[]> translatedOutlet(Link pick) {
        int dx = pick.tx - pick.x, dy = pick.ty - pick.y;
        for (Link e : edit.redirected)
            if (e.tx - e.x != dx || e.ty - e.y != dy)
                return null;
        Link e = edit.origin;
        while (e != null && edit.replaced.contains(e) && e.tx - e.x == dx && e.ty - e.y == dy)
            e = edit.edges.get(next(e));
        if (e == null || !edit.replaced.contains(e))
            return null;
        int ux = e.tx - e.x, uy = e.ty - e.y;
        if (ux * dx + uy * dy != 0)
            return null;
        int distance = 0;
        while (e != null && edit.replaced.contains(e) && e.tx - e.x == ux && e.ty - e.y == uy) {
            distance++;
            e = edit.edges.get(next(e));
        }
        if (e == null || !edit.replaced.contains(e) || e.tx - e.x != dx || e.ty - e.y != dy)
            return null;
        var tiles = new ArrayList<Integer>();
        tiles.add(key(pick));
        if (!line(tiles, pick.x + distance * ux, pick.y + distance * uy) || !line(tiles, e.x, e.y))
            return null;
        var run = new ArrayList<int[]>();
        for (int i = 1; i < tiles.size(); i++) {
            int p = tiles.get(i - 1), q = tiles.get(i);
            if (i > 1 && (!edit.free(p) || edit.redirected.contains(edit.edges.get(p)) || p == key(edit.origin)))
                return null;
            run.add(new int[] { Point2.x(p), Point2.y(p), Point2.x(q), Point2.y(q), 0, 0 });
        }
        for (; e != null && edit.replaced.contains(e); e = edit.edges.get(next(e))) {
            if (tiles.contains(next(e)))
                return null;
            run.add(new int[] { e.x, e.y, e.tx, e.ty, 0, e.kind });
            if (e == edit.last)
                return run;
        }
        return null;
    }

    // Reverse the path from the chosen feeder to its original merge. Side feeds
    // still reach the same output, and only its delivery suffix needs routing.
    boolean moveUpstream(Link pick) {
        if (edit.first != edit.origin)
            return edit.reject("protected-anchor");
        var graph = edit.base.graph();
        var run = new ArrayList<int[]>();
        for (Link e = pick; e != edit.origin; e = edit.edges.get(next(e))) {
            if (e == null || !graph.collection.contains(e) || e.kind != 0 || !edit.redirected.add(e)
                    || edit.base.devices.containsKey(key(e)) || Vars.world.build(e.x, e.y) != null)
                return edit.reject("protected-anchor");
            run.add(new int[] { e.tx, e.ty, e.x, e.y, 0, 0 });
        }
        // Reversed edges must also appear in upstream-to-downstream order.
        Collections.reverse(run);
        Link anchor = edit.edges.get(next(edit.last));
        if (anchor == null || anchor.kind != 0 || edit.base.devices.containsKey(key(anchor))
                || edit.base.devices.containsKey(key(edit.origin)))
            return edit.reject("protected-anchor");
        var translated = translatedOutlet(pick);
        if (translated != null) {
            run.addAll(translated);
            edit.path = Collections.unmodifiableList(run);
            return true;
        }
        var receiver = Vars.world.build(anchor.tx, anchor.ty);
        boolean flexible = receiver instanceof mindustry.world.blocks.storage.CoreBlock.CoreBuild && anchor.kind == 0
                && !edit.fixed.contains(key(anchor)) && edit.base.destination == null
                && !edit.base.assignments.containsKey(key(edit.origin))
                && !edit.base.terminals.containsKey(key(anchor));
        if (flexible && edit.base.manual.isEmpty()) {
            for (int d = 0; d < 4; d++) {
                int at = key(pick);
                for (int n = 0; n <= edit.replaced.size() + 1; n++) {
                    int q = near(at, d);
                    if (Vars.world.build(q) == receiver) {
                        edit.redirected.add(anchor);
                        for (int v = key(pick); v != q; v = near(v, d)) {
                            int w = near(v, d);
                            run.add(new int[] { Point2.x(v), Point2.y(v), Point2.x(w), Point2.y(w), w == q ? 1 : 0,
                                    0 });
                        }
                        edit.path = Collections.unmodifiableList(run);
                        return true;
                    }
                    if (q == key(edit.origin) || (!edit.free(q) && q != key(anchor)))
                        break;
                    at = q;
                }
            }
        }
        int x = pick.x, y = pick.y;
        var w = new EditRoutingWindow(edit, Math.min(x, anchor.x) - 2, Math.min(y, anchor.y) - 2,
                Math.max(x, anchor.x) + 2, Math.max(y, anchor.y) + 2);
        w.forbidden.add(key(edit.origin));
        var leg = edit.reconnect(w, key(pick), true, false);
        if (leg != null)
            leg.add(key(anchor));
        else
            leg = w.route(key(pick), key(anchor), false);
        if (leg == null)
            return edit.reject("waypoint-unreachable");
        for (int i = 1; i < leg.size(); i++) {
            int v = leg.get(i - 1), q = leg.get(i);
            run.add(new int[] { Point2.x(v), Point2.y(v), Point2.x(q), Point2.y(q), 0, w.crossing(v) ? 2 : 0 });
        }
        edit.path = Collections.unmodifiableList(run);
        return true;
    }

    // When dragging a corner output backwards along its discharge axis, slide
    // its single feeder and keep the original downstream run intact.
    boolean slideInlet(Delivery dest) {
        Link feed = edit.incoming.get(key(edit.origin));
        if (feed == null || edit.fixed.contains(key(feed)) || edit.rim.contains(key(feed))
                || !edit.base.graph().collection.contains(feed)
                || (feed.x == feed.tx) == (edit.origin.x == edit.origin.tx)
                || (edit.origin.x == edit.origin.tx ? dest.x != edit.origin.x : dest.y != edit.origin.y))
            return false;
        for (Link e : edit.edges.values())
            if (e != feed && next(e) == key(edit.origin))
                return false;
        var inlet = new ConveyorEdit(edit.base, feed, false, false, null, Collections.emptyList());
        if (inlet.last != feed)
            return false;
        var tiles = inlet.segments.slideRun(dest);
        if (tiles == null && MiningDemand.available(Blocks.junction))
            tiles = inlet.segments.bendSlide(dest, true);
        edit.junctions.addAll(inlet.junctions);
        if (tiles == null || tiles.size() < 3 || tiles.get(tiles.size() - 2) != pack(dest.x, dest.y))
            return false;
        edit.redirected.addAll(inlet.replaced);
        return joinInlet(tiles);
    }

    private boolean joinInlet(List<Integer> tiles) {
        var run = new ArrayList<int[]>();
        for (int i = 1; i < tiles.size(); i++) {
            int p = tiles.get(i - 1), q = tiles.get(i);
            run.add(new int[] { Point2.x(p), Point2.y(p), Point2.x(q), Point2.y(q), 0,
                    edit.junctions.contains(p) ? 2 : 0 });
        }
        for (Link e : edit.replaced)
            run.add(new int[] { e.x, e.y, e.tx, e.ty, 0, 0 });
        edit.path = Collections.unmodifiableList(run);
        return true;
    }
}
