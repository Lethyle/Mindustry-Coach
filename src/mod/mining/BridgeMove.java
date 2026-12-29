/*
 * Move planned bridge endpoints while retaining the surrounding network.
 *
 * Referenced by ConveyorEdit.
 * Uses BeltSplice, ProductionGraph and QueueTiles.
 */
package mod.mining;

import java.util.*;
import arc.math.geom.Point2;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.world.Build;
import mindustry.world.blocks.distribution.ItemBridge;
import mod.planning.QueueTiles;
import mod.planning.layout.ProductionGraph.Link;
import static mod.mining.ConveyorEdit.*;

final class BridgeMove {
    private final ConveyorEdit edit;
    private final Link source, receiver;
    private final int range = ((ItemBridge) Blocks.itemBridge).range;
    private final Set<Integer> blocked = new HashSet<>();

    private BridgeMove(ConveyorEdit edit, Link source, Link receiver) {
        this.edit = edit;
        this.source = source;
        this.receiver = receiver;
        blocked.addAll(edit.occupied);
        blocked.addAll(edit.edges.keySet());
        blocked.remove(key(source));
        blocked.remove(key(receiver));
    }

    static boolean preview(ConveyorEdit edit, int cursor) {
        Link a = edit.origin.kind == 1 ? edit.origin : edit.incoming.get(key(edit.origin));
        if (a == null || a.kind != 1)
            return false;
        Link b = edit.edges.get(next(a));
        if (b == null || b.kind != 3 || !edit.edges.containsKey(next(b)))
            return false;
        for (Link end : Arrays.asList(a, b)) {
            if (QueueTiles.contains(key(end)) || Vars.world.build(key(end)) != null
                    || edit.base.parkedLinks().contains(key(end))
                    || edit.base.forks.values().stream().anyMatch(side -> side.contains(key(end))))
                return false;
        }
        var move = new BridgeMove(edit, a, b);
        int delta = cursor - key(edit.origin);
        if (move.tryPair(edit.origin == a ? cursor : key(a), edit.origin == b ? cursor : key(b)))
            return true;
        // Off-axis drags translate both endpoints without changing span length.
        if ((a.x == a.tx ? Point2.x(cursor) == edit.origin.x : Point2.y(cursor) == edit.origin.y))
            return false;
        return move.tryPair(key(a) + delta, key(b) + delta);
    }

    private boolean clear(int p, boolean bridge) {
        return !blocked.contains(p) && !QueueTiles.contains(p) && Vars.world.build(p) == null && Build.validPlace(
                bridge ? Blocks.itemBridge : edit.base.input.belt, Vars.player.team(), Point2.x(p), Point2.y(p), 0);
    }

    private boolean tryPair(int a, int b) {
        int dx = Point2.x(b) - Point2.x(a), dy = Point2.y(b) - Point2.y(a);
        if (dx * dy != 0 || a == b || Math.abs(dx) + Math.abs(dy) > range)
            return false;
        int dir = dx > 0 ? 0 : dy > 0 ? 1 : dx < 0 ? 2 : 3;
        var patch = new BeltSplice(edit);
        patch.collection = edit.base.graph().collection.contains(source);
        patch.removed.add(source);
        patch.removed.add(receiver);
        int out = next(receiver);
        // A receiving bridge cannot accept a side input. If the requested
        // tile belongs to a converging belt, reconnect its feeders separately.
        var feeds = new ArrayList<Link>();
        if (edit.edges.containsKey(b) && b != key(receiver) && b != key(source)) {
            Link tile = edit.edges.get(b);
            if (!canAbsorb(tile))
                return false;
            Set<Link> prefix = new LinkedHashSet<>();
            Link step = edit.edges.get(out);
            while (step != tile && canAbsorb(step) && prefix.add(step))
                step = edit.edges.get(next(step));
            if (step == tile)
                patch.removed.addAll(prefix);
            else if (!converges(next(tile), out))
                return false;
            patch.removed.add(tile);
            if (step == tile || edit.incoming.containsKey(b))
                out = next(tile);
            for (Link feed : edit.edges.values()) {
                if (next(feed) != b || patch.removed.contains(feed))
                    continue;
                if (!canAbsorb(feed))
                    return false;
                feeds.add(feed);
            }
            feeds.sort(Comparator.comparingInt(ConveyorEdit::key));
            patch.removed.addAll(feeds);
        }
        var saved = new HashSet<>(blocked);
        try {
            for (Link e : patch.removed)
                blocked.remove(key(e));
            if (!clear(a, true) || !clear(b, true) || out == a || out == b)
                return false;
            blocked.add(a);
            blocked.add(b);
            for (Link feed : feeds)
                blocked.add(key(feed));
            if (edit.incoming.containsKey(key(source))) {
                if (a != key(source)) {
                    if (!route(patch, key(source), a, -1, dir, 0))
                        return false;
                } else if (edit.edges.get(near(a, dir)) != null && next(edit.edges.get(near(a, dir))) == a)
                    return false;
            }

            for (var port : edit.base.graph().outputs) {
                if (port.exit == source || port.exit == receiver) {
                    patch.retainedPort = port.exit;
                    patch.retainedIndex = patch.path.size() + (port.exit == receiver ? 1 : 0);
                }
            }
            patch.path.add(link(a, b, 1));
            if (!route(patch, b, out, (dir + 2) % 4, -1, 3))
                return false;
            for (Link feed : feeds) {
                blocked.remove(key(feed));
                if (!route(patch, key(feed), out, -1, -1, 0))
                    return false;
            }
            edit.patch = patch;
            edit.path = Collections.unmodifiableList(patch.path);
            return true;
        } finally {
            blocked.clear();
            blocked.addAll(saved);
        }
    }

    private boolean converges(int first, int second) {
        Set<Integer> seen = new HashSet<>();
        for (Link l = edit.edges.get(first); l != null && l.kind == 0
                && seen.add(key(l)); l = edit.edges.get(next(l))) {
            if (key(l) == second)
                return true;
        }
        return false;
    }

    private boolean canAbsorb(Link e) {
        return e != null && e.kind == 0 && !edit.fixed.contains(key(e)) && edit.edges.containsKey(next(e))
                && edit.base.graph().outputs.stream().noneMatch(o -> o.exit == e)
                && edit.base.graph().collection.contains(e) == edit.base.graph().collection.contains(source);
    }

    private static int[] link(int p, int q, int kind) {
        return new int[] { Point2.x(p), Point2.y(p), Point2.x(q), Point2.y(q), 0, kind };
    }

    // Only reconnect the two short stubs. The receiver cannot discharge
    // towards its sender and the sender cannot accept from the span side.
    private boolean route(BeltSplice patch, int start, int goal, int forbiddenFirst, int forbiddenLast, int kind) {
        if (start == goal || kind == 0 && !clear(start, false))
            return false;
        var prev = new HashMap<Integer, Integer>();
        var queue = new ArrayDeque<Integer>();
        queue.add(start);
        prev.put(start, start);
        while (!queue.isEmpty() && prev.size() < 512) {
            int p = queue.remove();
            for (int d = 0; d < 4; d++) {
                int q = near(p, d);
                if (prev.containsKey(q) || p == start && d == forbiddenFirst)
                    continue;
                if (q == goal) {
                    if ((d + 2) % 4 == forbiddenLast)
                        continue;
                    int index = patch.path.size();
                    while (q != start) {
                        patch.path.add(index, link(p, q, p == start ? kind : 0));
                        blocked.add(p);
                        q = p;
                        p = prev.get(q);
                    }
                    return true;
                }
                if (clear(q, false)) {
                    queue.add(q);
                    prev.put(q, p);
                }
            }
        }
        return false;
    }
}
