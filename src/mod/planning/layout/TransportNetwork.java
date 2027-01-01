/*
 * Capture friendly transport connectivity and direction for routing decisions.
 *
 * Referenced by SideFeedIsolation, ItemRoutes, MiningDemand.
 */
package mod.planning.layout;

import java.util.*;
import mindustry.Vars;
import mod.planning.QueueTiles;
import arc.math.geom.Point2;
import mindustry.world.blocks.distribution.Junction;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.gen.Building;
import mindustry.type.Item;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.distribution.Router;
import mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild;
import mindustry.world.blocks.production.Drill.DrillBuild;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;

/**
 * Game-thread snapshot. Work scales with friendly buildings, independent of
 * world area.
 */
public final class TransportNetwork {
    private final Map<Integer, List<Building>> downstream = new HashMap<>();
    private final Map<Integer, Building> next = new HashMap<>();
    private final Map<Integer, Float> load = new HashMap<>();
    private final Map<Integer, Set<Item>> cargo = new HashMap<>();
    private final Map<Integer, Float> allocated = new HashMap<>();
    private final Map<Integer, String> contacts = new HashMap<>();

    public float allocated(Building drill) {
        return drill == null ? 0 : allocated.getOrDefault(drill.pos(), 0f);
    }

    public String diagnostic(Building drill) {
        if (drill == null)
            return "missing";
        return contacts.getOrDefault(drill.pos(), drill.block.name + " enabled=" + drill.enabled + " no active source");
    }

    private final Set<Integer> served = new HashSet<>();
    private final Set<Item> supplied = new HashSet<>();
    private final Set<Item> produced = new HashSet<>();
    private final Map<Integer, List<Building>> upstream = new HashMap<>();

    private final Set<Integer> occupied = new HashSet<>();

    // Detached transport tiles never enter the world or its update groups.
    private final Map<Integer, Building> projected = new HashMap<>();
    private final Map<Integer, Integer> bridges = new HashMap<>();

    private Building at(int x, int y) {
        int pos = Point2.pack(x, y);
        if (projected.containsKey(pos))
            return projected.get(pos);
        var b = Vars.world.build(x, y);
        return b != null && QueueTiles.removing(b.pos()) ? null : b;
    }

    private Building forward(Building b) {
        int dx = arc.math.geom.Geometry.d4x(b.rotation), dy = arc.math.geom.Geometry.d4y(b.rotation);
        Building to = at(b.tileX() + dx, b.tileY() + dy);
        while (to != null && to.enabled && to.team == b.team && to.block instanceof Junction)
            to = at(to.tileX() + dx, to.tileY() + dy);
        return to;
    }

    private void project(int x, int y, mindustry.world.Block block, int rotation, Object config) {
        int pos = Point2.pack(x, y);
        Building b = null;
        if (block instanceof Conveyor || block instanceof Junction || block instanceof ItemBridge) {
            b = Building.create();
            b.block = block;
            b.team = Vars.player.team();
            b.tile = Vars.world.tile(x, y);
            if (b.tile == null)
                return;
            b.rotation = rotation;
            b.enabled = true;
            b.x = b.tile.worldx();
            b.y = b.tile.worldy();
            if (block instanceof ItemBridge && config instanceof Point2 relative)
                bridges.put(pos, Point2.pack(x + relative.x, y + relative.y));
        }
        projected.put(pos, b);
    }

    private Iterable<Building> neighbors(Building b) {
        if (projected.isEmpty() && !QueueTiles.hasRemovals())
            return b.proximity;
        var result = new ArrayList<Building>();
        for (Building near : b.proximity)
            if (at(near.tileX(), near.tileY()) == near)
                result.add(near);
        if (!projected.isEmpty()) {
            int x = b.tileX() + b.block.sizeOffset, y = b.tileY() + b.block.sizeOffset, n = b.block.size;
            for (int i = 0; i < n; i++) {
                for (Building near : new Building[] { at(x + i, y - 1), at(x + i, y + n), at(x - 1, y + i),
                        at(x + n, y + i) })
                    if (near != null && !result.contains(near))
                        result.add(near);
            }
        }
        return result;
    }

    private int bridgeTarget(Building b) {
        return b instanceof ItemBridgeBuild bridge ? bridge.link : bridges.getOrDefault(b.pos(), -1);
    }

    private boolean validLink(Building b, Building end) {
        if (end == null || end.block != b.block || end.team != b.team || end == b || bridgeTarget(end) == b.pos())
            return false;
        int dx = Math.abs(b.tileX() - end.tileX()), dy = Math.abs(b.tileY() - end.tileY());
        return (dx == 0 || dy == 0) && dx + dy <= ((ItemBridge) b.block).range;
    }

    private void edge(Building from, Building to) {
        if (to != null && to.team == from.team && to.enabled) {
            downstream.computeIfAbsent(from.pos(), k -> new ArrayList<>()).add(to);
            upstream.computeIfAbsent(to.pos(), k -> new ArrayList<>()).add(from);
        }
    }

    private boolean accepts(Building b, Building from) {
        if (!b.enabled || from.team != b.team || QueueTiles.removing(b.pos()))
            return false;
        if (b.block instanceof ItemBridge) {
            int pos = bridgeTarget(b);
            Building end = at(Point2.x(pos), Point2.y(pos));
            return validLink(b, end) && b.relativeTo(from) != b.relativeTo(end);
        }
        return b.block instanceof Router || b instanceof CoreBuild
                || b.block instanceof Conveyor && at(b.tileX() + arc.math.geom.Geometry.d4x(b.rotation),
                        b.tileY() + arc.math.geom.Geometry.d4y(b.rotation)) != from;
    }

    private final List<Integer> openEnds = new ArrayList<>();

    boolean hasOpenEnds() {
        return !openEnds.isEmpty();
    }

    // A local handoff can reach a remote core. Include candidate access
    // tiles before capturing direction, capacity and item compatibility.
    public void includeAccess(int[] bounds, DestinationField.Access access) {
        for (int pos : next.keySet()) {
            int x = Point2.x(pos), y = Point2.y(pos);
            if (access.contains(x, y)) {
                bounds[0] = Math.min(bounds[0], x);
                bounds[1] = Math.min(bounds[1], y);
                bounds[2] = Math.max(bounds[2], x);
                bounds[3] = Math.max(bounds[3], y);
            }
        }
    }

    // Only expand a search when its border would clip a nearby broken line.
    public int repairPadding(LayoutGrid g) {
        int pad = 0;
        for (int pos : openEnds) {
            int x = Point2.x(pos) - g.left, y = Point2.y(pos) - g.bottom;
            int extra = Math.max(Math.max(1 - x, x - g.width + 2), Math.max(1 - y, y - g.height + 2));
            if (extra <= g.side + 1)
                pad = Math.max(pad, extra);
        }
        return pad;
    }

    public TransportNetwork() {
        var team = Vars.player.team();
        var queue = new ArrayDeque<Building>();
        var sources = new ArrayList<DrillBuild>();
        for (var plan : QueueTiles.plans())
            if (plan.block.size == 1)
                project(plan.x, plan.y, plan.block, plan.rotation, plan.config);
        var buildings = new ArrayList<Building>();
        for (Building b : team.data().buildings) {
            if (QueueTiles.removing(b.pos()) || projected.containsKey(b.pos()))
                continue;
            if (b instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild site
                    && site.current instanceof Conveyor)
                project(b.tileX(), b.tileY(), site.current, b.rotation, null);
            else
                buildings.add(b);
        }
        for (var b : projected.values())
            if (b != null)
                buildings.add(b);
        for (Building b : buildings) {
            if (!b.enabled)
                continue;
            if (b instanceof CoreBuild)
                queue.add(b);
            else if (b instanceof DrillBuild d && d.dominantItem != null)
                sources.add(d);
            else if (b.block instanceof Conveyor) {
                Building to = forward(b);
                if (to == null && looseEnd(b) && !projected.containsKey(b.pos())
                        && b.block == mindustry.content.Blocks.conveyor)
                    openEnds.add(b.pos());
                if (to != null && accepts(to, b))
                    edge(b, to);
            } else if (b.block instanceof Router) {
                for (Building to : neighbors(b))
                    if (accepts(to, b))
                        edge(b, to);
            } else if (b.block instanceof ItemBridge) {
                int link = bridgeTarget(b);
                if (link != -1) {
                    var to = at(Point2.x(link), Point2.y(link));
                    if (validLink(b, to))
                        edge(b, to);
                } else
                    for (var to : neighbors(b))
                        if (!(to.block instanceof ItemBridge) && emits(b, to.tileX(), to.tileY(), null)
                                && accepts(to, b))
                            edge(b, to);
            }
        }
        // Reverse traversal excludes cycles and dead ends. Choose ties by position.
        var roots = new ArrayList<>(queue);
        roots.sort(Comparator.comparingInt(Building::pos));
        queue.clear();
        queue.addAll(roots);
        while (!queue.isEmpty()) {
            Building to = queue.remove();
            var incoming = upstream.get(to.pos());
            if (incoming == null)
                continue;
            incoming.sort(Comparator.comparingInt(Building::pos));
            for (Building from : incoming)
                if (next.putIfAbsent(from.pos(), to) == null)
                    queue.add(from);
        }
        // Upstream reachability includes idle belts.
        for (Building b : buildings)
            if (b.block instanceof Conveyor) {
                for (Building from : neighbors(b))
                    if (from != b.front() && emits(from, b.tileX(), b.tileY(), null)) {
                        if (from.block instanceof mindustry.world.blocks.distribution.Junction) {
                            int dir = b.relativeTo(from);
                            Building src = from;
                            while (src != null && src.block instanceof mindustry.world.blocks.distribution.Junction)
                                src = src.nearby(dir);
                            if (src == null || !emits(src, src.tileX() + arc.math.geom.Geometry.d4x((dir + 2) % 4),
                                    src.tileY() + arc.math.geom.Geometry.d4y((dir + 2) % 4), null))
                                continue;
                            if (src.block instanceof Conveyor)
                                continue;
                        }
                        if (!(from.block instanceof Conveyor))
                            queue.add(b);
                    }
            }
        while (!queue.isEmpty()) {
            Building b = queue.remove();
            if (!occupied.add(b.pos()))
                continue;
            for (Building to : downstream.getOrDefault(b.pos(), Collections.emptyList()))
                queue.add(to);
        }
        sources.sort(Comparator.comparingInt(Building::pos));
        for (DrillBuild d : sources) {
            Item item = d.dominantItem;
            produced.add(item);
            var outputs = new ArrayList<Building>();
            for (Building b : neighbors(d))
                if (b.team == team && accepts(b, d) && (b instanceof CoreBuild || next.containsKey(b.pos())))
                    outputs.add(b);
            outputs.sort(Comparator.comparingInt(Building::pos));
            // A router has multiple possible feeds even when capacity follows a single
            // path.
            queue.addAll(outputs);
            while (!queue.isEmpty()) {
                Building b = queue.remove();
                if (b instanceof CoreBuild || !cargo.computeIfAbsent(b.pos(), k -> new HashSet<>()).add(item))
                    continue;
                occupied.add(b.pos());
                for (Building to : downstream.getOrDefault(b.pos(), Collections.emptyList()))
                    if (next.containsKey(to.pos()))
                        queue.add(to);
            }
            float remaining = 60f * d.dominantItems
                    / ((mindustry.world.blocks.production.Drill) d.block).getDrillTime(item);
            // A shared suffix carries allocations from every upstream producer.
            float requested = remaining;
            visits = 0;
            remaining = allocate(outputs, remaining);
            allocated.put(d.pos(), requested - remaining);
            var report = new StringBuilder(item.name).append(" ore=").append(d.dominantItems).append(" requested=")
                    .append(requested).append(" remaining=").append(remaining);
            for (var b : d.proximity)
                if (b.block.outputsItems() || b instanceof CoreBuild)
                    report.append(" ").append(b.tileX()).append(",").append(b.tileY()).append("/").append(b.block.name)
                            .append(!accepts(b, d) ? ":reject" : outputs.contains(b) ? ":routed" : ":dead-end");
            contacts.put(d.pos(), report.toString());
            if (remaining < requested)
                supplied.add(item);
            if (remaining <= .00001f)
                served.add(d.pos());
        }
    }

    private float allocate(List<Building> outputs, float amount) {
        if (outputs.isEmpty())
            return amount;
        float share = amount / outputs.size();
        for (Building b : outputs)
            amount -= reserve(b, share);
        if (amount > .00001f && outputs.size() > 1)
            for (Building b : outputs) {
                amount -= reserve(b, amount);
                if (amount <= .00001f)
                    break;
            }
        return Math.max(0, amount);
    }

    // Path-local splitter marks prevent recirculation through router loops.
    private int visits;
    private final Set<Integer> visiting = new HashSet<>();

    private float reserve(Building start, float amount) {
        Building end = start;
        while (!(end instanceof CoreBuild) && !(end.block instanceof Router)) {
            if (end.block instanceof Conveyor belt)
                amount = Math.min(amount, belt.displayedSpeed - load.getOrDefault(end.pos(), 0f));
            if (amount <= .00001f)
                return 0;
            end = next.get(end.pos());
            if (end == null)
                return 0;
        }
        if (end.block instanceof Router) {
            if (visiting.size() >= 128 || ++visits > 4096 || !visiting.add(end.pos()))
                return 0;
            var exits = new ArrayList<Building>();
            for (var b : downstream.getOrDefault(end.pos(), Collections.emptyList()))
                if (b instanceof CoreBuild || next.containsKey(b.pos()))
                    exits.add(b);
            exits.sort(Comparator.comparingInt(Building::pos));
            amount -= allocate(exits, amount);
            visiting.remove(end.pos());
        }
        for (Building b = start; b != end; b = next.get(b.pos()))
            load.merge(b.pos(), amount, Float::sum);
        return amount;
    }

    public static boolean emits(Building b, int x, int y, Item desired) {
        if (b == null || b instanceof CoreBuild || b.block instanceof mindustry.world.blocks.defense.turrets.ItemTurret)
            return false;
        if (b instanceof DrillBuild d)
            return desired == null || d.dominantItem != desired;
        if (b instanceof ItemBridgeBuild bridge) {
            if (bridge.link != -1)
                return false;
            for (int i = 0; i < bridge.incoming.size; i++) {
                var t = Vars.world.tile(bridge.incoming.get(i));
                if (t != null && b.relativeTo(t) == b.relativeTo(x, y))
                    return false;
            }
            return true;
        }
        // A junction forwards only the opposite input.
        if (b.block instanceof mindustry.world.blocks.distribution.Junction) {
            int dx = b.tileX() - x, dy = b.tileY() - y;
            if (Math.abs(dx) + Math.abs(dy) != 1)
                return true;
            Building source = b;
            do {
                x = source.tileX();
                y = source.tileY();
                source = Vars.world.build(x + dx, y + dy);
            } while (source != null && source.block instanceof mindustry.world.blocks.distribution.Junction);
            return emits(source, x, y, desired);
        }
        if (!b.block.outputsItems())
            return false;
        if (b.block instanceof Router)
            return true;
        if (b.block instanceof Conveyor || b.block.rotatedOutput(b.tileX(), b.tileY(), b.tile))
            return b.relativeTo(x, y) == b.rotation;
        return true;
    }

    public boolean reachesCoreWithout(Building b, Building excluded) {
        while (b != null && b != excluded) {
            if (b instanceof CoreBuild)
                return true;
            b = next.get(b.pos());
        }
        return false;
    }

    // Disconnected drills have no allocation yet. Reserve their full production
    // once per drill, even when several of its tiles feed the same line.
    float disconnectedLoad(Building end, Item item) {
        var seen = new HashSet<Integer>();
        var pending = new ArrayDeque<Building>();
        pending.add(end);
        float rate = 0;
        while (!pending.isEmpty()) {
            var b = pending.remove();
            if (!seen.add(b.pos()))
                continue;
            if (b.team != end.team || !b.enabled || projected.containsKey(b.pos()) || QueueTiles.removing(b.pos()))
                return Float.POSITIVE_INFINITY;
            if (b instanceof DrillBuild drill) {
                if (drill.dominantItem != item || drill.dominantItems <= 0)
                    return Float.POSITIVE_INFINITY;
                rate += 60f * drill.dominantItems
                        / ((mindustry.world.blocks.production.Drill) b.block).getDrillTime(item);
                continue;
            }
            if (b.block != end.block || b.items != null && b.items.total() != b.items.get(item))
                return Float.POSITIVE_INFINITY;
            for (var input : neighbors(b))
                if (emits(input, b.tileX(), b.tileY(), null))
                    pending.add(input);
        }
        return rate;
    }

    public boolean hasFeed(Building b) {
        return occupied.contains(b.pos());
    }

    public boolean unassigned(Building b) {
        while (!(b instanceof CoreBuild)) {
            if (!(b.block instanceof Conveyor) || occupied.contains(b.pos()) || cargo.containsKey(b.pos()))
                return false;
            b = next.get(b.pos());
            if (b == null)
                return false;
        }
        return true;
    }

    public int outlet(Building b) {
        while (next.containsKey(b.pos()) && !(next.get(b.pos()) instanceof CoreBuild))
            b = next.get(b.pos());
        return b.pos();
    }

    public boolean routed(Building b) {
        return next.containsKey(b.pos());
    }

    public float estimatedLoad(Building building) {
        return load.getOrDefault(building.pos(), 0f);
    }

    public static final class Path {
        public final int pos, core, outlet, rotation;
        public final float capacity;
        public final Path next;
        public final mindustry.world.Block block;

        public final int missing;
        public final boolean repaired;

        Path(Building b, Path tail, int core, float spare) {
            this(b, tail, core, spare, 0);
        }

        Path(Building b, Path tail, int core, float spare, int missing) {
            this.missing = missing;
            repaired = missing > 0 || tail != null && tail.repaired;
            pos = b.pos();
            rotation = b.rotation;
            block = b.block;
            next = tail;
            this.core = core;
            outlet = tail == null ? pos : tail.outlet;
            capacity = tail == null ? spare : Math.min(spare, tail.capacity);
        }
    }

    private final Map<Integer, Path> paths = new HashMap<>();

    public Path path(Building start) {
        if (start == null)
            return null;
        if (paths.containsKey(start.pos()))
            return paths.get(start.pos());
        var stack = new ArrayDeque<Building>();
        Building b = start;
        while (b != null && !(b instanceof CoreBuild) && !paths.containsKey(b.pos())) {
            stack.push(b);
            b = next.get(b.pos());
        }
        if (b == null)
            return null;
        Path path = paths.get(b.pos());
        int core = path == null ? b.pos() : path.core;
        while (!stack.isEmpty()) {
            var part = stack.pop();
            float limit = part.block instanceof Conveyor c ? c.displayedSpeed : Float.POSITIVE_INFINITY;
            path = new Path(part, path, core, Math.max(0, limit - estimatedLoad(part)));
            paths.put(part.pos(), path);
        }
        return path;
    }

    public void captureHandoffs(LayoutGrid g, Item item) {
        Map<Integer, Path> routes = new HashMap<>();
        for (int p = 0; p < g.size; p++) {
            if (g.residual[p] <= 0 && projected.isEmpty())
                continue;
            int pos = Point2.pack(g.x(p), g.y(p));
            var future = projected.get(pos);
            if (p % g.width != 0 && p % g.width != g.width - 1 && p >= g.width && p < g.size - g.width && future != null
                    && future.block == g.belt && routed(future) && (carries(future, item) || unassigned(future))) {
                var path = path(future);
                g.residual[p] = path.capacity;
                g.suffix[p] = path.outlet;
                g.requiredTarget[p] = p + new int[] { 1, g.width, -1, -g.width }[future.rotation];
            }
            if (g.residual[p] > 0 && at(g.x(p), g.y(p)) != null) {
                var path = path(at(g.x(p), g.y(p)));
                if (path != null)
                    routes.put(pos, path);
            }
        }
        BeltGap.connect(g, routes);
        g.handoffs = Collections.unmodifiableMap(routes);
    }

    public float spare(Building start) {
        float capacity = Float.POSITIVE_INFINITY;
        for (Building b = start; !(b instanceof CoreBuild); b = next.get(b.pos())) {
            if (!next.containsKey(b.pos()))
                return 0;
            if (b.block instanceof Conveyor c)
                capacity = Math.min(capacity, c.displayedSpeed - load.getOrDefault(b.pos(), 0f));
        }
        return Math.max(0, capacity);
    }

    public boolean carries(Building b, Item item) {
        return cargo.getOrDefault(b.pos(), Collections.emptySet()).contains(item);
    }

    public boolean served(Building b) {
        return b != null && served.contains(b.pos());
    }

    public boolean supplied(Item item) {
        return supplied.contains(item);
    }

    public boolean produced(Item item) {
        return produced.contains(item);
    }

    public static boolean looseEnd(Building b) {
        return b.block instanceof Conveyor && b.front() == null;
    }
}
