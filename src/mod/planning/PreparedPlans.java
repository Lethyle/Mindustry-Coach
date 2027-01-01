/*
 * Retain complete recommendations within an estimated memory budget.
 *
 * Referenced by PlanPreparation and PlanningActivity.
 * Uses MiningLayout, PlanningChanges and PlanCatalog.
 */
package mod.planning;

import java.util.*;
import mod.mining.MiningLayout;

final class PreparedPlans {
    static final long budget = 32L << 20;
    private final long limit;
    private final Map<List<?>, Result> plans = new LinkedHashMap<>(16, .75f, true);
    private final Map<String, Integer> priority = new HashMap<>();

    PreparedPlans(long limit) {
        this.limit = limit;
    }

    static final class Result {
        final MiningLayout layout;
        final PlanCatalog.Query request;
        final long version, duration;
        int hits;

        Result(MiningLayout layout, PlanCatalog.Query request, long version, long duration) {
            this.layout = layout;
            this.request = request;
            this.version = version;
            this.duration = duration;
        }

        long bytes(Set<Object> counted) {
            long size = layout.preparedBytes(counted);
            if (request.draft != null)
                size += request.draft.preparedBytes(counted);
            if (request.queued != null)
                size += request.queued.preparedBytes(counted);
            for (var entry : request.found)
                size += 192L + 24L * entry.tiles.size();
            return size;
        }
    }

    synchronized void prioritize(Map<String, Integer> order) {
        priority.clear();
        priority.putAll(order);
    }

    synchronized void clear() {
        plans.clear();
        priority.clear();
        measure();
    }

    synchronized void prune() {
        if (plans.values().removeIf(result -> {
            if (PlanningChanges.valid(result.version, result.layout))
                return false;
            PlanningActivity.current.invalidated.increment();
            return true;
        }))
            measure();
    }

    synchronized Result get(List<?> key) {
        return plans.get(key);
    }

    synchronized boolean contains(List<?> key) {
        return plans.containsKey(key);
    }

    synchronized boolean isEmpty() {
        return plans.isEmpty();
    }

    synchronized void invalidate(List<?> key) {
        if (plans.remove(key) != null) {
            PlanningActivity.current.invalidated.increment();
            measure();
        }
    }

    private long measure() {
        Set<Object> counted = Collections.newSetFromMap(new IdentityHashMap<>());
        long size = 0;
        for (var result : plans.values())
            size += result.bytes(counted);
        PlanningActivity.current.count = plans.size();
        PlanningActivity.current.bytes = size;
        return size;
    }

    synchronized boolean put(List<?> key, Result result) {
        if (result.bytes(Collections.newSetFromMap(new IdentityHashMap<>())) > limit) {
            PlanningActivity.current.evicted.increment();
            return false;
        }
        plans.put(key, result);
        while (measure() > limit) {
            var victim = Collections.min(plans.entrySet(),
                    Comparator.comparingInt(
                            (Map.Entry<List<?>, Result> e) -> -priority.getOrDefault(e.getValue().request.target, 3))
                            .thenComparingInt(e -> e.getValue().hits).thenComparingLong(e -> e.getValue().duration));
            plans.remove(victim.getKey());
            PlanningActivity.current.evicted.increment();
        }
        return plans.containsKey(key);
    }
}
