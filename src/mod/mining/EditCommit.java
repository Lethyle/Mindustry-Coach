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
        var removedLinks = new LinkedHashSet<>(edit.replaced);
        removedLinks.addAll(edit.redirected);
        // Rebuild ownership only inside the splice. Newly redirected belts become
        // manual, while surviving manual tiles keep their protection on the next edit.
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
        if (edit.branch || edit.endpoint) {
            var targets = new LinkedHashMap<>(edit.base.terminals);
            if (edit.endpoint)
                targets.remove(key(edit.origin));
            targets.put(key(run.get(run.size() - 1)), edit.target);
            m.terminals = Collections.unmodifiableMap(targets);
        }
        if (edit.handoff != null) {
            int index = 0;
            while (index < run.size() && key(run.get(index)) != pack(edit.target.x, edit.target.y))
                index++;
            if (index == run.size())
                return null;
            var assignments = new LinkedHashMap<>(edit.base.assignments);
            if (assignments.containsKey(key(edit.origin)))
                assignments.put(key(run.get(index)), assignments.remove(key(edit.origin)));
            m.assignments = Collections.unmodifiableMap(assignments);
            m.replaceGraph(edit.base.graph().relocate(edit.handoff, removedLinks, run, index));
        } else
            m.replaceGraph(edit.draft.graph().splice(edit.replaced, run, edit.local, edit.branch ? edit.origin : null));
        if (edit.local && edit.slide)
            m.replaceGraph(m.graph().withPickups(run, m.input));
        return rebuild(m);
    }

    /** Delete only an explicitly added leaf. Keep the parent and sibling routes. */
    public static MiningLayout removeBranch(MiningLayout base, int x, int y) {
        int terminal = pack(x, y);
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
                    m.replaceGraph(base.graph().splice(removed, Collections.emptyList(), false, null));
                    m.handEdited = true;
                    return rebuild(m);
                }
            }
        return null;
    }

    private static MiningLayout rebuild(MiningLayout m) {
        m.plan = m.describe.apply(m);
        if (m.deliveryOnly)
            m.plan = m.plan.deliveryOnly(m.graph());
        else if (m.transport)
            m.plan = m.plan.transportOnly();
        m.cost = m.plan.remainingCost();
        return m;
    }
}
