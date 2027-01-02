/*
 * Capture infrastructure and remote inputs relevant to the local routing grid.
 *
 * Referenced by MiningSite.
 * Uses LayoutGrid, PlanStep.
 */
package mod.planning.layout;

import java.util.*;
import java.util.function.IntPredicate;
import arc.math.geom.Point2;
import mod.planning.QueueTiles;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild;

/**
 * Snapshot friendly infrastructure, including remote feeds into the local
 * route. Check only on world changes. A matching planned step is handled
 * independently by PlanProgress.
 */
public final class RouteContext {
    private final Team team;
    private final DestinationField.Access access;
    private final int width, left, right, bottom, top;
    private final Map<Integer, Long> states = new HashMap<>();
    // A later manual extension can reach an existing building outside the search.
    private final Map<Integer, Long> outside = new HashMap<>();

    public RouteContext(LayoutGrid g, Team team, int width) {
        this(g, team, width, null);
    }

    public RouteContext(LayoutGrid g, Team team, int width, DestinationField.Access access) {
        this.access = access;
        this.team = team;
        this.width = width;
        left = g.left;
        right = left + g.width;
        bottom = g.bottom;
        top = bottom + g.height;
        // Follow adjacent item blocks in both directions. The core is a sink,
        // so unrelated lines on its other sides do not share capacity.
        var links = new HashMap<Integer, List<Integer>>();
        var frontier = new ArrayDeque<Integer>();
        for (Building b : team.data().buildings) {
            var block = mod.planning.PlanStep.blockOf(b);
            if (block == null || block instanceof mindustry.world.blocks.storage.CoreBlock)
                continue;
            if (block.hasItems || block.outputsItems() || block instanceof Conveyor) {
                for (int i = 0; i < block.size; i++)
                    for (int j = 0; j < block.size; j++)
                        connect(links, frontier,
                                Point2.pack(b.tileX() + block.sizeOffset + i, b.tileY() + block.sizeOffset + j));
            }
            if (b instanceof ItemBridgeBuild bridge && bridge.link != -1)
                link(links, b.pos(), bridge.link);
        }
        for (var plan : QueueTiles.plans()) {
            int pos = Point2.pack(plan.x, plan.y);
            connect(links, frontier, pos);
            if (plan.block instanceof mindustry.world.blocks.distribution.ItemBridge
                    && plan.config instanceof Point2 delta)
                link(links, pos, Point2.pack(plan.x + delta.x, plan.y + delta.y));
        }
        while (!frontier.isEmpty()) {
            int pos = frontier.remove();
            var edges = links.remove(pos);
            if (edges == null)
                continue;
            remote.add(pos);
            for (int next : edges)
                if (links.containsKey(next))
                    frontier.add(next);
            for (var dir : arc.math.geom.Geometry.d4) {
                int next = Point2.pack(Point2.x(pos) + dir.x, Point2.y(pos) + dir.y);
                remote.add(next);
                if (links.containsKey(next))
                    frontier.add(next);
            }
        }
        for (Building b : team.data().buildings)
            if (relevant(b))
                states.put(key(b), state(b));
            else if (b.block.hasItems || b.block.outputsItems())
                outside.put(key(b), state(b));
        for (var plan : QueueTiles.plans())
            if (plan.block instanceof Conveyor && dependsOn(plan.x, plan.y)) {
                int pos = plan.x + width * plan.y;
                projected.put(pos, belt(plan.block, plan.rotation));
                states.remove(pos);
            }
    }

    private final Set<Integer> remote = new HashSet<>();
    private final Map<Integer, Long> projected = new HashMap<>();

    private static void link(Map<Integer, List<Integer>> links, int from, int to) {
        links.computeIfAbsent(from, k -> new ArrayList<>()).add(to);
        links.computeIfAbsent(to, k -> new ArrayList<>()).add(from);
    }

    private void connect(Map<Integer, List<Integer>> links, Queue<Integer> frontier, int pos) {
        links.computeIfAbsent(pos, k -> new ArrayList<>());
        if (dependsOn(Point2.x(pos), Point2.y(pos)))
            frontier.add(pos);
    }

    public boolean dependsOn(int x, int y) {
        return x >= left - 1 && x <= right && y >= bottom - 1 && y <= top || access != null && access.contains(x, y)
                || remote.contains(Point2.pack(x, y));
    }

    public boolean connected(int pos) {
        return remote.contains(pos);
    }

    private boolean joinsNetwork(Building b) {
        if (b instanceof ItemBridgeBuild bridge && bridge.link != -1 && connected(bridge.link))
            return true;
        var block = mod.planning.PlanStep.blockOf(b);
        if (block == null)
            return true;
        for (int i = 0; i < block.size; i++)
            for (int j = 0; j < block.size; j++)
                if (connected(Point2.pack(b.tileX() + block.sizeOffset + i, b.tileY() + block.sizeOffset + j)))
                    return true;
        return false;
    }

    public static boolean passive(mindustry.world.Block block) {
        return block instanceof mindustry.world.blocks.defense.Wall && !block.hasItems && !block.outputsItems();
    }

    private boolean relevant(Building b) {
        return dependsOn(b.tileX(), b.tileY()) || b instanceof ItemBridgeBuild bridge && bridge.link != -1
                && dependsOn(Point2.x(bridge.link), Point2.y(bridge.link));
    }

    private static long belt(mindustry.world.Block block, int rotation) {
        return ((long) block.id << 8) | rotation;
    }

    public long estimatedBytes() {
        return 80L * (remote.size() + states.size() + outside.size() + projected.size());
    }

    private int key(Building b) {
        return b.tileX() + width * b.tileY();
    }

    private long state(Building b) {
        // The same drill changes from ConstructBuild to DrillBuild during construction.
        var block = mod.planning.PlanStep.blockOf(b);
        if (block instanceof mindustry.world.blocks.production.Drill)
            return ((long) block.id << 8) | (b.enabled ? 4L : 0L);
        int link = b instanceof ItemBridgeBuild bridge ? bridge.link : -1;
        return ((long) link << 32) | ((long) b.block.id << 8) | (b.rotation & 3) | (b.enabled ? 4L : 0L);
    }

    private boolean receives(Building b, BitSet outlets) {
        var block = mod.planning.PlanStep.blockOf(b);
        if (block == null || outlets.isEmpty())
            return false;
        int start = key(b) + block.sizeOffset * (width + 1);
        for (int i = 0; i < block.size; i++, start += width) {
            int p = outlets.nextSetBit(start);
            if (p >= 0 && p < start + block.size)
                return true;
        }
        return false;
    }

    private boolean touches(Building b, IntPredicate planned) {
        if (b instanceof ItemBridgeBuild bridge && bridge.link != -1) {
            var target = mindustry.Vars.world.tile(bridge.link);
            if (target != null && planned.test(target.x + width * target.y))
                return true;
        }
        var block = mod.planning.PlanStep.blockOf(b);
        if (block == null)
            return true;
        int left = b.tileX() + block.sizeOffset, bottom = b.tileY() + block.sizeOffset;
        int right = Math.min(width - 1, left + block.size);
        for (int y = Math.max(0, bottom - 1); y <= bottom + block.size; y++)
            for (int x = Math.max(0, left - 1); x <= right; x++)
                if (planned.test(y * width + x))
                    return true;
        return false;
    }

    public java.util.function.BooleanSupplier watch(BitSet planned, boolean edited, BitSet outlets) {
        return watch(planned::get, edited, outlets);
    }

    public java.util.function.BooleanSupplier watch(IntPredicate planned, boolean edited, BitSet outlets) {
        // A planned crossing may replace an existing belt. Removing or
        // rotating that original belt invalidates the crossing assumption.
        return () -> {
            for (var entry : projected.entrySet()) {
                int x = entry.getKey() % width, y = entry.getKey() / width;
                var order = QueueTiles.pending(Point2.pack(x, y));
                if (order != null) {
                    if (belt(order.block, order.rotation) != entry.getValue())
                        return false;
                } else {
                    var built = mindustry.Vars.world.build(x, y);
                    if (built == null || built.team != team || !built.enabled
                            || belt(built.block, built.rotation) != entry.getValue())
                        return false;
                }
            }
            int seen = 0;
            for (Building b : team.data().buildings) {
                // Edits can extend beyond the original search window.
                if (!relevant(b)) {
                    if ((b.block.hasItems || b.block.outputsItems()) && touches(b, planned) && !receives(b, outlets)
                            && !planned.test(key(b)) && !Objects.equals(outside.get(key(b)), state(b)))
                        return false;
                    continue;
                }
                int pos = key(b);
                if (projected.containsKey(pos))
                    continue;
                Long expected = states.get(pos);
                if (expected == null) {
                    // Placement and ore occupancy are checked independently.
                    if (passive(mod.planning.PlanStep.blockOf(b)))
                        continue;
                    // Manual routes depend on adjacent feeds and remote bridge inputs.
                    if (!planned.test(pos)
                            && (!edited && joinsNetwork(b) || touches(b, planned) && !receives(b, outlets)))
                        return false;
                    continue;
                }
                if (expected.longValue() != state(b))
                    return false;
                seen++;
            }
            return seen == states.size();
        };
    }
}
