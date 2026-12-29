/*
 * Adjust delivery runs without rebuilding independent drill pickups.
 *
 * Referenced by MiningPlanner.
 * Uses MiningLayout, LayoutResult, RouteCoordination.
 */
package mod.mining;

import java.util.*;
import mod.planning.*;
import mod.planning.layout.*;
import mod.planning.layout.ProductionGraph.Link;
import static arc.math.geom.Point2.pack;

/** Edit downstream runs without rebuilding or merging independent pickups. */
final class DeliveryEdit {
    final MiningLayout source, draft;
    final ProductionGraph graph;
    final Map<Integer, List<int[]>> tails = new LinkedHashMap<>();
    final Map<Integer, Link> ports = new LinkedHashMap<>();
    final MiningSite site;
    final int width;
    final byte[] blocked;

    DeliveryEdit(MiningLayout current, MiningSite site, int width, byte[] blocked) {
        draft = current;
        this.site = site;
        this.width = width;
        this.blocked = blocked;
        source = current.complete == null || current.deliveryOnly ? current : current.complete;
        graph = source.graph();
        readTails(source);
        if (source != current)
            readTails(current);
    }

    private void readTails(MiningLayout layout) {
        Map<Integer, int[]> remaining = new HashMap<>();
        for (var a : layout.links)
            remaining.put(pack(a[0], a[1]), a);
        for (var a : layout.graph().collection)
            remaining.remove(pack(a.x, a.y));
        for (var o : graph.outputs) {
            Link e = o.exit;
            if (e.kind < 0)
                continue;
            int id = pack(e.x, e.y);
            ports.put(id, e);
            var run = new ArrayList<int[]>();
            for (int[] a = remaining.remove(pack(e.tx, e.ty)); a != null; a = remaining.remove(pack(a[2], a[3])))
                run.add(a);
            if (!layout.reserved.contains(currentId(id)) || !tails.containsKey(id))
                tails.put(id, run);
        }
        if (!remaining.isEmpty())
            throw new IllegalArgumentException("Shared delivery cannot be separated");
    }

    // Before construction a compressed collector can be restored. Match
    // relocated ports by their stable output slot in the original graph.
    private int currentId(int id) {
        if (source != draft)
            for (int i = 0; i < graph.outputs.size(); i++) {
                var e = graph.outputs.get(i).exit;
                if (pack(e.x, e.y) == id) {
                    var moved = draft.graph().outputs.get(i).exit;
                    return pack(moved.x, moved.y);
                }
            }
        return id;
    }

    private Set<Integer> originalIds(Set<Integer> selection) {
        if (source == draft || selection.isEmpty())
            return selection;
        var ids = new LinkedHashSet<Integer>();
        for (int id : ports.keySet())
            if (selection.contains(currentId(id)))
                ids.add(id);
        return ids;
    }

    private float rate(int id) {
        Link e = ports.get(id);
        var flow = source.evaluation;
        return !Float.isFinite(source.measuredDelivery) || flow == null || flow.displayed == null ? e.flow
                : flow.displayed.getOrDefault(e, e.flow);
    }

    private int pos(int x, int y) {
        int i = x - site.left, j = y - site.bottom;
        return i < 1 || i >= site.width - 1 || j < 1 || j >= site.height - 1 ? -1 : j * site.width + i;
    }

    // Keep the first tile after an unconnected exit unoccupied for extension.
    private boolean canPark(int id) {
        var e = ports.get(id);
        int p = pos(e.tx, e.ty);
        return !tails.get(id).isEmpty() && p >= 0 && site.free[p] && !site.destination[p] && !site.installedPath[p]
                && site.requiredTarget[p] == 0;
    }

    List<MiningLayout> choices(PlanCatalog.Query q, java.util.function.BiConsumer<LayoutGrid, LayoutResult> discover) {
        var current = q.draft;
        var parked = originalIds(current.reserved);
        var off = new LinkedHashSet<>(parked);
        var selected = originalIds(q.selectedExits);
        var assigned = new LinkedHashMap<>(current.assignments);
        var order = new ArrayList<>(ports.keySet());
        // Route the busiest outputs first while the available corridors are still
        // clear.
        order.sort(Comparator.comparingDouble(this::rate).reversed());
        var results = new ArrayList<MiningLayout>();
        boolean specific = !q.selectedExits.isEmpty();
        if (specific && (selected.size() != q.selectedExits.size() || !ports.keySet().containsAll(selected)))
            return results;
        if (specific && q.exports == current.connectedCount() || !Objects.equals(q.delivery, current.destination)) {
            var change = new ArrayList<Integer>();
            for (int id : order)
                if (specific ? selected.contains(id) : !off.contains(id) || current.connectedCount() == 0)
                    change.add(id);
            if (q.delivery == null || change.isEmpty() || q.delivery.rotation >= 0 && change.size() != 1)
                return results;
            // Release old tails together before routing the selected group.
            var retained = current.deliveryOnly || Collections.disjoint(change, off) ? current : source;
            off.removeAll(change);
            for (int id : change)
                tails.put(id, Collections.emptyList());
            for (int id : change) {
                if (ports.get(id).kind != 0 && ports.get(id).kind != 3 && ports.get(id).kind != Link.SPLITTER
                        || isTerminal(ports.get(id)))
                    return results;
                var run = reroute(id, retained, off, discover);
                if (run == null)
                    return results;
                tails.put(id, run);
                assigned.put(id, q.delivery);
            }
            results.add(build(off, assigned, off.isEmpty() ? null : source));
        } else {
            if (q.exports < 0 || q.exports > ports.size())
                return results;
            int needed = ports.size() - q.exports;
            if (specific) {
                for (int id : selected)
                    if (!canPark(id) || !off.add(id))
                        return results;
                if (off.size() != needed)
                    return results;
            }
            for (int id : order)
                if (off.size() > needed)
                    off.remove(id);
            for (int i = order.size() - 1; i >= 0 && off.size() < needed; i--) {
                int id = order.get(i);
                if (canPark(id))
                    off.add(id);
            }
            if (off.size() != needed)
                return results;
            // The player can use a dormant route's old tiles. Restore its exact run
            // if possible, otherwise find a new approach to the automatic receiver.
            boolean rerouted = false;
            for (int id : parked) {
                if (off.contains(id) || !tails.get(id).isEmpty() && !overlap(id, off))
                    continue;
                if (assigned.containsKey(id) || site.delivery != null)
                    return results;
                var run = reroute(id, source, off, discover);
                if (run == null)
                    return results;
                rerouted = true;
                tails.put(id, run);
            }
            if (off.isEmpty()) {
                if (rerouted || !assigned.equals(source.assignments)) {
                    results.add(build(off, assigned, null));
                } else {
                    // Restoring the last parked outlet also restores its recommendation
                    // family. Copy each member so ranking never mutates history.
                    results.add(source.copy());
                    if (!specific && !current.deliveryOnly && !current.handEdited && assigned.isEmpty())
                        for (var option : source.options)
                            if (option != source && option.editable() && option.connectedCount() == q.exports
                                    && option.exports() == q.exports && option.input.belt == q.belt
                                    && (q.bridges || !option.bridges) && option.assignments.isEmpty()
                                    && Objects.equals(option.destination, q.delivery)
                                    && MiningVariants.sameDrills(source, option))
                                results.add(option.copy());
                }
            } else {
                results.add(build(off, assigned, source));
                // Compare each possible single disconnection on equal terms.
                if (!specific && needed == 1 && assigned.isEmpty())
                    for (int id : order)
                        if (!off.contains(id) && canPark(id)) {
                            results.add(build(Collections.singleton(id), assigned, source));
                        }
            }
        }
        if (!current.transport && !current.deliveryOnly && q.delivery == null && assigned.isEmpty() && off.size() == 1
                && ports.size() > 1 && !results.isEmpty() && graph.outputs.stream().allMatch(o -> o.exit.kind >= 0))
            for (var base : new ArrayList<>(results))
                results.addAll(new CollectionBalance(base, site).variants(width, blocked));
        for (int i = 0; i < results.size(); i++) {
            var result = results.get(i);
            if (current.deliveryOnly)
                results.set(i, result.deliveryPreview());
            else if (current.transport && !result.transport)
                results.set(i, result.transportPreview());
        }
        return results;
    }

    private boolean isTerminal(Link e) {
        for (var link : source.links)
            if (link[0] == e.x && link[1] == e.y)
                return link[4] != 0;
        return false;
    }

    private boolean overlap(int id, Set<Integer> off) {
        var occupied = new HashSet<Integer>();
        for (var other : tails.entrySet())
            if (other.getKey() != id && !off.contains(other.getKey()))
                for (var a : other.getValue())
                    occupied.add(pack(a[0], a[1]));
        for (var a : tails.get(id))
            if (occupied.contains(pack(a[0], a[1])))
                return true;
        return false;
    }

    private List<int[]> reroute(int id, MiningLayout retained, Set<Integer> off,
            java.util.function.BiConsumer<LayoutGrid, LayoutResult> discover) {
        Link e = ports.get(id);
        int start = pos(e.tx, e.ty);
        if (start < 0 || site.destination[start] && (site.delivery == null || site.delivery.rotation < 0))
            return null;
        var avoid = new BitSet();
        for (var a : retained.graph().collection) {
            int p = pos(a.x, a.y);
            if (p >= 0)
                avoid.set(p);
        }
        for (int device : retained.devices.keySet()) {
            int p = pos(arc.math.geom.Point2.x(device), arc.math.geom.Point2.y(device));
            if (p < 0)
                continue;
            for (int d : new int[] { 1, -1, site.width, -site.width })
                if (p + d != start)
                    avoid.set(p + d);
        }
        for (var entry : tails.entrySet())
            if (entry.getKey() != id && !off.contains(entry.getKey()))
                for (var a : entry.getValue()) {
                    int p = pos(a[0], a[1]);
                    if (p >= 0)
                        avoid.set(p);
                }
        for (var entry : draft.assignments.entrySet()) {
            var d = entry.getValue();
            if (entry.getKey() == id || off.contains(entry.getKey()) || d.building != null)
                continue;
            int p = pos(d.tx(), d.ty());
            if (p >= 0)
                avoid.set(p);
        }
        for (var other : ports.values()) {
            int p = pos(other.tx, other.ty);
            if (other != e && p >= 0)
                avoid.set(p);
        }
        var fixed = new LayoutResult();
        fixed.placements.addAll(source.drills);
        var rim = RouteCoordination.producerRim(site, fixed);
        if (avoid.get(start) || !site.destination[start] && (!site.free[start] || site.installedPath[start]))
            return null;
        if (site.delivery != null && site.delivery.rotation >= 0) {
            int end = pos(site.delivery.x, site.delivery.y);
            if (end < 0 || avoid.get(end) || rim.get(end))
                return null;
            if (site.delivery.building == null) {
                int forward = pos(site.delivery.tx(), site.delivery.ty());
                if (forward < 0 || avoid.get(forward) || rim.get(forward) || start == forward)
                    return null;
                avoid.set(forward);
            }
        }
        int[] prev = new int[site.size];
        java.util.function.Supplier<LayoutResult> route = () -> {
            int end = RouteCoordination.path(site, start, 0, prev, true,
                    p -> site.free[p] && !avoid.get(p) && !rim.get(p) && !site.junction[p]);
            if (end < 0)
                return null;
            if (site.delivery != null && site.delivery.rotation >= 0 && end != start
                    && pos(site.delivery.tx(), site.delivery.ty()) == prev[end])
                return null;
            var result = new LayoutResult();
            result.placements.addAll(source.drills);
            for (int p = end; p != start; p = prev[p]) {
                int u = prev[p];
                if (!site.allows(u, p - u) || u == start && site.x(p) == e.x && site.y(p) == e.y)
                    return null;
                result.links.add(new int[] { site.x(u), site.y(u), site.x(p), site.y(p), p == end ? 1 : 0, 0 });
            }
            Collections.reverse(result.links);
            return result;
        };
        var r = RouteCoordination.resolve(site, discover, route, ignored -> route.get());
        if (r == null)
            return null;
        if (site.delivery == null)
            return r.links;
        if (start == pos(site.delivery.x, site.delivery.y) && site.delivery.rotation >= 0) {
            var d = site.delivery;
            if (d.tx() == e.x && d.ty() == e.y)
                return null;
            r.links.add(new int[] { d.x, d.y, d.tx(), d.ty(), 1, 0 });
        } else if (!site.delivery.finish(r.links))
            return null;
        return r.links;
    }

    private MiningLayout build(Set<Integer> off, Map<Integer, Delivery> assigned, MiningLayout full) {
        // Redirecting only delivery must preserve any accepted local compression.
        var collection = off.equals(originalIds(draft.reserved)) && !off.isEmpty() ? draft : source;
        var m = collection.copy();
        m.input = site;
        m.complete = full;
        m.assignments = Collections.unmodifiableMap(new LinkedHashMap<>(assigned));
        m.reserved = collection == draft && draft != source ? draft.reserved
                : Collections.unmodifiableSet(new LinkedHashSet<>(off));
        m.links.clear();
        var runs = new ArrayList<Link>();
        var local = new HashSet<Integer>();
        for (var a : collection.graph().collection)
            local.add(pack(a.x, a.y));
        for (var a : collection.links)
            if (local.contains(pack(a[0], a[1])))
                m.links.add(a);
        for (var entry : tails.entrySet()) {
            int id = entry.getKey();
            if (off.contains(id))
                continue;
            var e = ports.get(id);
            for (var a : entry.getValue()) {
                m.links.add(a);
                runs.add(new Link(a[0], a[1], a[2], a[3], a[5], e.flow, e.capacity));
            }
        }
        m.replaceGraph(collection.graph().tails(runs));
        m.strategy = off.size() == ports.size() ? "Collection" : "Delivery";
        m.plan = MiningPlanAdapter.describe(m, width, blocked, site);
        if (m.transport)
            m.plan = m.plan.transportOnly();
        return m;
    }
}
