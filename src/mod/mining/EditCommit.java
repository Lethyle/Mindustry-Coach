/*
 * Apply validated links and manual ownership to a copy, or remove a player-added leaf.
 *
 * Referenced by ConveyorEdit.
 * Uses MiningLayout, ProductionGraph.
 */
package mod.mining;

import java.util.*;
import mindustry.Vars;
import mindustry.world.*;
import mod.planning.*;
import mod.planning.layout.*;
import mod.planning.layout.ProductionGraph.Link;
import static arc.math.geom.Point2.pack;
import static mod.mining.ConveyorEdit.*;

final class EditCommit {
    static MiningLayout apply(ConveyorEdit edit, Block device) {
        var m = edit.draft.copy();
        m.handEdited = true;
        m.strategy = edit.branch ? "Branch" : "Rerouted";
        // Insertion order determine smerge priority.
        if (!edit.boundary.isEmpty()) {
            if (!relocate(edit, m, new LinkedHashSet<>(edit.boundary), edit.boundary))
                return null;
            return rebuild(m);
        }
        var removedLinks = new LinkedHashSet<>(edit.patch == null ? edit.replaced : edit.patch.removed);
        removedLinks.addAll(edit.redirected);
        var manual = new LinkedHashSet<>(edit.base.manual);
        for (var e : removedLinks)
            manual.remove(key(e));
        for (var a : edit.path) {
            int p = pack(a[0], a[1]);
            var old = edit.edges.get(p);
            if (old == null || next(old) != pack(a[2], a[3]) || edit.base.manual.contains(p))
                manual.add(p);
        }
        m.manual = Collections.unmodifiableSet(manual);
        m.links.removeIf(a -> removedLinks.contains(edit.edges.get(pack(a[0], a[1]))));
        var run = new ArrayList<Link>();
        if (edit.branch) {
            var forks = new LinkedHashMap<>(edit.base.forks);
            var devices = new LinkedHashMap<>(edit.base.devices);
            var sides = new ArrayList<>(forks.getOrDefault(key(edit.origin), Collections.emptyList()));
            sides.add(pack(edit.path.get(0)[2], edit.path.get(0)[3]));
            forks.put(key(edit.origin), Collections.unmodifiableList(sides));
            if (edit.filter != null && device instanceof mindustry.world.blocks.distribution.Sorter) {
                var filters = new LinkedHashMap<>(edit.base.filters);
                filters.put(key(edit.origin), edit.filter);
                m.filters = Collections.unmodifiableMap(filters);
            }
            devices.put(key(edit.origin), device);
            m.forks = Collections.unmodifiableMap(forks);
            m.devices = Collections.unmodifiableMap(devices);
        }
        for (int[] a : edit.path.subList(edit.branch ? 1 : 0, edit.path.size())) {
            run.add(new Link(a[0], a[1], a[2], a[3], a[5], edit.branch ? 0 : edit.origin.flow, edit.origin.capacity));
            m.links.add(a);
        }
        if (edit.branch || edit.endpoint || edit.joining()) {
            var targets = new LinkedHashMap<>(edit.base.terminals);
            if (edit.endpoint)
                targets.remove(key(edit.origin));
            if (edit.joining())
                for (var link : removedLinks)
                    targets.remove(key(link));
            if (!edit.joining())
                targets.put(key(run.get(run.size() - 1)), edit.target);
            m.terminals = Collections.unmodifiableMap(targets);
        }
        if (edit.extending) {
            m.deliveryOnly = edit.base.deliveryOnly;
            int exit = key(edit.origin);
            var parked = new LinkedHashSet<>(m.reserved);
            parked.remove(exit);
            m.reserved = Collections.unmodifiableSet(parked);
            var assignments = new LinkedHashMap<>(m.assignments);
            if (edit.joining())
                assignments.remove(exit);
            else
                assignments.put(exit, edit.target);
            m.assignments = Collections.unmodifiableMap(assignments);
        }
        if (edit.handoff != null) {
            if (!relocate(edit, m, removedLinks, run))
                return null;
        } else if (edit.patch != null && edit.patch.retainedPort != null) {
            var graph = edit.draft.graph();
            var port = graph.outputs.stream().filter(o -> o.exit == edit.patch.retainedPort).findFirst()
                    .orElseThrow(IllegalStateException::new);
            moveAssignment(m, port.exit, run.get(edit.patch.retainedIndex));
            m.replaceGraph(graph.relocate(port, removedLinks, run, edit.patch.retainedIndex));
        } else if (edit.patch != null) {
            var graph = edit.draft.graph().splice(removedLinks, Collections.emptyList(), !edit.patch.collection, null);
            m.replaceGraph(graph.splice(removedLinks, run, edit.patch.collection, null));
        } else if (edit.crossed != null) {
            // A bridge or junction is not a draggable output.
            int index = -1, distance = Integer.MAX_VALUE;
            Link old = edit.crossed.exit;
            for (int i = 0; i < run.size(); i++) {
                Link e = run.get(i);
                int d = Math.abs(old.x - e.x) + Math.abs(old.y - e.y);
                if (e.kind == 0 && d < distance) {
                    index = i;
                    distance = d;
                }
            }
            if (index < 0)
                return null;
            moveAssignment(m, old, run.get(index));
            m.replaceGraph(edit.draft.graph().relocate(edit.crossed, removedLinks, run, index));
        } else {
            var graph = edit.draft.graph();
            if (!edit.branch && !edit.endpoint)
                graph = graph.splice(edit.replaced, Collections.emptyList(), !edit.local, null);
            m.replaceGraph(graph.splice(edit.replaced, run, edit.local, edit.branch ? edit.origin : null));
        }
        m.replaceGraph(m.graph().withPickups(run, m.input));
        return rebuild(m);
    }

    private static boolean relocate(ConveyorEdit edit, MiningLayout m, Set<Link> removedLinks, List<Link> run) {
        int target = edit.mergedAt == null ? pack(edit.target.x, edit.target.y) : key(edit.mergedAt);
        int index = 0;
        while (index < run.size() && key(run.get(index)) != target)
            index++;
        if (index == run.size())
            return false;
        var graph = edit.base.graph();
        Link owner = edit.handoff;
        if (edit.mergedAt != null)
            for (var output : graph.outputs)
                if (removedLinks.contains(output.exit))
                    owner = output.exit;
        moveAssignment(m, owner, run.get(index));
        m.replaceGraph(graph.moveBoundary(owner, removedLinks, run, index));
        return true;
    }

    private static void moveAssignment(MiningLayout m, Link from, Link to) {
        if (key(from) == key(to) || !m.assignments.containsKey(key(from)))
            return;
        var assignments = new LinkedHashMap<>(m.assignments);
        assignments.put(key(to), assignments.remove(key(from)));
        m.assignments = Collections.unmodifiableMap(assignments);
    }

    static Set<Link> exclusive(MiningLayout base, int root, Collection<Integer> sides) {
        return exclusive(base, root, sides, false);
    }

    private static Set<Link> exclusive(MiningLayout base, int root, Collection<Integer> sides, boolean disconnect) {
        var edges = new HashMap<Integer, Link>();
        for (var e : base.graph().delivery)
            edges.put(key(e), e);
        var queue = new ArrayDeque<Integer>(sides);
        var branch = new LinkedHashSet<Link>();
        while (!queue.isEmpty()) {
            int p = queue.remove();
            Link e = edges.get(p);
            if (p == root || e == null || !branch.add(e))
                continue;
            queue.add(next(e));
            queue.addAll(base.forks.getOrDefault(p, Collections.emptyList()));
        }
        for (var group : Arrays.asList(base.graph().collection, base.graph().delivery))
            for (Link e : group)
                if (!branch.contains(e)) {
                    if (key(e) != root || (!disconnect && base.devices.containsKey(root)) || !sides.contains(next(e)))
                        queue.add(next(e));
                    for (int side : base.forks.getOrDefault(key(e), Collections.emptyList()))
                        if (key(e) != root || !sides.contains(side))
                            queue.add(side);
                }
        while (!queue.isEmpty()) {
            int p = queue.remove();
            var e = edges.get(p);
            if (e != null && branch.remove(e)) {
                queue.add(next(e));
                queue.addAll(base.forks.getOrDefault(p, Collections.emptyList()));
            }
        }
        return branch;
    }

    private static MiningLayout removeDevice(MiningLayout base, int pos) {
        var edit = ConveyorEdit.begin(base, arc.math.geom.Point2.x(pos), arc.math.geom.Point2.y(pos), false);
        if (edit == null || !edit.movingDevice())
            return null;
        var removed = exclusive(base, pos, base.forks.getOrDefault(pos, Collections.emptyList()));
        return prune(base, edit.origin, removed, false);
    }

    static MiningLayout disconnect(MiningLayout base, Link exit) {
        if (base.describe == null || !base.connected(exit)
                || base.graph().outputs.stream().noneMatch(o -> o.exit == exit))
            return null;
        int pos = key(exit);
        var starts = new LinkedHashSet<>(base.forks.getOrDefault(pos, Collections.emptyList()));
        starts.add(next(exit));
        var removed = exclusive(base, pos, starts, true);
        return prune(base, exit, removed, true);
    }

    private static MiningLayout prune(MiningLayout base, Link root, Set<Link> removed, boolean disconnect) {
        int pos = key(root);
        var m = base.copy();
        var devices = new LinkedHashMap<>(base.devices);
        var filters = new LinkedHashMap<>(base.filters);
        var forks = new LinkedHashMap<>(base.forks);
        var terminals = new LinkedHashMap<>(base.terminals);
        var manual = new LinkedHashSet<>(base.manual);
        var connectors = new LinkedHashSet<>(base.connectors);
        connectors.removeAll(removed);
        var tiles = new HashSet<Integer>();
        for (var link : removed) {
            int p = key(link);
            tiles.add(p);
            if (link.kind != 2 && Vars.world.build(p) != null || QueueTiles.contains(p))
                return null;
            terminals.remove(p);
            manual.remove(p);
            devices.remove(p);
            forks.remove(p);
            filters.remove(p);
        }
        var graph = base.graph();
        if (disconnect) {
            var reserved = new LinkedHashSet<>(base.reserved);
            reserved.add(pos);
            m.reserved = Collections.unmodifiableSet(reserved);
            var assignments = new LinkedHashMap<>(base.assignments);
            assignments.remove(pos);
            m.assignments = Collections.unmodifiableMap(assignments);
            m.complete = null;
            terminals.remove(pos);
        } else {
            devices.remove(pos);
            filters.remove(pos);
            graph = graph.withLinkKind(root, 0);
        }
        forks.remove(pos);
        m.links.removeIf(a -> tiles.contains(pack(a[0], a[1])));
        m.devices = Collections.unmodifiableMap(devices);
        m.forks = Collections.unmodifiableMap(forks);
        m.filters = Collections.unmodifiableMap(filters);
        m.terminals = Collections.unmodifiableMap(terminals);
        m.manual = Collections.unmodifiableSet(manual);
        m.connectors = Collections.unmodifiableSet(connectors);
        m.replaceGraph(graph.splice(removed, Collections.emptyList(), false, null).withPickups(Collections.emptyList(),
                m.input));
        m.handEdited = true;
        return rebuild(m);
    }

    /** Delete only an explicitly added leaf. Keep the parent and sibling routes. */
    public static MiningLayout removeBranch(MiningLayout base, int x, int y) {
        int terminal = pack(x, y);
        if (base.devices.containsKey(terminal) && base.describe != null)
            return removeDevice(base, terminal);
        if (!base.terminals.containsKey(terminal) || base.describe == null)
            return null;
        var edges = new HashMap<Integer, Link>();
        for (var e : base.graph().delivery)
            edges.put(key(e), e);
        for (var entry : base.forks.entrySet())
            for (int side : entry.getValue()) {
                var removed = new LinkedHashSet<Link>();
                for (var e = edges.get(side); e != null && e.kind == 0 && removed.add(e); e = edges.get(next(e))) {
                    if (Vars.world.build(e.x, e.y) != null)
                        break;
                    if (key(e) != terminal)
                        continue;
                    var m = base.copy();
                    var branches = new LinkedHashMap<>(base.forks);
                    var remaining = new ArrayList<>(entry.getValue());
                    remaining.remove(Integer.valueOf(side));
                    if (remaining.isEmpty())
                        branches.remove(entry.getKey());
                    else
                        branches.put(entry.getKey(), Collections.unmodifiableList(remaining));
                    m.forks = Collections.unmodifiableMap(branches);
                    var targets = new LinkedHashMap<>(base.terminals);
                    targets.remove(terminal);
                    m.terminals = Collections.unmodifiableMap(targets);
                    m.links.removeIf(a -> removed.contains(edges.get(pack(a[0], a[1]))));
                    m.replaceGraph(base.graph().splice(removed, Collections.emptyList(), false, null)
                            .withPickups(Collections.emptyList(), m.input));
                    m.handEdited = true;
                    return rebuild(m);
                }
            }
        return null;
    }

    static MiningLayout rebuild(MiningLayout m) {
        m.plan = m.describe.apply(m);
        if (m.deliveryOnly)
            m.plan = m.plan.deliveryOnly(m.graph());
        else if (m.transport)
            m.plan = m.plan.transportOnly();
        m.cost = m.plan.remainingCost();
        return m;
    }
}
