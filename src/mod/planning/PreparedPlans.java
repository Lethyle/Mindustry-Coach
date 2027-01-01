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
    static final long budget = 48L << 20;
    private final long limit;
    private final Map<List<?>, Result> plans = new LinkedHashMap<>(16, .75f, true);
    private final Map<String, Integer> priority = new HashMap<>();

    PreparedPlans(long limit) {
        this.limit = limit;
    }

    static final class Result {
        final MiningLayout layout;
        final PlanCatalog.Query request;
        long version;
        final long duration;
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
        if (!plans.isEmpty()) {
            PlanningActivity.current.expired.add(plans.size());
            PlanningActivity.current.event("Reset " + plans.size() + " results");
        }
        plans.clear();
        priority.clear();
        measure();
    }

    synchronized void prune() {
        var stats = PlanningActivity.current;
        long current = PlanningChanges.version();
        int before = plans.size();
        var iter = plans.values().iterator();
        while (iter.hasNext()) {
            var result = iter.next();
            if (result.version == current)
                continue;
            if (PlanningChanges.valid(result.version, result.layout)) {
                result.version = current;
                continue;
            }
            if (PlanningChanges.expired(result.version))
                stats.expired.increment();
            else
                stats.invalidated.increment();
            iter.remove();
        }
        if (before != plans.size()) {
            measure();
            stats.event("Changed inputs: " + (before - plans.size()) + " removed, " + plans.size() + " ready");
        }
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
            PlanningActivity.current.event("Failed live validation");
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
            PlanningActivity.current.event("Evicted one result for memory");
            PlanningActivity.current.evicted.increment();
        }
        return plans.containsKey(key);
    }
}
