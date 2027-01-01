/*
 * Exercise replacement while the worker is waiting for game-thread input.
 *
 * Referenced by the integration suite.
 * Uses PlanningQueue, PlanningActivity and a controlled game thread.
 */
package mod.planning;

import arc.Core;
import arc.mock.MockApplication;
import java.util.concurrent.*;
import mod.HeatmapGenerator;
import mod.world.WorldSnapshot;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlanningQueueTest extends mod.GameWorld {
    @Test
    void replacementSurvivesLateCompletionAndSameRevisionRefresh() throws Exception {
        var callbacks = new LinkedBlockingQueue<Runnable>();
        var app = Core.app;
        var activity = PlanningActivity.current;
        var queue = new PlanningQueue();
        var map = new WorldSnapshot(1, 1, 1, new byte[1], 0);
        Core.app = new MockApplication() {
            @Override
            public void post(Runnable action) {
                callbacks.add(action);
            }
        };
        try {
            PlanningActivity.current = new PlanningActivity();
            HeatmapGenerator.reset();
            queue.capture(map, true);
            var first = assertInstanceOf(FutureTask.class, callbacks.poll(1, TimeUnit.SECONDS));
            queue.capture(map, true);
            assertFalse(first.isCancelled());

            HeatmapGenerator.reset();
            queue.capture(map, true);
            var late = callbacks.poll(1, TimeUnit.SECONDS);
            assertNotNull(late);
            var second = assertInstanceOf(FutureTask.class, callbacks.poll(1, TimeUnit.SECONDS));
            assertTrue(first.isCancelled());
            late.run();
            queue.capture(map, true);
            assertFalse(second.isCancelled());
            assertEquals(1, PlanningActivity.current.superseded.sum());

            HeatmapGenerator.reset();
            queue.capture(map, true);
            assertNotNull(callbacks.poll(1, TimeUnit.SECONDS));
            assertTrue(second.isCancelled());
            assertEquals(2, PlanningActivity.current.superseded.sum());
            assertInstanceOf(FutureTask.class, callbacks.poll(1, TimeUnit.SECONDS));
            queue.reset();
            assertNotNull(callbacks.poll(1, TimeUnit.SECONDS));
        } finally {
            queue.reset();
            Core.app = app;
            PlanningActivity.current = activity;
        }
    }

    @Test
    void latencyUsesSeparateIntervalsAndSurvivesDiscardedWork() {
        var stats = new PlanningActivity();
        stats.published(0, 5_000_000, 12_000_000, 13_000_000, false);
        stats.discard(System.nanoTime());
        assertTrue(stats.details().contains("Queue wait 5.0 ms"));
        assertTrue(stats.report().contains("Computation 7.0 ms  Publication 1.0 ms"));
        stats.published(0, 0, 500_000, 750_000, true);
        assertTrue(stats.details().contains("Cached  Queue wait 0.0 ms"));
        assertTrue(stats.details().contains("Computation 0.5 ms"));
    }
}
