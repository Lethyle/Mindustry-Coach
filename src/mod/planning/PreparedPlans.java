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
    private boolean pressured;
    private long used;
    private final Set<List<?>> oversized = new HashSet<>();

    synchronized void inputsChanged() {
        oversized.clear();
    }

    // Only displace lower-priority work once the available space is filled.
    // The map and catalog are shared, so the marginal size of a new entry
    // cannot be inferred from its standalone size.
    synchronized boolean affordable(String target) {
        if (!pressured && limit - used >= MiningLayout.minimumBytes)
            return true;
        int rank = priority.getOrDefault(target, 3);
        for (var result : plans.values())
            if (priority.getOrDefault(result.target, 3) > rank)
                return true;
        return false;
    }

    synchronized boolean rejected(List<?> key) {
        return oversized.contains(key);
    }

    private final Map<List<?>, Result> plans = new LinkedHashMap<>(16, .75f, true);
    private final Map<String, Integer> priority = new HashMap<>();

    PreparedPlans(long limit) {
        this.limit = limit;
    }

    static final class Result {
        final MiningLayout layout;
        // Transport-only requests still hold their queued layout in the cache key.
        private final MiningLayout queued;
        final String target;
        final boolean modular, independent;
        final List<PlanCatalog.Entry> found;
        long version;
        final long duration;
        int hits;

        Result(MiningLayout layout, PlanCatalog.Query request, long version, long duration) {
            this(layout, request, version, duration, Collections.emptyList());
        }

        Result(MiningLayout layout, PlanCatalog.Query request, long version, long duration,
                List<PlanCatalog.Entry> catalog) {
            this.layout = layout;
            queued = request.queued;
            independent = request.draft == null && queued == null;
            target = request.target;
            modular = request.modular;
            found = sameCatalog(request.found, catalog) ? catalog : Collections.unmodifiableList(request.found);
            this.version = version;
            this.duration = duration;
        }

        // Keep the published catalog when every entry and its order match.
        // Drafts, prior selections and the mutable query belong to the search.
        private static boolean sameCatalog(List<PlanCatalog.Entry> a, List<PlanCatalog.Entry> b) {
            if (a.size() != b.size())
                return false;
            for (int i = 0; i < a.size(); i++) {
                var x = a.get(i);
                var y = b.get(i);
                if (x.x != y.x || x.y != y.y || x.priority != y.priority || x.ore != y.ore || !x.key.equals(y.key)
                        || !Objects.equals(x.name, y.name) || !x.tiles.equals(y.tiles))
                    return false;
            }
            return true;
        }

        long bytes(Set<Object> counted) {
            long size = layout.preparedBytes(counted);
            if (queued != null)
                size += queued.preparedBytes(counted);
            if (counted.add(found))
                for (var entry : found)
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
        inputsChanged();
        pressured = false;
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
            pressured = false;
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
            pressured = false;
            measure();
        }
    }

    private long measure() {
        Set<Object> counted = Collections.newSetFromMap(new IdentityHashMap<>());
        long size = 0;
        for (var result : plans.values())
            size += result.bytes(counted);
        used = size;
        PlanningActivity.current.count = plans.size();
        PlanningActivity.current.bytes = size;
        return size;
    }

    synchronized boolean put(List<?> key, Result result) {
        if (result.bytes(Collections.newSetFromMap(new IdentityHashMap<>())) > limit) {
            PlanningActivity.current.oversized.increment();
            if (result.independent && result.version == PlanningChanges.version())
                oversized.add(key);
            return false;
        }
        plans.put(key, result);
        while (measure() > limit) {
            var victim = Collections.min(plans.entrySet(), Comparator
                    .comparingInt((Map.Entry<List<?>, Result> e) -> -priority.getOrDefault(e.getValue().target, 3))
                    .thenComparingInt(e -> e.getValue().hits).thenComparingLong(e -> e.getValue().duration));
            pressured = true;
            plans.remove(victim.getKey());
            PlanningActivity.current.event("Evicted one result for memory");
            PlanningActivity.current.evicted.increment();
        }
        return plans.containsKey(key);
    }
}
