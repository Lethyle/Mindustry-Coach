/*
 * Append accepted steps to Mindustry once and leave subsequent queue control to the player.
 *
 * Referenced by PlanBrowser, FlowNetwork.
 * Uses PlanStep, BuildPlan, PlanProgress.
 */
package mod.planning;

import java.util.*;
import mindustry.Vars;
import arc.math.geom.Rect;
import mindustry.world.Build;

/** One-shot append. Never manage a player's queue after submission. */
public final class NativeQueue {
    public static void constructionOrder(List<PlanStep> steps) {
        // Stable sorting keeps the planner's order within each construction role.
        steps.sort(Comparator.comparing(s -> s.role));
    }

    public static String submit(BuildPlan plan) {
        if (mod.TileDetection.pvp())
            return "Coach disabled in PvP";
        var unit = Vars.player.unit();
        if (unit == null || Vars.player.dead() || !unit.canBuild())
            return "Select a builder first";
        var progress = new PlanProgress();
        if (plan == null)
            return "No plan selected";
        if (!progress.fits(plan)) {
            for (int i = 0; i < plan.steps.size(); i++)
                if (progress.state(i) == PlanStep.State.CONFLICT) {
                    var step = plan.steps.get(i);
                    return "Blocked " + step.block.localizedName + " at " + step.x + ", " + step.y;
                }
            return "World changed. Refreshing preview";
        }
        List<PlanStep> pending = new ArrayList<>();
        for (int i = 0; i < plan.steps.size(); i++)
            if (progress.state(i) == PlanStep.State.OPEN)
                pending.add(plan.steps.get(i));
        constructionOrder(pending);
        var batch = new ArrayList<mindustry.entities.units.BuildPlan>();
        Rect a = new Rect(), b = new Rect();
        outer: for (PlanStep step : pending) {
            var next = new mindustry.entities.units.BuildPlan(step.x, step.y, step.rotation, step.block, step.config);
            next.bounds(a);
            for (var old : unit.plans()) {
                if (!old.breaking && old.x == step.x && old.y == step.y && old.block == step.block
                        && old.rotation == step.rotation && Objects.equals(old.config, step.config))
                    continue outer;
                if (old.bounds(b).overlaps(a))
                    return "Overlaps your queue at " + step.x + ", " + step.y;
            }
            if (!step.block.unlockedNowHost() || step.block.isBanned()
                    || !Build.validPlace(step.block, unit.team, step.x, step.y, step.rotation))
                return "Cannot place " + step.block.localizedName + " at " + step.x + ", " + step.y;
            batch.add(next);
        }
        if (batch.isEmpty())
            return "Already built or queued";
        int before = unit.plans().size;
        for (var next : batch)
            unit.addBuild(next);
        return "Queued " + (unit.plans().size - before) + " of " + batch.size() + " blocks";
    }
}
