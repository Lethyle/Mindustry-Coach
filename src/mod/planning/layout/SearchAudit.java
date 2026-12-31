/*
 * Count search work for one diagnostic replay, without mixing background requests.
 *
 * Referenced by DrillCoverageSearch, TransportOptimizer, CandidateRanking and replay tools.
 * Uses ThreadLocal and ordered counters.
 */
package mod.planning.layout;

import java.util.*;

public final class SearchAudit implements AutoCloseable {
    private static final ThreadLocal<SearchAudit> active = new ThreadLocal<>();
    private final Map<String, Long> counts = new TreeMap<>();

    private SearchAudit() {
    }

    public static SearchAudit start() {
        if (active.get() != null)
            throw new IllegalStateException("Nested audit");
        var audit = new SearchAudit();
        active.set(audit);
        return audit;
    }

    static void rejected(int depth) {
        if (active.get() != null)
            count("rejectDepth" + depth);
    }

    static void search(long nodes, int leaves) {
        var a = active.get();
        if (a == null)
            return;
        a.counts.merge("maxNodes", nodes, Math::max);
        a.counts.merge("searchNodes", nodes, Long::sum);
        a.counts.merge("leaves", (long) leaves, Long::sum);
    }

    public static void count(String key) {
        count(key, 1);
    }

    public static void count(String key, int amount) {
        var audit = active.get();
        if (audit != null && amount > 0)
            audit.counts.merge(key, (long) amount, Long::sum);
    }

    public Map<String, Long> snapshot() {
        return new TreeMap<>(counts);
    }

    public void close() {
        active.remove();
    }
}
