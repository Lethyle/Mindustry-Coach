/*
 * Dry-run placements against live game constraints without queuing them.
 *
 * Referenced by ConveyorEdit, ItemRoutes.
 * Uses BuildPlan, TransportNetwork, LayoutGrid.
 */
package mod.planning.layout;

import arc.struct.Seq;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.type.Item;
import mindustry.world.Build;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.distribution.Junction;

/**
 * Game-thread dry runs only. Never submit the preview to the player's queue.
 */
public final class PlacementRules {
    private static Seq<BuildPlan> line(mindustry.world.Block belt, int x, int y, int dx, int dy, int count) {
        Seq<BuildPlan> plans = new Seq<>();
        int rotation = dx == 1 ? 0 : dy == 1 ? 1 : dx == -1 ? 2 : 3;
        for (int i = 0; i < count; i++)
            plans.add(new BuildPlan(x + i * dx, y + i * dy, rotation, belt));
        return plans;
    }

    /**
     * Native perpendicular replacement, preserving the original conveyor's inputs.
     */
    public static boolean crossable(Building b, Team team, mindustry.world.Block belt) {
        if (b.team != team || !(b.block instanceof Conveyor))
            return false;
        int x = b.tileX(), y = b.tileY(), dx = b.rotation % 2, dy = 1 - dx;
        var back = b.back();
        if (back == null || !(back.block instanceof Conveyor) || back.front() != b || b.front() == null)
            return false;
        for (int sign : new int[] { -1, 1 })
            if (TransportNetwork.emits(Vars.world.build(x + dx * sign, y + dy * sign), x, y, null))
                return false;
        var plans = line(belt == null ? Blocks.conveyor : belt, x - dx, y - dy, dx, dy, 3);
        return plans.first().block.getReplacement(plans.get(1), plans) == Blocks.junction
                && Build.validPlace(Blocks.junction, team, x, y, 0);
    }

    static void capture(LayoutGrid g, Team team, Item item) {
        // A retained collection is part of this operation. Only its exact
        // installed edges may feed the next cell without a protective junction.
        boolean cross = Blocks.junction.unlockedNowHost() && !Blocks.junction.isBanned();
        int[] dirs = { 1, g.width, -1, -g.width };
        for (int y = 1; y < g.height - 1; y++)
            for (int x = 1; x < g.width - 1; x++) {
                int p = y * g.width + x, wx = g.x(p), wy = g.y(p);
                if (g.retained.containsKey(p))
                    continue;
                Building b = Vars.world.build(wx, wy);
                if (b != null && b.team == team && b.block instanceof Conveyor && !g.free[p] && g.residual[p] == 0
                        && cross) {
                    int dx = b.rotation % 2, dy = 1 - dx;
                    if (crossable(b, team, g.belt)) {
                        // This is a proposed replacement, not an installed junction.
                        g.installedPath[p] = false;
                        g.axis[p] = dx + dy * g.width;
                        g.requiredTarget[p] = 0;
                        g.free[p] = g.junction[p] = true;
                    }
                    continue;
                }
                if (b != null && b.team == team && b.block instanceof Junction) {
                    // Only an unused perpendicular channel may be borrowed.
                    int mask = 0;
                    for (int d : dirs)
                        if (TransportNetwork.emits(Vars.world.build(g.x(p + d), g.y(p + d)), wx, wy, null))
                            mask |= Math.abs(d) == 1 ? 1 : 2;
                    if (mask == 1 || mask == 2) {
                        g.installedPath[p] = true;
                        g.existingJunctions.set(p);
                        g.axis[p] = mask == 1 ? g.width : 1;
                        g.free[p] = g.junction[p] = true;
                    }
                    continue;
                }
                if (b != null || !g.free[p])
                    continue;
                for (int d : dirs) {
                    // A belt facing into the selected building cannot take its output back.
                    if (g.destination[p + d] || g.retained.getOrDefault(p + d, -1) == p)
                        continue;
                    var from = Vars.world.build(g.x(p + d), g.y(p + d));
                    if ((from == null || from.team != team || !TransportNetwork.emits(from, wx, wy, item))
                            && !mod.planning.QueueTiles.emits(g.x(p + d), g.y(p + d), wx, wy, item))
                        continue;
                    g.bridgeFree[p] = false;
                    int axis = Math.abs(d) == 1 ? g.width : 1;
                    if (!cross || g.axis[p] != 0 && g.axis[p] != axis
                            || !Build.validPlace(Blocks.junction, team, wx, wy, 0)) {
                        g.free[p] = false;
                        break;
                    }
                    g.axis[p] = axis;
                    g.junction[p] = true;
                }
            }
        if (g.bridgeRange > 1)
            captureSpans(g);
        g.localBridges = true;
    }

    private static void captureSpans(LayoutGrid g) {
        for (int p = 0; p < g.size; p++)
            if (g.free[p] && g.bridgeFree[p] && g.axis[p] == 0)
                for (int d : new int[] { 1, g.width }) {
                    int end = p + d;
                    if (g.free[end])
                        continue;
                    while (end < g.size && end - p <= d * g.bridgeRange && !g.free[end] && end % g.width != 0
                            && end % g.width != g.width - 1 && !g.destination[end])
                        end += d;
                    if (end >= g.size || end - p > d * g.bridgeRange || !g.free[end] || !g.bridgeFree[end]
                            || g.axis[end] != 0)
                        continue;
                    var plans = line(g.belt == null ? Blocks.conveyor : g.belt, g.x(p), g.y(p), d == 1 ? 1 : 0,
                            d == 1 ? 0 : 1, 1 + (end - p) / d);
                    plans.first().block.handlePlacementLine(plans);
                    if (plans.size == 2 && plans.first().block == Blocks.itemBridge
                            && plans.peek().block == Blocks.itemBridge) {
                        g.hasSpans = true;
                        g.spans[p * 4 + (d == 1 ? 0 : 1)] = end;
                        g.spans[end * 4 + (d == 1 ? 2 : 3)] = p;
                    }
                }
    }
}
