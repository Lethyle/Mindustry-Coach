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

/**
 * One pointer gesture, bound to the exact draft and world revision. The preview
 * and final queue use the same path. Never mutate the published link arrays.
 */
public final class ConveyorEdit {
    public final MiningLayout base;
    public final Link origin;
    public final boolean branch, endpoint;
    private final long version = mod.HeatmapGenerator.changeVersion();
    private final Map<Integer, Link> edges = new HashMap<>(), incoming = new HashMap<>();
    private final Set<Integer> fixed = new HashSet<>(), rim = new HashSet<>(), occupied = new HashSet<>();
    private final Set<Link> replaced = new LinkedHashSet<>();
    private final Map<Integer, Boolean> clearance = new HashMap<>();
    private final boolean local;
    private Link first, last;
    private ProductionGraph.Output handoff;
    private Delivery target;
    private Window window;
    private List<int[]> path = Collections.emptyList();
    private List<Block> devices = Collections.emptyList();

    public static ConveyorEdit begin(MiningLayout layout, int x, int y, boolean branch) {
        if (layout.describe == null || !layout.editable() || Vars.world.build(x, y) != null)
            return null;
        for (var step : layout.plan.steps)
            if (step.x == x && step.y == y
                    && (step.block == layout.input.belt || branch && layout.devices.containsKey(pack(x, y)))
                    && step.output != null) {
                for (var group : Arrays.asList(layout.graph().delivery, layout.graph().collection))
                    for (Link e : group)
                        if (e.x == x && e.y == y && (e.kind == 0 || branch && layout.devices.containsKey(key(e))))
                            return new ConveyorEdit(layout, e, branch, step.output.terminal);
            }
        return null;
    }

    private static int key(Link e) {
        return pack(e.x, e.y);
    }

    private static int next(Link e) {
        return pack(e.tx, e.ty);
    }

    private static int near(int p, int d) {
        return pack(Point2.x(p) + arc.math.geom.Geometry.d4x(d), Point2.y(p) + arc.math.geom.Geometry.d4y(d));
    }

    private ConveyorEdit(MiningLayout layout, Link e, boolean split, boolean terminal) {
        base = layout;
        origin = first = last = e;
        branch = split;
        endpoint = !split && terminal;
        var graph = base.graph();
        local = !branch && graph.collection.contains(origin);
        for (var group : Arrays.asList(graph.collection, graph.delivery))
            for (var link : group) {
                int p = key(link);
                edges.put(p, link);
                occupied.add(p);
                if (incoming.put(next(link), link) != null)
                    fixed.add(next(link));
                if (link.kind != 0 || base.devices.containsKey(p) || Vars.world.build(link.x, link.y) != null)
                    fixed.add(p);
                if (link != origin && (link.kind == 3 || base.devices.containsKey(p)))
                    for (int d = 0; d < 4; d++)
                        occupied.add(near(p, d));
            }
        for (var out : graph.outputs) {
            if (out.exit == origin && !split && !endpoint && layout.connected(origin)
                    && graph.delivery.contains(edges.get(next(origin))) && !layout.deliveryOnly)
                handoff = out;
            fixed.add(key(out.exit));
            occupied.add(next(out.exit));
        }
        base.forks.values().forEach(fixed::addAll);
        for (var drill : layout.drills)
            for (int i = 0; i < layout.drill.size; i++)
                for (int j = 0; j < layout.drill.size; j++) {
                    int p = pack(drill[0] + layout.drill.sizeOffset + i, drill[1] + layout.drill.sizeOffset + j);
                    occupied.add(p);
                    for (int d = 0; d < 4; d++)
                        rim.add(near(p, d));
                }
        for (var a : base.links)
            if (a[4] != 0 && Vars.world.build(a[2], a[3]) == null)
                occupied.add(pack(a[2], a[3]));
        for (var old : Vars.player.unit().plans())
            if (!old.breaking && old.block != null)
                for (int i = 0; i < old.block.size; i++)
                    for (int j = 0; j < old.block.size; j++)
                        occupied.add(pack(old.x + old.block.sizeOffset + i, old.y + old.block.sizeOffset + j));
        if (split)
            return;
        // Limit the splice to the uninterrupted run. Preserve all merge points,
        // pickups, bridge ends, outlet identities and the downstream anchor.
        for (int i = 0; i < edges.size() && !fixed.contains(key(first)) && !rim.contains(key(first)); i++) {
            var prev = incoming.get(key(first));
            if (prev == null || fixed.contains(key(prev)) || graph.collection.contains(prev) != local)
                break;
            first = prev;
        }
        if (!endpoint)
            for (int i = 0; i < edges.size(); i++) {
                var after = edges.get(next(last));
                if (after == null || rim.contains(key(after)) || fixed.contains(key(after))
                        || graph.collection.contains(after) != (local && handoff == null)
                        || !edges.containsKey(next(after)))
                    break;
                last = after;
            }
        for (var cur = first; cur != null; cur = edges.get(next(cur))) {
            replaced.add(cur);
            if (cur == last)
                break;
        }
        for (var link : replaced)
            occupied.remove(key(link));
    }

    public boolean current() {
        return version == mod.HeatmapGenerator.changeVersion() && base == mod.HeatmapGenerator.layout
                && !mod.HeatmapGenerator.awaitingPlan();
    }

    public List<int[]> path() {
        return path;
    }

    public List<Block> devices() {
        return devices;
    }

    public Delivery target() {
        return target;
    }

    public boolean replaced(int x, int y) {
        return replaced.contains(edges.get(pack(x, y)));
    }

    private boolean free(int pos) {
        if (occupied.contains(pos) || rim.contains(pos))
            return false;
        return clearance.computeIfAbsent(pos, p -> {
            int x = Point2.x(p), y = Point2.y(p);
            if (Vars.world.build(x, y) != null || !Build.validPlace(base.input.belt, Vars.player.team(), x, y, 0))
                return false;
            for (int d = 0; d < 4; d++)
                if (TransportNetwork.emits(Vars.world.build(near(p, d)), x, y, null))
                    return false;
            return true;
        });
    }

    // Route in a local window using the same stable path ordering as collection.
    private final class Window extends LayoutGrid {
        final int[] prev;
        final Set<Integer> forbidden = new HashSet<>();

        Window(int x, int y, int right, int top) {
            super(x - 1, y - 1, right - x + 3, top - y + 3, 1, 0);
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

        List<Integer> route(int from, int to, boolean building) {
            int start = index(from), goal = index(to);
            int left = building ? ConveyorEdit.this.target.left : x(goal),
                    bottom = building ? ConveyorEdit.this.target.bottom : y(goal);
            int side = building ? ConveyorEdit.this.target.size : 1;
            int end = RouteCoordination.path(this, start, 0, prev, false, p -> {
                int tile = world(p);
                return !forbidden.contains(tile) && ConveyorEdit.this.free(tile);
            }, p -> building ? ConveyorEdit.this.target.inside(x(p), y(p)) : p == goal,
                    p -> Math.max(0, Math.max(left - x(p), x(p) - left - side + 1))
                            + Math.max(0, Math.max(bottom - y(p), y(p) - bottom - side + 1)));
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
    }

    public boolean preview(Delivery dest) {
        if (version == mod.HeatmapGenerator.changeVersion() && Objects.equals(dest, target))
            return !path.isEmpty();
        target = dest;
        path = Collections.emptyList();
        devices = Collections.emptyList();
        if (dest == null || version != mod.HeatmapGenerator.changeVersion()
                || dest.rotation < 0 && dest.building == null)
            return false;
        int from = key(first), cursor = pack(dest.x, dest.y), end = next(last);
        boolean moving = endpoint || branch;
        if (cursor == key(origin)
                || (!moving && (dest.building != null || handoff == null && fixed.contains(key(origin))
                        || !edges.containsKey(end))))
            return false;
        if (moving && !dest.valid(MiningDemand.item(base.graph().resource), base.input.belt))
            return false;
        if (dest.rotation >= 0 && (!free(cursor) || cursor == from || !moving && cursor == end))
            return false;
        if (branch && (!edges.containsKey(next(origin)) || base.parkedLinks().contains(key(origin))))
            return false;
        if (endpoint && (fixed.contains(key(origin))))
            return false;
        int x = Point2.x(from), y = Point2.y(from), ex = moving ? dest.x : Point2.x(end),
                ey = moving ? dest.y : Point2.y(end);
        int margin = Math.max(10, dest.size + 1);
        int left = Math.max(0, Math.min(x, Math.min(ex, dest.x)) - margin),
                bottom = Math.max(0, Math.min(y, Math.min(ey, dest.y)) - margin);
        int right = Math.min(Vars.world.width() - 1, Math.max(x, Math.max(ex, dest.x)) + margin),
                top = Math.min(Vars.world.height() - 1, Math.max(y, Math.max(ey, dest.y)) + margin);
        // Snap window dimensions to a tile grid so adjacent pointer events reuse
        // buffers.
        left = left / 16 * 16;
        bottom = bottom / 16 * 16;
        right = Math.min(Vars.world.width() - 1, right | 15);
        top = Math.min(Vars.world.height() - 1, top | 15);
        if (window == null || window.left != left - 1 || window.bottom != bottom - 1 || window.width != right - left + 3
                || window.height != top - bottom + 3)
            window = new Window(left, bottom, right, top);
        var w = window;
        w.forbidden.clear();
        if (moving && dest.building == null) {
            int forward = pack(dest.tx(), dest.ty());
            if (forward == from || occupied.contains(forward) || rim.contains(forward))
                return false;
            w.forbidden.add(forward);
        }
        // Keep the new branch from curling back into its own splitter.
        if (branch) {
            for (int d = 0; d < 4; d++) {
                int p = near(from, d);
                var other = edges.get(p);
                if (p != next(origin) && !base.forks.getOrDefault(from, Collections.emptyList()).contains(p)
                        && (other != null && next(other) != from || Vars.world.build(p) != null))
                    return false;
            }
        }
        List<Integer> tiles;
        if (moving) {
            tiles = w.route(from, cursor, dest.rotation < 0);
            if (tiles == null)
                return false;
            if (dest.rotation >= 0)
                tiles.add(pack(dest.tx(), dest.ty()));
            if (branch && tiles.size() < 3)
                return false;
        } else {
            // Try both leg orders. Never revisit a tile or fold back at the waypoint.
            tiles = null;
            for (int pass = 0; pass < 2; pass++) {
                w.forbidden.clear();
                int a = pass == 0 ? from : end, b = pass == 0 ? end : from;
                w.forbidden.add(b);
                var leg = w.route(a, cursor, false);
                if (leg == null)
                    continue;
                w.forbidden.clear();
                w.forbidden.addAll(leg);
                var tail = w.route(cursor, b, false);
                if (tail == null)
                    continue;
                leg.addAll(tail.subList(1, tail.size()));
                if (pass == 1)
                    Collections.reverse(leg);
                if (tiles == null || leg.size() < tiles.size())
                    tiles = leg;
            }
            if (tiles == null)
                return false;
            // Junctions and priority blocks depend on the incoming direction.
            if ((edges.get(end).kind != 0 || base.devices.containsKey(end)) && tiles.get(tiles.size() - 2) != key(last))
                return false;
        }
        if (branch) {
            for (int i = 2; i < tiles.size(); i++)
                if (Math.abs(Point2.x(tiles.get(i)) - origin.x) + Math.abs(Point2.y(tiles.get(i)) - origin.y) == 1)
                    return false;
            var available = new ArrayList<Block>();
            var feed = incoming.get(from);
            for (Block block : new Block[] { Blocks.router, Blocks.overflowGate, Blocks.underflowGate, Blocks.sorter,
                    Blocks.invertedSorter }) {
                if (!MiningDemand.available(block)
                        || !Build.validPlace(block, Vars.player.team(), origin.x, origin.y, 0))
                    continue;
                if (base.devices.containsKey(from)) {
                    if (base.devices.get(from) == block)
                        available.add(block);
                    continue;
                }
                if (block != Blocks.router
                        && (feed == null || feed.kind != 0 || rim.contains(from) || fixed.contains(from)))
                    continue;
                available.add(block);
            }
            if (available.isEmpty())
                return false;
            devices = Collections.unmodifiableList(available);
        }
        var result = new ArrayList<int[]>();
        for (int i = 0; i < tiles.size() - 1; i++) {
            int p = tiles.get(i), n = tiles.get(i + 1);
            result.add(new int[] { Point2.x(p), Point2.y(p), Point2.x(n), Point2.y(n),
                    moving && i + 2 == tiles.size() ? 1 : 0, 0 });
        }
        path = Collections.unmodifiableList(result);
        return true;
    }

    public mindustry.type.Item filter;

    public MiningLayout finish(Block device) {
        if (!current() || path.isEmpty() || (branch ? !devices.contains(device) : device != null))
            return null;
        var m = base.copy();
        m.handEdited = true;
        m.strategy = branch ? "Branch" : "Rerouted";
        m.links.removeIf(a -> replaced(a[0], a[1]));
        var run = new ArrayList<Link>();
        if (branch) {
            var forks = new LinkedHashMap<>(base.forks);
            var devices = new LinkedHashMap<>(base.devices);
            var sides = new ArrayList<>(forks.getOrDefault(key(origin), Collections.emptyList()));
            sides.add(pack(path.get(0)[2], path.get(0)[3]));
            forks.put(key(origin), Collections.unmodifiableList(sides));
            if (filter != null && device instanceof mindustry.world.blocks.distribution.Sorter) {
                var filters = new LinkedHashMap<>(base.filters);
                filters.put(key(origin), filter);
                m.filters = Collections.unmodifiableMap(filters);
            }
            devices.put(key(origin), device);
            m.forks = Collections.unmodifiableMap(forks);
            m.devices = Collections.unmodifiableMap(devices);
        }
        for (int[] a : path.subList(branch ? 1 : 0, path.size())) {
            run.add(new Link(a[0], a[1], a[2], a[3], 0, branch ? 0 : origin.flow, origin.capacity));
            m.links.add(a);
        }
        if (branch || endpoint) {
            var targets = new LinkedHashMap<>(base.terminals);
            if (endpoint)
                targets.remove(key(origin));
            targets.put(key(run.get(run.size() - 1)), target);
            m.terminals = Collections.unmodifiableMap(targets);
        }
        if (handoff != null) {
            int index = 0;
            while (index < run.size() && key(run.get(index)) != pack(target.x, target.y))
                index++;
            if (index == run.size())
                return null;
            var assignments = new LinkedHashMap<>(base.assignments);
            if (assignments.containsKey(key(origin)))
                assignments.put(key(run.get(index)), assignments.remove(key(origin)));
            m.assignments = Collections.unmodifiableMap(assignments);
            m.replaceGraph(base.graph().relocate(handoff, replaced, run, index));
        } else
            m.replaceGraph(base.graph().splice(replaced, run, local, branch ? origin : null));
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
