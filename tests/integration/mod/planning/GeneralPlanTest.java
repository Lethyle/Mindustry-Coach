/*
 * Exercise shared construction plan contracts.
 *
 * Referenced by the headless integration suite.
 * Uses BuildPlan, PlanStep, PlanProgress.
 */
package mod.planning;

import java.util.Arrays;
import mindustry.Vars;
import mindustry.content.Blocks;
import mod.planning.*;

class GeneralPlanTest extends mod.GameWorld {
    @org.junit.jupiter.api.Test
    void tracksRemovalAndCornerConflict() {
        var team = Vars.player.team();
        int x = 10, y = 10;
        var plan = new BuildPlan(
                Arrays.asList(new PlanStep(Blocks.copperWallLarge, x, y), new PlanStep(Blocks.graphitePress, x + 4, y),
                        new PlanStep(Blocks.salvo, x + 8, y), new PlanStep(Blocks.ripple, x + 12, y)));
        var progress = new PlanProgress();
        for (int i = -2; i <= 14; i++)
            for (int j = -2; j <= 2; j++)
                Vars.world.tile(x + i, y + j).setAir();
        if (!progress.fits(plan) || progress.finished != 0)
            throw new AssertionError("empty");
        for (var s : plan.steps)
            Vars.world.tile(s.x, s.y).setBlock(s.block, team);
        if (!progress.fits(plan) || progress.finished != 4)
            throw new AssertionError("complete");
        Vars.world.tile(x + 12, y).setAir();
        if (!progress.fits(plan) || progress.finished != 3)
            throw new AssertionError("remove");
        Vars.world.tile(x + 11, y - 1).setBlock(Blocks.copperWall, team);
        if (progress.fits(plan) || progress.conflicts != 1)
            throw new AssertionError("corner");
        arc.util.Log.info("GENERAL PASS wall factory turrets removal corner conflict");
    }
}
