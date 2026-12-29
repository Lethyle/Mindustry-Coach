/*
 * Configure a planned splitter or move it along its conveyor line.
 *
 * Referenced by ConveyorEdit.
 * Uses BranchDevices, EditRoutingWindow, EditCommit, ProductionGraph.
 */
package mod.mining;

import arc.math.geom.Point2;
import java.util.*;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.world.*;
import mindustry.world.blocks.distribution.Sorter;
import mod.planning.QueueTiles;
import mod.planning.layout.ProductionGraph.Link;
import static arc.math.geom.Point2.pack;
import static mod.mining.ConveyorEdit.*;

final class BranchEdit {
    private static boolean plainAfterMove(ConveyorEdit edit, Link link) {
        return link.kind == 0 || edit.movingDevice() && link == edit.origin;
    }

    static List<Block> choices(ConveyorEdit edit, Link link) {
        int pos = key(link);
        var feed = edit.incoming.get(pos);
        var choices = new ArrayList<Block>();
        for (var block : BranchDevices.splitters())
            if (MiningDemand.available(block) && Build.validPlace(block, Vars.player.team(), link.x, link.y, 0)
                    && (block == Blocks.router
                            || feed != null && plainAfterMove(edit, feed) && !edit.rim.contains(pos)))
                choices.add(block);
        return Collections.unmodifiableList(choices);
    }

    static boolean clearSides(ConveyorEdit edit, Link link, List<Integer> sides) {
        int pos = key(link);
        for (int d = 0; d < 4; d++) {
            int adjacent = near(pos, d);
            if (adjacent == next(link) || sides.contains(adjacent)
                    || edit.movingDevice() && edit.replaced.contains(edit.edges.get(adjacent)))
                continue;
            var other = edit.edges.get(adjacent);
            if (edit.producerAt(adjacent) || Vars.world.build(adjacent) != null || QueueTiles.contains(adjacent)
                    || other != null && (!plainAfterMove(edit, other) || next(other) != pos))
                return false;
        }
        return true;
    }

    static MiningLayout configure(ConveyorEdit edit, Link link, Block block) {
        var result = edit.base.copy();
        int pos = key(link);
        var devices = new LinkedHashMap<>(result.devices);
        var filters = new LinkedHashMap<>(result.filters);
        devices.put(pos, block);
        filters.remove(pos);
        if (block instanceof Sorter && edit.filter != null)
            filters.put(pos, edit.filter);
        result.devices = Collections.unmodifiableMap(devices);
        result.filters = Collections.unmodifiableMap(filters);
        // Device priority and sorter filters affect flow even when topology is
        // unchanged.
        var graph = result.graph();
        result.replaceGraph(link.kind == Link.SPLITTER ? graph : graph.withLinkKind(link, Link.SPLITTER));
        result.handEdited = true;
        result.strategy = "Branch";
        return EditCommit.rebuild(result);
    }

    private static boolean follows(ConveyorEdit edit, Link start, Link end) {
        for (int i = 0; i < edit.edges.size() && start != null; i++) {
            if (start == end)
                return true;
            start = edit.edges.get(next(start));
        }
        return false;
    }

    static boolean previewMove(ConveyorEdit edit, int cursor) {
        var from = edit.origin;
        int old = key(from);
        var to = edit.edges.get(cursor);
        var device = edit.base.devices.get(old);
        var parked = edit.base.parkedLinks();
        if (to == null || to.kind != 0 || edit.fixed.contains(cursor) || parked.contains(old) || parked.contains(cursor)
                || !follows(edit, from, to) && !follows(edit, to, from) || !choices(edit, to).contains(device))
            return false;
        edit.replaced.clear();
        var reusable = new HashSet<Integer>();
        var sides = new ArrayList<Integer>();
        for (int side : edit.base.forks.getOrDefault(old, Collections.emptyList())) {
            // The first outlet is fixed by the splitter itself. Further merges and
            // any user-replaced links form the boundary of the editable connector.
            int pos = side;
            while (true) {
                Link e = edit.edges.get(pos);
                if (e == null || !edit.base.connectors.contains(e) || e.kind != 0
                        || pos != side && edit.fixed.contains(pos) || edit.incoming.containsKey(pos) && pos == side
                        || edit.base.terminals.containsKey(pos) || edit.base.devices.containsKey(pos)
                        || Vars.world.build(pos) != null || QueueTiles.contains(pos) || !edit.replaced.add(e))
                    break;
                reusable.add(pos);
                pos = next(e);
            }
            sides.add(pos);
        }
        if (!clearSides(edit, to, sides))
            return false;

        var preview = new ArrayList<int[]>();
        // Draw both changed block cells. Their main links keep their original
        // direction and queue positions, so only branch connectors are appended.
        preview.add(step(old, next(from)));
        preview.add(step(cursor, next(to)));
        var used = new HashSet<Integer>();
        var outlets = new ArrayList<Integer>();
        for (int side : sides) {
            var route = reconnect(edit, to, side, used, reusable);
            if (route == null)
                return false;
            outlets.add(route.get(0));
            for (int i = 0; i + 1 < route.size(); i++) {
                used.add(route.get(i));
                preview.add(step(route.get(i), route.get(i + 1)));
            }
        }
        edit.path = Collections.unmodifiableList(preview);
        edit.movedOutlets = Collections.unmodifiableList(outlets);
        return true;
    }

    private static List<Integer> reconnect(ConveyorEdit edit, Link to, int side, Set<Integer> used,
            Set<Integer> reusable) {
        int pos = key(to);
        int distance = Math.abs(to.x - Point2.x(side)) + Math.abs(to.y - Point2.y(side));
        if (distance == 1)
            return Collections.singletonList(side);
        var outlet = edit.edges.get(side);
        if (outlet == null || outlet.kind != 0 || Vars.world.build(side) != null || QueueTiles.contains(side))
            return null;
        var window = edit.routingWindow(edit.target(), to.x, to.y, outlet.x, outlet.y);
        window.openRun = new HashSet<>(reusable);
        window.openRun.add(side);
        window.forbidden.addAll(used);
        window.forbidden.add(pos);
        window.forbidden.add(next(outlet));
        // Only the first connector tile can touch the splitter. Other adjacent
        // belts would become additional physical outlets.
        for (int d = 0; d < 4; d++)
            window.forbidden.add(near(pos, d));
        List<Integer> best = null;
        for (int d = 0; d < 4; d++) {
            int start = near(pos, d);
            if (used.contains(start)
                    || !reusable.contains(start) && (!edit.free(start) || edit.edges.containsKey(start)))
                continue;
            window.forbidden.remove(start);
            var candidate = window.route(start, side, false, false);
            window.forbidden.add(start);
            if (candidate != null && (best == null || candidate.size() < best.size()))
                best = candidate;
        }
        return best;
    }

    private static int[] step(int from, int to) {
        return new int[] { Point2.x(from), Point2.y(from), Point2.x(to), Point2.y(to), 0, 0 };
    }

    static MiningLayout commitMove(ConveyorEdit edit) {
        int from = key(edit.origin), to = pack(edit.target().x, edit.target().y);
        var result = edit.base.copy();
        var devices = new LinkedHashMap<>(result.devices);
        var filters = new LinkedHashMap<>(result.filters);
        var forks = new LinkedHashMap<>(result.forks);
        var manual = new LinkedHashSet<>(result.manual);
        devices.put(to, devices.remove(from));
        if (filters.containsKey(from))
            filters.put(to, filters.remove(from));
        if (forks.remove(from) != null)
            forks.put(to, edit.movedOutlets);
        var graph = result.graph().withLinkKind(edit.origin, 0).withLinkKind(edit.edges.get(to), Link.SPLITTER);
        var connectors = new HashSet<>(result.connectors);
        connectors.retainAll(graph.delivery);
        connectors.removeAll(edit.replaced);
        result.links.removeIf(a -> edit.replaced.contains(edit.edges.get(pack(a[0], a[1]))));
        for (Link e : edit.replaced)
            manual.remove(key(e));
        var run = new ArrayList<Link>();
        for (var step : edit.path.subList(2, edit.path.size())) {
            result.links.add(step);
            manual.add(pack(step[0], step[1]));
            run.add(new Link(step[0], step[1], step[2], step[3], 0, 0, edit.origin.capacity));
        }
        connectors.addAll(run);
        result.connectors = Collections.unmodifiableSet(connectors);
        result.replaceGraph(graph.splice(edit.replaced, run, false, null).withPickups(run, result.input));
        result.devices = Collections.unmodifiableMap(devices);
        result.filters = Collections.unmodifiableMap(filters);
        result.forks = Collections.unmodifiableMap(forks);
        result.manual = Collections.unmodifiableSet(manual);
        result.handEdited = true;
        result.strategy = "Branch";
        return EditCommit.rebuild(result);
    }
}
