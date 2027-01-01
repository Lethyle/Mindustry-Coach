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
    final LongAdder misses = new LongAdder(), expired = new LongAdder(), interrupted = new LongAdder(),
            finished = new LongAdder(), oversized = new LongAdder(), retries = new LongAdder(),
            budgetStops = new LongAdder();
    private final java.util.Deque<String> events = new java.util.ArrayDeque<>();
    private long lastMiss = Long.MIN_VALUE;
    private String display;
    private long updated;
    public final LongAdder reusedPlacements = new LongAdder();

    public synchronized void miss(long request) {
        if (lastMiss != request) {
            lastMiss = request;
            misses.increment();
        }
    }

    public synchronized String display() {
        long now = System.nanoTime();
        if (display == null || now - updated >= 250_000_000L) {
            display = details();
            updated = now;
        }
        return display;
    }

    volatile long bytes;

    synchronized void event(String description) {
        if (events.size() == 5)
            events.removeLast();
        events.addFirst(description);
    }

    public synchronized String details() {
        return summary() + "\nMisses " + misses.sum() + "  Cache " + (bytes * 10 / 1048576) / 10.0 + " / "
                + (PreparedPlans.budget >> 20) + " MiB" + "\nBackground finished " + finished.sum() + "  Interrupted "
                + interrupted.sum() + "\nInvalidated " + invalidated.sum() + "  Evicted " + evicted.sum() + "  Expired "
                + expired.sum() + "\nToo large " + oversized.sum() + "  Budget stops " + budgetStops.sum()
                + "  Retries " + retries.sum() + "\nDrill arrangements reused " + reusedPlacements.sum()
                + "  Built as queued " + completed.sum() + (events.isEmpty() ? "" : "\n" + String.join("\n", events));
    }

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
        return details() + "\nForeground requests " + searches.sum() + "\nPreparations started " + starts.sum()
                + "\nOversized " + oversized.sum() + "\nBudget stops " + budgetStops.sum() + "\nRetries "
                + retries.sum() + "\nStored " + stored.sum() + "\nEvicted " + evicted.sum() + "\nInvalidated "
                + invalidated.sum() + "\nExpected queue completions " + completed.sum() + "\nEstimated cache bytes "
                + bytes + "\nCache budget bytes " + PreparedPlans.budget + "\n";
    }
}
