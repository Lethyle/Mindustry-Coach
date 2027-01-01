/*
 * Apply common conveyor and bridge policy to proposed item paths.
 *
 * Referenced by MiningPlanAdapter, MiningSite, PlanDebug.
 * Uses PlanStep, TransportNetwork, BeltGap.
 */
package mod.planning.layout;

import java.util.List;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.game.Team;
import mindustry.world.*;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild;
import mod.planning.PlanStep;
import mod.planning.PlanStep.State;

public final class ItemRoutes {
    private ItemRoutes() {
    }

    public static void capture(LayoutGrid grid, Team team, TransportNetwork network, mindustry.type.Item item) {
        Block belt = grid.belt == null ? Blocks.conveyor : grid.belt;
        grid.beltRate = ((mindustry.world.blocks.distribution.Conveyor) belt).displayedSpeed;
        if (mod.mining.MiningDemand.available(Blocks.itemBridge)) {
            grid.bridgeRange = ((ItemBridge) Blocks.itemBridge).range;
        }
        for (int p = 0; p < grid.size; p++) {
            if (!grid.free[p]) {
                // Only a dangling endpoint may turn.
                if (p % grid.width == 0 || p % grid.width == grid.width - 1 || p < grid.width
                        || p >= grid.size - grid.width)
                    continue;
                mindustry.gen.Building b = Vars.world.build(grid.x(p), grid.y(p));
                if (b == null || b.team != team)
                    continue;
                if (b.block == belt) {
                    grid.installedPath[p] = true;
                    if (network.carries(b, item) || network.unassigned(b))
                        grid.residual[p] = network.spare(b);
                    grid.free[p] = grid.residual[p] > 0 || TransportNetwork.looseEnd(b) && !network.hasFeed(b);
                    if (grid.residual[p] > 0)
                        grid.suffix[p] = network.outlet(b);
                    if (TransportNetwork.looseEnd(b))
                        continue;
                    grid.requiredTarget[p] = p
                            + (b.rotation == 0 ? 1 : b.rotation == 1 ? grid.width : b.rotation == 2 ? -1 : -grid.width);
                } else if (b.block == Blocks.itemBridge) {
                    int link = ((ItemBridge.ItemBridgeBuild) b).link;
                    Tile target = link == -1 ? null : Vars.world.tile(link);
                    grid.installedPath[p] = true;
                    grid.bridgeFree[p] = !network.routed(b);
                    if (target != null) {
                        int tx = target.x - grid.left, ty = target.y - grid.bottom;
                        grid.requiredTarget[p] = tx > 0 && tx < grid.width - 1 && ty > 0 && ty < grid.height - 1
                                ? ty * grid.width + tx
                                : -1;
                    }
                }
                continue;
            }
            grid.bridgeFree[p] = grid.bridgeRange > 1
                    && Build.validPlace(Blocks.itemBridge, team, grid.x(p), grid.y(p), 0);
            grid.free[p] = belt.unlockedNowHost() && Build.validPlace(belt, team, grid.x(p), grid.y(p), 0);
        }
        if (belt == Blocks.conveyor)
            SideFeedIsolation.capture(grid, team, network);
        // The side-feed rule may forbid a belt immediately in front of an
        // open line. Only reconsider tiles that passed terrain and queue checks.
        boolean[] buildable = belt == Blocks.conveyor && network.hasOpenEnds() ? grid.free.clone() : null;
        PlacementRules.capture(grid, team, item);
        if (buildable != null)
            BeltGap.capture(grid, team, network, item, buildable);
    }

    public static void appendSteps(List<int[]> links, List<PlanStep> steps) {
        appendSteps(links, steps, Blocks.conveyor);
    }

    public static void appendSteps(List<int[]> links, List<PlanStep> steps, Block belt) {
        for (int[] p : links) {
            PlanStep.Output output = new PlanStep.Output(p[2], p[3], p[5] == 1, p[4] == 1);
            if (p[5] == 3) {
                steps.add(new PlanStep(Blocks.itemBridge, p[0], p[1],
                        b -> ((ItemBridgeBuild) b).link == -1 ? State.DONE : State.CONFLICT, output,
                        PlanStep.Role.CONNECTION, 0, null));
            } else if (p[5] == 2) {
                steps.add(new PlanStep(Blocks.junction, p[0], p[1], b -> State.DONE, output, PlanStep.Role.PROTECTION,
                        0, null));
            } else if (p[5] == 1) {
                steps.add(new PlanStep(Blocks.itemBridge, p[0], p[1], b -> {
                    int link = ((ItemBridgeBuild) b).link;
                    if (p[4] == 1)
                        return link == -1 ? State.DONE : State.CONFLICT;
                    if (link == -1)
                        return State.OPEN;
                    return link == Vars.world.tile(p[2], p[3]).pos() ? State.DONE : State.CONFLICT;
                }, output, PlanStep.Role.CONNECTION, 0,
                        p[4] == 1 ? null : new arc.math.geom.Point2(p[2] - p[0], p[3] - p[1])));
            } else {
                int dir = p[2] > p[0] ? 0 : p[3] > p[1] ? 1 : p[2] < p[0] ? 2 : 3;
                steps.add(new PlanStep(belt, p[0], p[1],
                        b -> b.rotation == dir ? State.DONE
                                : TransportNetwork.looseEnd(b) ? State.OPEN : State.CONFLICT,
                        output, PlanStep.Role.TRANSPORT, dir, null));
            }
        }
    }
}
