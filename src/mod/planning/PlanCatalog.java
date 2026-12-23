package mod.planning;

import java.util.*;
import mod.HeatmapGenerator;

/**
 * Session-scoped selection. A dismissal skips one objective, hiding is purely
 * visual.
 */
public final class PlanCatalog {
    public static final class Entry {
        public final String key, name;
        public final int x, y, priority;

        public Entry(String key, String name, int x, int y, int priority) {
            this.key = key;
            this.name = name;
            this.x = x;
            this.y = y;
            this.priority = priority;
        }
    }

    public static final class Query {
        public final String target;
        public final Set<String> skipped;
        public final List<Entry> found = new ArrayList<>();

        Query(String target, Set<String> skipped) {
            this.target = target;
            this.skipped = skipped;
        }

        public boolean includes(String key) {
            return target != null ? target.equals(key) : !skipped.contains(key);
        }
    }

    private List<Entry> entries = Collections.emptyList();
    private final Set<String> dismissed = new HashSet<>();
    private String selected;

    public Query query() {
        return new Query(selected, new HashSet<>(dismissed));
    }

    public void publish(Query q) {
        entries = Collections.unmodifiableList(q.found);
    }

    public List<Entry> entries() {
        return entries;
    }

    public boolean dismissed(String key) {
        return dismissed.contains(key);
    }

    public void reset() {
        selected = null;
        dismissed.clear();
        entries = Collections.emptyList();
    }

    public void select(String key) {
        selected = key;
        if (key != null)
            dismissed.remove(key);
        HeatmapGenerator.refreshSelection();
    }

    public void dismiss(String key) {
        if (key != null) {
            dismissed.add(key);
            select(null);
        }
    }

    public String current() {
        return selected != null ? selected : HeatmapGenerator.layout.key();
    }

    public void move(int delta) {
        int n = entries.size(), index = -1;
        for (int i = 0; i < n; i++)
            if (entries.get(i).key.equals(current()))
                index = i;
        if (index < 0 && delta < 0)
            index = 0;
        for (int k = 1; k <= n; k++) {
            Entry e = entries.get(Math.floorMod(index + k * delta, n));
            if (!dismissed(e.key)) {
                select(e.key);
                return;
            }
        }
    }
}