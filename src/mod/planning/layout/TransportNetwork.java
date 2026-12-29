/*
 * Capture friendly transport connectivity and direction for routing decisions.
 *
 * Referenced by SideFeedIsolation, ItemRoutes, MiningDemand.
 */
package mod.planning.layout;

import java.util.*;
import mindustry.Vars;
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

    // A junction continues straight through its independent channel.
    private static Building forward(Building b) {
        Building to = b.front();
        while (to != null && to.team == b.team && to.block instanceof mindustry.world.blocks.distribution.Junction)
            to = to.nearby(b.rotation);
        return to;
    }

    private void edge(Building from, Building to) {
        if (to != null && to.team == from.team && to.enabled) {
            downstream.computeIfAbsent(from.pos(), k -> new ArrayList<>()).add(to);
            upstream.computeIfAbsent(to.pos(), k -> new ArrayList<>()).add(from);
        }
    }

    private static boolean accepts(Building b, Building from) {
        if (!b.enabled || from.team != b.team)
            return false;
        if (b instanceof ItemBridgeBuild bridge) {
            var end = Vars.world.tile(bridge.link);
            if (end == null || !((mindustry.world.blocks.distribution.ItemBridge) b.block).linkValid(b.tile, end))
                return false;
            var edge = mindustry.world.Edges.getFacingEdge(from, b);
            return edge != null && b.relativeTo(edge) != b.relativeTo(end);
        }
        return b.block instanceof Router || b instanceof CoreBuild || b.block instanceof Conveyor && b.front() != from;
    }

    public TransportNetwork() {
        var team = Vars.player.team();
        var queue = new ArrayDeque<Building>();
        var sources = new ArrayList<DrillBuild>();
        for (Building b : team.data().buildings) {
            if (!b.enabled)
                continue;
            if (b instanceof CoreBuild)
                queue.add(b);
            else if (b instanceof DrillBuild d && d.dominantItem != null)
                sources.add(d);
            else if (b.block instanceof Conveyor) {
                Building to = forward(b);
                if (to != null && accepts(to, b))
                    edge(b, to);
            } else if (b.block instanceof Router) {
                for (Building to : b.proximity)
                    if (accepts(to, b))
                        edge(b, to);
            } else if (b instanceof ItemBridgeBuild bridge) {
                if (bridge.link != -1) {
                    Building to = Vars.world.build(bridge.link);
                    if (to instanceof ItemBridgeBuild
                            && ((mindustry.world.blocks.distribution.ItemBridge) b.block).linkValid(b.tile, to.tile))
                        edge(b, to);
                } else
                    for (Building to : b.proximity)
                        if (!(to instanceof ItemBridgeBuild) && emits(b, to.tileX(), to.tileY(), null)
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
        for (Building b : team.data().buildings)
            if (b.block instanceof Conveyor) {
                for (Building from : b.proximity)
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
            for (Building b : d.proximity)
                if (b.team == team && accepts(b, d) && (b instanceof CoreBuild || next.containsKey(b.pos())))
                    outputs.add(b);
            outputs.sort(Comparator.comparingInt(Building::pos));
            // A router can send the same item to several branches. Identify all
            // possible feeds separately from the single-path capacity estimate.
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
            // Divide each producer among live outlets and redistribute only the
            // unaccepted remainder. A shared suffix sees every upstream allocation.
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

    // Follow straight runs iteratively. Only branch at actual splitters.
    // Mark splitters on this path so router loops cannot recirculate supply.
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
        // A junction only forwards the opposite input. Walking a straight
        // run avoids treating its idle channel as a potential side producer.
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
