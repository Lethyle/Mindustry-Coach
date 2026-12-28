/*
 * Trace existing transport reused by a plan for overlay inspection.
 *
 * Referenced by PlacementRenderer.
 * Uses PlanStep, BuildPlan, PlanProgress.
 */
package mod.ui;

import java.util.*;
import mindustry.Vars;
import mindustry.gen.Building;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.distribution.Junction;
import mod.planning.*;
import mod.planning.PlanStep.State;

/**
 * Cached display geometry only. Reused infrastructure never adds construction
 * steps.
 */
final class ReusedPath {
    final List<int[]> edges = new ArrayList<>();

    void update(BuildPlan plan, PlanProgress progress) {
        edges.clear();
        if (progress.finished == plan.steps.size())
            return;
        int w = Vars.world.width();
        Map<Integer, Integer> planned = new HashMap<>();
        Set<Integer> drawn = new HashSet<>();
        for (int i = 0; i < plan.steps.size(); i++) {
            PlanStep s = plan.steps.get(i);
            planned.put(s.y * w + s.x, i);
        }
        for (int i = 0; i < plan.steps.size(); i++) {
            PlanStep s = plan.steps.get(i);
            if (s.output == null || progress.state(i) == State.CONFLICT)
                continue;
            int x = s.output.x, y = s.output.y;
            if (progress.state(i) == State.DONE && s.block instanceof Conveyor) {
                Integer downstream = planned.get(y * w + x);
                boolean exit = downstream != null && progress.state(downstream) == State.OPEN;
                if (drawn.add(s.y * w + s.x))
                    edges.add(new int[] { s.x, s.y, x, y, exit ? 1 : 0 });
            }
            if (s.output.span || s.output.terminal)
                continue;
            int dx = x - s.x, dy = y - s.y;
            if (Math.abs(dx) + Math.abs(dy) != 1)
                continue;
            while (!planned.containsKey(y * w + x)) {
                Building b = Vars.world.build(x, y);
                if (b == null || b.team != Vars.player.team())
                    break;
                if (b.block instanceof Conveyor) {
                    dx = arc.math.geom.Geometry.d4x(b.rotation);
                    dy = arc.math.geom.Geometry.d4y(b.rotation);
                } else if (!(b.block instanceof Junction))
                    break;
                if (!drawn.add(y * w + x))
                    break;
                int tx = x + dx, ty = y + dy;
                Integer downstream = planned.get(ty * w + tx);
                boolean exit = downstream != null && progress.state(downstream) == State.OPEN;
                if (downstream == null && Vars.world.build(tx, ty) == null)
                    break;
                edges.add(new int[] { x, y, tx, ty, exit ? 1 : 0 });
                x = tx;
                y = ty;
            }
        }
    }
}
