/*
 * Keep the best route per drill footprint and budget extra collector searches.
 *
 * Referenced by TransportOptimizer.
 * Uses LayoutResult and TransportOptimizer's existing route comparison.
 */
package mod.planning.layout;

import java.util.*;

final class RefinementPool {
    private final Map<Set<Long>, LayoutResult> routes = new LinkedHashMap<>();
    private List<int[]> last;
    private Set<Long> key;

    void offer(LayoutResult r, TransportOptimizer scores) {
        // Sibling transport variants share immutable anchor arrays.
        if (!r.placements.equals(last)) {
            key = new HashSet<>();
            for (var p : r.placements)
                key.add(((long) p[0] << 32) | (p[1] & 0xffffffffL));
            last = r.placements;
        }
        var previous = routes.get(key);
        if (previous == null || scores.better(r, previous))
            routes.put(key, r);
        if (previous == null)
            SearchAudit.count("footprints");
    }

    List<LayoutResult> select(LayoutResult best, TransportOptimizer scores) {
        if (best.links.isEmpty())
            return Collections.emptyList();
        var eligible = new LinkedHashMap<>(routes);
        eligible.values()
                .removeIf(r -> r == best || r.coverage != best.coverage || r.placements.size() != best.placements.size()
                        || Math.abs(best.overload - r.overload) > .00001f || best.ports != r.ports
                        || best.sacrificed != r.sacrificed || r.penalty > best.penalty + 3f);
        // Keep the strongest challenger even on large maps. Extra trials use
        // geometry alone so frame rate and worker completion cannot change the cap.
        int work = best.links.size() * Math.max(1, best.placements.size());
        int limit = work <= 600 ? 3 : work <= 1500 ? 2 : 1;
        var chosen = new ArrayList<Set<Long>>();
        for (var e : routes.entrySet())
            if (e.getValue() == best)
                chosen.add(e.getKey());
        var result = new ArrayList<LayoutResult>();
        while (!eligible.isEmpty() && result.size() < limit) {
            Set<Long> winner = null;
            int distance = -1;
            for (var key : eligible.keySet()) {
                int min = key.size();
                if (!result.isEmpty())
                    for (var other : chosen) {
                        int diff = 0;
                        for (long point : key)
                            if (!other.contains(point))
                                diff++;
                        min = Math.min(min, diff);
                    }
                if (min > distance || min == distance && scores.better(eligible.get(key), eligible.get(winner))) {
                    winner = key;
                    distance = min;
                }
            }
            chosen.add(winner);
            result.add(eligible.remove(winner));
        }
        return result;
    }
}
