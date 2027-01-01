/*
 * Prepare visible deposits and likely edits while the planning worker is idle.
 *
 * Referenced by PlanningQueue, HeatmapGenerator.
 * Uses HeatmapGenerator, PlanCatalog, MiningLayout.
 */
package mod.planning;

import arc.Core;
import java.util.*;
import java.util.concurrent.*;
import mindustry.Vars;
import mindustry.world.blocks.production.Drill;
import mod.HeatmapGenerator;
import mod.mining.MiningLayout;
import mod.mining.MiningPlanner;
import mod.planning.layout.LayoutSearch;
import mod.world.WorldSnapshot;

/**
 * One speculative job on the existing planner. Only complete results are
 * eligible.
 */
public final class PlanPreparation {
    private final PreparedPlans ready = new PreparedPlans(PreparedPlans.budget);
    private final Set<List<?>> attempted = new LinkedHashSet<>();
    private volatile List<?> active;
    private List<PlanCatalog.Entry> ordered;
    private int cursor;
    private List<?> retry;
    private Future<?> job;
    private long version = -1;
    private Object focus;
    private List<?> rules;
    private List<PlanCatalog.Entry> entries = Collections.emptyList();

    // Ordinary deposits have no click-dependent geometry. Paired rows do.
    private static List<?> key(PlanCatalog.Query q, Drill drill, List<PlanCatalog.Entry> entries) {
        int click = q.click;
        for (var entry : entries)
            if (entry.key.equals(q.target) && entry.tiles.size() <= LayoutSearch.ordinaryLimit)
                click = -1;
        return Arrays.asList(q.target, click, drill, q.belt, q.bridges, q.lanes, q.delivery,
                q.draft == null ? null : q.draft.plan, q.selectedExits, q.queued, q.direction, q.exports, q.explore);
    }

    private static List<?> context() {
        List<Object> values = new ArrayList<>();
        values.add(Vars.player.team());
        values.add(Vars.state.rules.buildCostMultiplier);
        for (var block : Vars.content.blocks())
            if (block instanceof Drill || block instanceof mindustry.world.blocks.distribution.Conveyor
                    || block == mindustry.content.Blocks.router
                    || block instanceof mindustry.world.blocks.distribution.OverflowGate
                    || block == mindustry.content.Blocks.itemBridge || block == mindustry.content.Blocks.junction)
                values.add(mod.mining.MiningDemand.available(block));
        return values;
    }

    public void clear() {
        cancel();
        ready.clear();
        entries = Collections.emptyList();
        attempted.clear();
        ordered = null;
        retry = null;
        focus = last = null;
        idle = false;
        version = -1;
    }

    private synchronized void cancel() {
        if (job != null && !job.isDone()) {
            job.cancel(true);
            attempted.remove(active);
        }
        active = null;
        job = null;
    }

    void promote(PlanCatalog.Query q, Drill drill, long epoch) {
        if (epoch != HeatmapGenerator.changeVersion() || !context().equals(rules)) {
            clear();
            return;
        }
        if (!key(q, drill, entries).equals(active))
            cancel();
    }

    public MiningLayout take(PlanCatalog.Query q, Drill drill, long epoch) throws Exception {
        if (ready.isEmpty() || q.target == null)
            return null;
        return PlanRecovery.onGameThread(() -> lookup(q, drill, epoch));
    }

    void prune() {
        ready.prune();
    }

    MiningLayout lookup(PlanCatalog.Query q, Drill drill, long epoch) {
        var id = key(q, drill, entries);
        ready.prune();
        var hit = ready.get(id);
        if (hit == null || epoch != HeatmapGenerator.changeVersion() || !context().equals(rules))
            return null;
        if (!PlanningChanges.valid(hit.version, hit.layout) || !fits(hit.layout)) {
            ready.invalidate(id);
            attempted.remove(id);
            ordered = null;
            idle = false;
            return null;
        }
        hit.hits++;
        PlanningActivity.current.hits.increment();
        q.found.addAll(hit.found);
        q.modular = hit.modular;
        return hit.layout;
    }

    public static boolean fits(MiningLayout layout) {
        var progress = new PlanProgress();
        for (var option : layout.options)
            if (option.plan == null || !progress.fits(option.plan))
                return false;
        return true;
    }

    private List<?> keyForHover(PlanCatalog catalog) {
        return key(nearby(catalog, HeatmapGenerator.hovering, HeatmapGenerator.hoverTile),
                HeatmapGenerator.preference(), catalog.entries());
    }

    private PlanCatalog.Query nearby(PlanCatalog catalog, String target, int tile) {
        var q = new PlanCatalog.Query(target, Collections.emptySet());
        q.click = tile;
        q.explore = true;
        q.lanes = 1;
        q.bridges = catalog.bridges;
        q.belt = catalog.query().belt;
        return q;
    }

    void schedule(ExecutorService worker, Callable<WorldSnapshot> snapshot, long epoch) {
        schedule(worker, snapshot, epoch, HeatmapGenerator.catalog, HeatmapGenerator.layout,
                HeatmapGenerator.inspecting, HeatmapGenerator.preference());
    }

    void schedule(ExecutorService worker, Callable<WorldSnapshot> snapshot, long epoch, PlanCatalog catalog,
            MiningLayout current, String inspected, Drill drill) {
        if (epoch != HeatmapGenerator.changeVersion() || catalog.entries().isEmpty() || Vars.state.isMenu()
                || Vars.player == null)
            return;
        boolean inspecting = inspected != null;
        Object target = inspecting ? Collections.singletonList(current) : HeatmapGenerator.hovering;
        long latest = PlanningChanges.version();
        if (version != latest || !Objects.equals(focus, target) || entries != catalog.entries()) {
            var now = context();
            if (!now.equals(rules))
                clear();
            if (version != latest) {
                ready.prune();
                ready.inputsChanged();
                retry = null;
                attempted.clear();
                version = latest;
            }
            if (!Objects.equals(focus, target) && (inspecting || focus instanceof List))
                attempted.clear();
            focus = target;
            rules = now;
            entries = catalog.entries();
            ordered = null;
            idle = false;
            if (!inspecting && target != null) {
                var hover = keyForHover(catalog);
                if (!hover.equals(active) && !ready.contains(hover)) {
                    attempted.remove(hover);
                    cancel();
                }
            }
        }
        if (!inspecting) {
            var camera = Core.camera;
            int tile = mindustry.Vars.tilesize;
            float x = camera.position.x / tile, y = camera.position.y / tile;
            float w = camera.width / (2 * tile), h = camera.height / (2 * tile);
            if (view == null || view.moved(x, y, w, h)) {
                ordered = null;
                view = new View(x, y, w, h);
                idle = false;
                attempted.clear();
            }
        }
        if (inspecting && last != current)
            ready.prioritize(Collections.singletonMap(inspected, 0));
        if (inspecting && (last != current || !Objects.equals(hint, HeatmapGenerator.hint))) {
            idle = false;
            last = current;
            hint = HeatmapGenerator.hint;
        }
        if (inspecting && current.handEdited)
            return;
        var destination = HeatmapGenerator.destinationHover;
        if (inspecting && destination != null && current.editable() && current.key().equals(inspected)
                && catalog.query().target != null) {
            var q = catalog.query();
            q.draft = current;
            q.exports = current.connectedCount();
            q.selectedExits = HeatmapGenerator.destinationExits;
            q.direction = -1;
            q.delivery = destination;
            var id = key(q, drill, entries);
            if (id.equals(active) && job != null && !job.isDone())
                return;
            if (!attempted.contains(id) && !ready.contains(id)) {
                cancel();
                start(q, drill, worker, snapshot);
                return;
            }
        }
        if (idle || job != null && !job.isDone())
            return;
        if (inspecting) {
            if (!current.editable() || current.deliveryOnly || !current.key().equals(inspected))
                return;
            if (catalog.query().target == null)
                return;
            var choices = new ArrayList<PlanCatalog.Query>();
            for (int count : new int[] { current.connectedCount() - 1, current.connectedCount() + 1 }) {
                if (count < 0 || count > current.exports())
                    continue;
                var q = catalog.query();
                q.draft = current;
                q.direction = -1;
                q.exports = count;
                q.delivery = current.destination;
                choices.add(q);
            }
            if (!current.transport) {
                var bridge = catalog.query();
                bridge.bridges = !bridge.bridges;
                choices.add(bridge);
                for (var belt : new mindustry.world.Block[] { mindustry.content.Blocks.conveyor,
                        mindustry.content.Blocks.titaniumConveyor }) {
                    if (belt == bridge.belt || !mod.mining.MiningDemand.available(belt))
                        continue;
                    var q = catalog.query();
                    q.belt = (mindustry.world.blocks.distribution.Conveyor) belt;
                    choices.add(q);
                }
            }
            choices.sort(Comparator.comparingInt(q -> Objects.equals(hint,
                    q.draft != null ? "outputs" : q.bridges != catalog.bridges ? "bridge" : "belt") ? 0 : 1));
            for (var q : choices)
                if (start(q, drill, worker, snapshot))
                    return;
        } else {
            if (ordered == null) {
                ordered = new ArrayList<>(catalog.entries());
                cursor = 0;
                Map<String, Integer> order = new HashMap<>();
                for (var e : ordered)
                    order.put(e.key, e.key.equals(focus) ? 0 : view.priority(e.x, e.y));
                ready.prioritize(order);
                ordered.sort(Comparator.comparingInt((PlanCatalog.Entry e) -> order.get(e.key))
                        .thenComparingDouble(e -> Math.hypot(e.x - view.x, e.y - view.y)).thenComparing(e -> e.key));
            }
            while (cursor < ordered.size()) {
                var entry = ordered.get(cursor++);
                if (catalog.dismissed(entry.key)
                        || entry.tiles.size() > LayoutSearch.ordinaryLimit && !entry.key.equals(focus))
                    continue;
                if (!ready.affordable(entry.key)) {
                    // Remaining entries have equal or lower priority.
                    PlanningActivity.current.budgetStops.increment();
                    break;
                }
                var q = nearby(catalog, entry.key,
                        entry.key.equals(focus) ? HeatmapGenerator.hoverTile : entry.tiles.get(0));
                if (start(q, drill, worker, snapshot))
                    return;
            }
        }
        idle = true;
    }

    private View view;

    static final class View {
        final float x, y, w, h;

        View(float x, float y, float w, float h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }

        int priority(int tx, int ty) {
            float dx = Math.abs(tx - x), dy = Math.abs(ty - y);
            if (dx <= w && dy <= h)
                return 1;
            return dx <= 2 * w && dy <= 2 * h ? 2 : 3;
        }

        boolean moved(float cx, float cy, float width, float height) {
            return Math.abs(x - cx) > w / 2 || Math.abs(y - cy) > h / 2 || Math.abs(width - w) > w / 4
                    || Math.abs(height - h) > h / 4;
        }
    }

    private boolean idle;
    private MiningLayout last;
    private String hint;

    private boolean start(PlanCatalog.Query q, Drill drill, ExecutorService worker, Callable<WorldSnapshot> snapshot) {
        long since = version;
        var catalog = entries;
        List<?> id = key(q, drill, entries);
        if (ready.contains(id) || ready.rejected(id) || !attempted.add(id))
            return false;
        if (!id.equals(retry))
            retry = null;
        active = id;
        var activity = PlanningActivity.current;
        job = worker.submit(() -> {
            long start = System.nanoTime();
            activity.starts.increment();
            try {
                MiningLayout layout = new MiningPlanner().plan(snapshot, null, drill, q);
                synchronized (this) {
                    if (active != id || !PlanningChanges.valid(since, layout)) {
                        activity.interrupted.increment();
                        activity.discard(start);
                    } else {
                        activity.finished.increment();
                        if (layout.plan != null && ready.put(id,
                                new PreparedPlans.Result(layout, q, since, System.nanoTime() - start, catalog)))
                            activity.stored.increment();
                    }
                }
            } catch (CancellationException | InterruptedException cancelled) {
                activity.interrupted.increment();
                activity.discard(start);
                // A snapshot can change during construction without changing the
                // projected map. Allow that preparation to run again.
                Core.app.post(() -> {
                    if (active == id && !id.equals(retry)) {
                        retry = id;
                        activity.retries.increment();
                        ordered = null;
                        attempted.remove(id);
                        idle = false;
                    }
                });
            } catch (Exception ex) {
                if (active == id)
                    arc.util.Log.err("Coach preparation failed", ex);
            }
        });
        return true;
    }
}
