/*
 * Distinguish completed construction from pending or partial plans.
 *
 * Referenced by the integration suite.
 * Uses PlanProgress and an isolated Mindustry world.
 */
package mod.planning;

import java.util.*;
import static mindustry.Vars.*;
import static mindustry.content.Blocks.conveyor;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class PlanProgressTest extends mod.GameWorld {
    @Test
    void onlyTheLastCompletedStepClearsThePreview() {
        assertFalse(PlanProgress.complete(null));
        assertFalse(PlanProgress.complete(new BuildPlan(Collections.emptyList())));
        var plan = new BuildPlan(
                Arrays.asList(PlanStep.rotated(conveyor, 10, 10, 0), PlanStep.rotated(conveyor, 11, 10, 0)));
        world.tile(10, 10).setBlock(conveyor, player.team(), 0);
        assertFalse(PlanProgress.complete(plan));
        world.tile(11, 10).setBlock(conveyor, player.team(), 1);
        assertFalse(PlanProgress.complete(plan));
        world.tile(11, 10).setAir();
        world.tile(11, 10).setBlock(conveyor, player.team(), 0);
        assertTrue(PlanProgress.complete(plan));
    }
}
