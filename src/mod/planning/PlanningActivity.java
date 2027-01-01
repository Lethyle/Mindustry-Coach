/*
 * Count completed and discarded planning work for the current world.
 *
 * Referenced by PlanningQueue, QueueTiles, HeatmapGenerator, PlanPreparation, PlanDebug and PlanningCase.
 * Uses thread-safe counters for the planner and game threads.
 */
package mod.planning;

import java.util.concurrent.atomic.LongAdder;

public final class PlanningActivity {
    public static volatile PlanningActivity current = new PlanningActivity();
    public final LongAdder searches = new LongAdder(), discarded = new LongAdder(), wasted = new LongAdder();
    final LongAdder starts = new LongAdder(), stored = new LongAdder(), hits = new LongAdder(),
            evicted = new LongAdder(), completed = new LongAdder(), invalidated = new LongAdder();
    volatile long bytes;
    volatile int count;

    public void discard(long start) {
        discarded.increment();
        wasted.add(System.nanoTime() - start);
    }

    public String summary() {
        return "Prepared " + count + "  Hits " + hits.sum() + "  Discarded " + discarded.sum() + " ("
                + wasted.sum() / 1000000 + " ms)";
    }

    public String report() {
        return summary() + "\nForeground requests " + searches.sum() + "\nPreparations started " + starts.sum()
                + "\nStored " + stored.sum() + "\nEvicted " + evicted.sum() + "\nInvalidated " + invalidated.sum()
                + "\nExpected queue completions " + completed.sum() + "\nEstimated cache bytes " + bytes
                + "\nCache budget bytes " + PreparedPlans.budget + "\n";
    }
}
