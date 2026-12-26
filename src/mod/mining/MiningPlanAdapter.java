package mod.mining;

import java.util.*;
import mindustry.Vars;
import mindustry.gen.Building;
import mindustry.world.blocks.storage.CoreBlock;
import mod.planning.*;

/**
 * Translates this mining strategy's output into ordinary construction steps.
 */
final class MiningPlanAdapter {
    static List<PlanStep> steps(MiningLayout layout, mindustry.world.Block belt) {
        List<PlanStep> steps = new ArrayList<>();
        for (int[] p : layout.drills)
            steps.add(new PlanStep(layout.drill, p[0], p[1]));
        mod.planning.layout.ItemRoutes.appendSteps(layout.links, steps, belt);
        return steps;
    }

    static BuildPlan describe(MiningLayout layout, int width, byte[] blocked, MiningSite site) {
        var steps = steps(layout, site.belt);
        BitSet planned = new BitSet();
        for (PlanStep s : steps) {
            int start = (s.y + s.block.sizeOffset) * width + s.x + s.block.sizeOffset;
            for (int i = 0; i < s.block.size; i++, start += width)
                planned.set(start, start + s.block.size);
        }
        var unchanged = site.context.watch(planned);
        BitSet occupied = new BitSet();
        for (int pos : layout.vein.tiles)
            if (blocked[pos] != 0)
                occupied.set(pos);
        // A detour should expire when the obstacle that forced it disappears,
        // even if the obstacle was outside the deposit.
        int[] obstacles = site.obstacles.stream().mapToInt(Integer::intValue).toArray();
        long junctions = layout.links.stream().filter(p -> p[5] == 2).count();
        String summary = "[accent]" + site.resource + "[]   [yellow]" + layout.drills.size() + " "
                + layout.drill.localizedName + "  [cyan]" + (layout.links.size() - layout.bridgeCount - junctions)
                + " belts  "
                + (junctions == 0 ? "" : "[orange]" + junctions + (junctions == 1 ? " junction  " : " junctions  "))
                + "[magenta]" + layout.bridgeCount + " bridges  [green]"
                + (site.delivery == null ? "Core" : "Selected destination") + "[]"
                + (layout.sacrificed == 0 ? "" : "  [orange]" + layout.sacrificed + " ore under transport[]");
        return new BuildPlan(steps, () -> {
            if (Vars.world.width() != width || !unchanged.getAsBoolean())
                return false;
            if (site.delivery != null && !site.delivery.valid(MiningDemand.item(layout.vein.oreType), site.belt))
                return false;
            if (site.delivery == null)
                for (int[] p : layout.links)
                    if (p[4] == 1) {
                        Building b = Vars.world.build(p[2], p[3]);
                        if (b == null || b.team != Vars.player.team() || !(b.block instanceof CoreBlock))
                            return false;
                    }
            for (int pos : obstacles)
                if (Vars.world.build(pos % width, pos / width) == null)
                    return false;
            for (int pos : layout.vein.tiles) {
                if (!planned.get(pos) && occupied.get(pos) != (Vars.world.build(pos % width, pos / width) != null))
                    return false;
            }
            return true;
        }, summary);
    }
}
