/*
 * Convert mining geometry into ordered construction steps and material costs.
 *
 * Referenced by MiningPlanner, CollectionBalance, DeliveryEdit.
 * Uses PlanStep, MiningDemand, BuildPlan.
 */
package mod.mining;

import java.util.*;
import java.util.function.IntPredicate;
import mindustry.Vars;
import mindustry.gen.Building;
import mindustry.world.blocks.storage.CoreBlock;
import mod.planning.*;

final class MiningPlanAdapter {
    static List<PlanStep> steps(MiningLayout layout, mindustry.world.Block belt) {
        List<PlanStep> steps = new ArrayList<>();
        for (int[] p : layout.drills)
            steps.add(new PlanStep(layout.drill, p[0], p[1]));
        steps.sort(Comparator.comparingInt((PlanStep step) -> step.y).thenComparingInt(step -> step.x));
        mod.planning.layout.ItemRoutes.appendSteps(layout.links, steps, belt);
        if (!layout.devices.isEmpty())
            steps.replaceAll(s -> {
                var block = layout.devices.get(arc.math.geom.Point2.pack(s.x, s.y));
                if (block == null)
                    return s;
                var filter = block instanceof mindustry.world.blocks.distribution.Sorter
                        ? layout.filters.getOrDefault(arc.math.geom.Point2.pack(s.x, s.y),
                                MiningDemand.item(layout.vein.oreType))
                        : null;
                return new PlanStep(block, s.x, s.y,
                        b -> filter == null || b.config() == filter ? PlanStep.State.DONE : PlanStep.State.CONFLICT,
                        s.output, PlanStep.Role.CONNECTION, 0, filter);
            });
        return steps;
    }

    // Keep world coordinates at the boundary. A distant plan should not store
    // thousands of empty rows between the map origin and its first building.
    static IntPredicate footprint(List<PlanStep> steps, int width) {
        int first = Integer.MAX_VALUE, end = 0;
        for (var step : steps) {
            int start = corner(step, width);
            first = Math.min(first, start);
            end = Math.max(end, start + (step.block.size - 1) * width + step.block.size);
        }
        if (steps.isEmpty())
            return pos -> false;
        int origin = first;
        var tiles = new BitSet(end - origin);
        for (var step : steps) {
            int start = corner(step, width) - origin;
            for (int i = 0; i < step.block.size; i++, start += width)
                tiles.set(start, start + step.block.size);
        }
        return pos -> pos >= origin && tiles.get(pos - origin);
    }

    private static int corner(PlanStep step, int width) {
        return (step.y + step.block.sizeOffset) * width + step.x + step.block.sizeOffset;
    }

    static BuildPlan describe(MiningLayout layout, int width, byte[] blocked, MiningSite site) {
        BitSet occupied = new BitSet();
        for (int pos : layout.vein.tiles)
            if (blocked[pos] != 0)
                occupied.set(pos);
        layout.describe = edited -> describe(edited, width, occupied, site);
        return layout.describe.apply(layout);
    }

    private static BuildPlan describe(MiningLayout layout, int width, BitSet occupied, MiningSite site) {
        layout.handoffs = SharedRoute.exits(layout);
        var steps = steps(layout, site.belt);
        var planned = footprint(steps, width);
        // A new building can change the receiver without changing the route.
        BitSet outlets = new BitSet();
        if (layout.handEdited)
            for (int[] link : layout.links)
                if (link[4] != 0 && layout.terminals.containsKey(arc.math.geom.Point2.pack(link[0], link[1])))
                    outlets.set(link[2] + width * link[3]);
        var unchanged = site.context.watch(planned, layout.handEdited, outlets);
        // Obstacles outside the deposit can also force a detour.
        int[] obstacles = site.obstacles.stream().mapToInt(Integer::intValue).toArray();
        long junctions = layout.links.stream().filter(p -> p[5] == 2).count();
        String summary = "[accent]" + site.resource + "[]   [yellow]" + layout.drills.size() + " "
                + layout.drill.localizedName + "  [cyan]"
                + (layout.links.size() - layout.bridgeCount - junctions - layout.devices.size()) + " belts  "
                + (junctions == 0 ? "" : "[orange]" + junctions + (junctions == 1 ? " junction  " : " junctions  "))
                + "[magenta]" + layout.bridgeCount + " bridges  [green]"
                + (site.delivery == null ? "Core" : "Selected destination") + "[]"
                + (layout.sacrificed == 0 ? "" : "  [orange]" + layout.sacrificed + " ore under transport[]");
        return new BuildPlan(steps, () -> {
            if (Vars.world.width() != width || !unchanged.getAsBoolean() || layout.pendingTransport() < 0)
                return false;
            for (var entry : layout.devices.entrySet()) {
                int x = arc.math.geom.Point2.x(entry.getKey()), y = arc.math.geom.Point2.y(entry.getKey());
                var block = entry.getValue();
                if (!MiningDemand.available(block) || Vars.world.build(x, y) == null
                        && !mindustry.world.Build.validPlace(block, Vars.player.team(), x, y, 0))
                    return false;
            }
            if (site.delivery != null && !site.delivery.valid(MiningDemand.item(layout.vein.oreType), site.belt))
                return false;
            if (!layout.handEdited) {
                for (var d : layout.terminals.values())
                    if (!d.valid(MiningDemand.item(layout.vein.oreType), site.belt))
                        return false;
            } else {
                for (int p = outlets.nextSetBit(0); p >= 0; p = outlets.nextSetBit(p + 1)) {
                    var receiver = Vars.world.build(p % width, p / width);
                    if (receiver != null && receiver.team != Vars.player.team())
                        return false;
                }
            }
            for (var pair : layout.assignments.entrySet())
                if (!layout.reserved.contains(pair.getKey())
                        && !pair.getValue().valid(MiningDemand.item(layout.vein.oreType), site.belt))
                    return false;
            for (int[] p : layout.links)
                if (p[4] == 1 && !layout.assigned(p[2], p[3])
                        && (site.delivery == null || !layout.assignments.isEmpty())) {
                    Building b = Vars.world.build(p[2], p[3]);
                    if (b == null || b.team != Vars.player.team() || !(b.block instanceof CoreBlock))
                        return false;
                }
            for (int pos : obstacles)
                if (Vars.world.build(pos % width, pos / width) == null)
                    return false;
            for (int pos : layout.vein.tiles) {
                if (!planned.test(pos) && occupied.get(pos) != (Vars.world.build(pos % width, pos / width) != null))
                    return false;
            }
            return true;
        }, summary);
    }
}
