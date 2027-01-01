/*
 * Exercise incremental cache decisions against live blocks and queued changes.
 *
 * Referenced by the integration suite.
 * Uses PreparedPlans, PlanningChanges and GameWorld.
 */
package mod.planning;

import arc.math.geom.Point2;
import java.util.*;
import mod.mining.MiningLayout;
import mod.planning.layout.LayoutGrid;
import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.*;

class PlanReviewTest extends mod.GameWorld {
    private final PreparedPlans cache = new PreparedPlans(PreparedPlans.budget);
    private final List<String> key = List.of("ore");

    @BeforeEach
    @AfterEach
    void reset() {
        player.unit().plans().clear();
        QueueTiles.reset();
        PlanningActivity.current = new PlanningActivity();
    }

    private MiningLayout layout(int y) {
        var option = new MiningLayout();
        option.input = new LayoutGrid(1, 1, 16, 16, 2, 0);
        Arrays.fill(option.input.free, true);
        option.plan = new BuildPlan(List.of(PlanStep.rotated(conveyor, 10, y, 0)));
        return option;
    }

    private void store(MiningLayout... options) {
        for (var option : options)
            option.options = List.of(options);
        cache.put(key, new PreparedPlans.Result(options[0], new PlanCatalog.Query("ore", Set.of()),
                PlanningChanges.version(), 1));
    }

    private void build(int x, int y, mindustry.world.Block block) {
        var t = world.tile(x, y);
        t.setBlock(block, player.team(), 0);
        QueueTiles.mark(t);
        QueueTiles.refresh();
        cache.prune();
    }

    @Test
    void wallOutsideSearchKeepsAllAlternatives() {
        store(layout(8), layout(12));
        build(21, 19, copperWall);
        assertTrue(cache.contains(key));
        assertEquals(2, cache.get(key).layout.options.size());
    }

    @Test
    void collisionNeverPublishesASubsetOrMutatesTheOriginal() {
        var original = layout(8);
        store(original, layout(12));
        build(10, 8, copperWall);
        assertNull(cache.get(key));
        assertEquals(2, original.options.size());
        assertSame(original, original.options.get(0));
        assertEquals(12, original.options.get(1).plan.steps.get(0).y);
        var replacement = layout(12);
        store(replacement, layout(14));
        assertSame(replacement, cache.get(key).layout);
        assertEquals(8, original.options.get(0).plan.steps.get(0).y);
    }

    @Test
    void changesToUnselectedRoutesAlsoRequireACompleteSearch() {
        store(layout(8), layout(12));
        build(10, 9, copperWall);
        assertTrue(cache.isEmpty());
    }

    @Test
    void remoteQueueSurvivesButNewInputInvalidates() {
        store(layout(8));
        player.unit().plans().add(new mindustry.entities.units.BuildPlan(21, 19, 0, conveyor));
        QueueTiles.refresh();
        cache.prune();
        assertTrue(cache.contains(key));
        player.unit().plans().add(new mindustry.entities.units.BuildPlan(9, 8, 0, conveyor));
        QueueTiles.refresh();
        cache.prune();
        assertFalse(cache.contains(key));
        assertTrue(cache.isEmpty());
        cache.prune();
        assertEquals(1, PlanningActivity.current.invalidated.sum());
        store(layout(10));
        assertTrue(cache.contains(key));
        assertEquals(1, PlanningActivity.current.count);
    }

    @Test
    void removalReopensRoutesAndResetExpiresPendingWork() {
        store(layout(8));
        build(13, 13, copperWall);
        store(layout(8));
        world.tile(13, 13).setAir();
        QueueTiles.mark(world.tile(13, 13));
        QueueTiles.refresh();
        cache.prune();
        assertTrue(cache.isEmpty());
        store(layout(8));
        PlanningChanges.reset();
        cache.prune();
        assertTrue(cache.isEmpty());
        assertEquals(1, PlanningActivity.current.expired.sum());
    }

    @Test
    void unrelatedBatchesAdvanceTheValidationPoint() {
        store(layout(8));
        for (int i = 0; i < 5; i++) {
            PlanningChanges.record(Set.of(Point2.pack(30 + i, 30)));
            cache.prune();
            assertEquals(PlanningChanges.version(), cache.get(key).version);
        }
    }

    @Test
    void retriesOfOneRequestCountAsOneMiss() {
        var activity = new PlanningActivity();
        activity.miss(1);
        activity.miss(1);
        activity.miss(2);
        assertEquals(2, activity.misses.sum());
    }
}
