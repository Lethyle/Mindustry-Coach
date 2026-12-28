/*
 * Maintain session selection and dismissal state for planning requests.
 *
 * Referenced by PlanPreparation, MiningPlanner, HeatmapGenerator.
 * Uses MiningLayout, HeatmapGenerator, Delivery.
 */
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
        public int ore;
        public final List<Integer> tiles;

        public Entry(String key, String name, int x, int y, int priority, List<Integer> tiles) {
            this.tiles = Collections.unmodifiableList(new ArrayList<>(tiles));
            this.key = key;
            this.name = name;
            this.x = x;
            this.y = y;
            this.priority = priority;
        }
    }

    public Set<Integer> selectedExits = Collections.emptySet();
    public mod.mining.MiningLayout draft;
    public int direction = -1, exports;
    public Delivery delivery;
    public mindustry.world.blocks.distribution.Conveyor belt;
    public int click = -1, lanes = 1;
    public boolean modular;
    private mod.mining.MiningLayout queued;

    public void transport(mod.mining.MiningLayout layout) {
        queued = layout;
        selected = layout.key();
    }

    public static final class Query {
        public Set<Integer> selectedExits = Collections.emptySet();
        public mod.mining.MiningLayout draft;
        public int direction = -1, exports;
        public Delivery delivery;
        public mindustry.world.blocks.distribution.Conveyor belt;
        public int click, lanes;
        public boolean modular;
        public mod.mining.MiningLayout queued;
        public final String target;
        public boolean bridges = true, explore;
        public final Set<String> skipped;
        public final List<Entry> found = new ArrayList<>();

        Query(String target, Set<String> skipped) {
            this.target = target;
            this.skipped = skipped;
        }

        public Query forNeighbor() {
            Query peer = new Query(null, java.util.Collections.emptySet());
            peer.belt = belt;
            peer.bridges = bridges;
            peer.explore = explore;
            return peer;
        }

        public boolean includes(String key) {
            return target != null ? target.equals(key) : !skipped.contains(key);
        }
    }

    private List<Entry> entries = Collections.emptyList();
    private final Set<String> dismissed = new HashSet<>();
    private String selected;

    public boolean bridges = true;

    public Query query() {
        Query q = new Query(selected, new HashSet<>(dismissed));
        q.draft = draft;
        q.selectedExits = draft == null ? Collections.emptySet() : selectedExits;
        q.direction = direction;
        q.exports = exports;
        q.queued = queued;
        q.delivery = delivery;
        q.belt = belt == null ? (mindustry.world.blocks.distribution.Conveyor) mindustry.content.Blocks.conveyor : belt;
        q.click = click;
        q.lanes = lanes;
        q.bridges = bridges;
        q.explore = selected != null;
        return q;
    }

    public void publish(Query q) {
        modular = q.modular;
        entries = Collections.unmodifiableList(q.found);
    }

    public List<Entry> entries() {
        return entries;
    }

    public boolean dismissed(String key) {
        return dismissed.contains(key);
    }

    public void reset() {
        queued = null;
        selected = null;
        belt = null;
        clearSite();
        bridges = true;
        dismissed.clear();
        entries = Collections.emptyList();
    }

    private void clearSite() {
        selectedExits = Collections.emptySet();
        draft = null;
        direction = -1;
        exports = 0;
        delivery = null;
        click = -1;
        modular = false;
        lanes = 1;
    }

    public void selectAt(String key, int tile) {
        clearSite();
        click = tile;
        selected = key;
        select(key);
    }

    public void select(String key) {
        if (!Objects.equals(selected, key))
            clearSite();
        queued = null;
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
