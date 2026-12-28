/*
 * Prepare one speculative result for reuse when the player requests it.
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
    private static final int LIMIT = 6;
    private final Map<List<?>, Result> ready = Collections
            .synchronizedMap(new LinkedHashMap<List<?>, Result>(16, .75f, true) {
                protected boolean removeEldestEntry(Map.Entry<List<?>, Result> eldest) {
                    return size() > 2 * LIMIT;
                }
            });
    private final Set<List<?>> attempted = new LinkedHashSet<>();
    private volatile List<?> active;
    private Future<?> job;
    private long version = -1;
    private Object focus;
    private List<?> rules;
    private List<PlanCatalog.Entry> entries = Collections.emptyList();

    private static final class Result {
        final MiningLayout layout;
        final PlanCatalog.Query request;

        Result(MiningLayout layout, PlanCatalog.Query request) {
            this.layout = layout;
            this.request = request;
        }
    }

    // Ordinary deposits have no click-dependent geometry. Paired rows do.
    private static List<?> key(PlanCatalog.Query q, Drill drill, long epoch, List<PlanCatalog.Entry> entries) {
        int click = q.click;
        for (var entry : entries)
            if (entry.key.equals(q.target) && entry.tiles.size() <= LayoutSearch.ordinaryLimit)
                click = -1;
        return Arrays.asList(epoch, q.target, click, drill, q.belt, q.bridges, q.lanes, q.delivery,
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
        if (epoch != version || !context().equals(rules)) {
            clear();
            return;
        }
        if (!key(q, drill, epoch, entries).equals(active))
            cancel();
    }

    public MiningLayout take(PlanCatalog.Query q, Drill drill, long epoch) throws Exception {
        if (ready.isEmpty() || q.target == null)
            return null;
        return PlanRecovery.onGameThread(() -> lookup(q, drill, epoch));
    }

    MiningLayout lookup(PlanCatalog.Query q, Drill drill, long epoch) {
        var id = key(q, drill, epoch, entries);
        Result hit = ready.get(id);
        if (hit == null || epoch != HeatmapGenerator.changeVersion() || !context().equals(rules))
            return null;
        for (var option : hit.layout.options)
            if (!new PlanProgress().fits(option.plan))
                return null;
        q.found.addAll(hit.request.found);
        q.modular = hit.request.modular;
        return hit.layout;
    }

    private List<?> keyForHover(PlanCatalog catalog, long epoch) {
        return key(nearby(catalog, HeatmapGenerator.hovering, HeatmapGenerator.hoverTile),
                HeatmapGenerator.preference(), epoch, catalog.entries());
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
        if (catalog.entries().isEmpty() || Vars.state.isMenu() || Vars.player == null)
            return;
        boolean inspecting = inspected != null;
        Object target = inspecting ? Collections.singletonList(current) : HeatmapGenerator.hovering;
        if (epoch == version && !inspecting && !(focus instanceof List) && !Objects.equals(focus, target)) {
            focus = target;
            idle = false;
            if (target != null && !attempted.contains(keyForHover(catalog, epoch))) {
                cancel();
                if (attempted.size() >= LIMIT) {
                    var oldest = attempted.iterator().next();
                    ready.remove(oldest);
                    attempted.remove(oldest);
                }
            }
        }
        if (epoch != version || !Objects.equals(focus, target)) {
            if (version != epoch || !context().equals(rules))
                clear();
            else {
                cancel();
                idle = false;
                attempted.clear();
            }
            version = epoch;
            focus = target;
            rules = context();
            entries = catalog.entries();
        }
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
            var id = key(q, drill, epoch, entries);
            if (!attempted.contains(id) && !ready.containsKey(id)) {
                cancel();
                if (attempted.size() >= LIMIT)
                    attempted.remove(attempted.iterator().next());
                start(q, drill, worker, snapshot);
                return;
            }
        }
        if (idle || job != null && !job.isDone() || attempted.size() >= LIMIT)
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
            var entries = new ArrayList<>(catalog.entries());
            float x = Core.camera.position.x / Vars.tilesize, y = Core.camera.position.y / Vars.tilesize;
            entries.sort(Comparator.comparingInt((PlanCatalog.Entry e) -> e.key.equals(focus) ? 0 : 1)
                    .thenComparingDouble(e -> Math.hypot(e.x - x, e.y - y)).thenComparing(e -> e.key));
            for (var entry : entries) {
                if (catalog.dismissed(entry.key)
                        || entry.tiles.size() > LayoutSearch.ordinaryLimit && !entry.key.equals(focus))
                    continue;
                var q = nearby(catalog, entry.key,
                        entry.key.equals(focus) ? HeatmapGenerator.hoverTile : entry.tiles.get(0));
                if (start(q, drill, worker, snapshot))
                    return;
            }
        }
        // No more work until the world or the inspected plan changes.
        idle = true;
    }

    private boolean idle;
    private MiningLayout last;
    private String hint;

    private boolean start(PlanCatalog.Query q, Drill drill, ExecutorService worker, Callable<WorldSnapshot> snapshot) {
        long epoch = version;
        List<?> id = key(q, drill, epoch, entries);
        if (ready.containsKey(id) || !attempted.add(id))
            return false;
        active = id;
        job = worker.submit(() -> {
            try {
                MiningLayout layout = new MiningPlanner().plan(snapshot, null, drill, q);
                synchronized (this) {
                    if (active == id && layout.plan != null && epoch == HeatmapGenerator.changeVersion()) {
                        ready.put(id, new Result(layout, q));
                    }
                }
            } catch (CancellationException | InterruptedException cancelled) {
                // Superseded by an explicit request.
            } catch (Exception ex) {
                if (active == id)
                    arc.util.Log.err("Coach preparation failed", ex);
            }
        });
        return true;
    }
}
