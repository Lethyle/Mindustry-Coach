/*
 * Record inclusive request timings without affecting search decisions.
 *
 * Referenced by LayoutSearch, MiningPlanner, PlanRecovery.
 */
package mod.planning;

import java.util.*;

/** Request-local inclusive timers. No timing is used for search decisions. */
public final class PlanTiming {
    private static final ThreadLocal<PlanTiming> active = new ThreadLocal<>();
    private final Map<String, long[]> totals = new LinkedHashMap<>();
    private final long start = System.nanoTime();

    public static void begin() {
        active.set(new PlanTiming());
    }

    public static void record(String name, long elapsed) {
        PlanTiming t = active.get();
        if (t == null)
            return;
        long[] entry = t.totals.computeIfAbsent(name, ignored -> new long[2]);
        entry[0]++;
        entry[1] += elapsed;
    }

    public static String finish() {
        PlanTiming t = active.get();
        record("total", System.nanoTime() - t.start);
        active.remove();
        StringBuilder s = new StringBuilder("inclusive_us");
        t.totals.forEach(
                (name, v) -> s.append(" ").append(name).append("=").append(v[1] / 1000).append("/").append(v[0]));
        return s.toString();
    }
}
