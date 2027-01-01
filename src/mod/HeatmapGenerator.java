/*
 * Coordinate planner selection, published layouts and edit history across world revisions.
 *
 * Referenced by GameGUI, PlanPreparation, PlanningQueue.
 * Uses MiningLayout, PlanCatalog, Delivery.
 */
package mod;

import arc.Core;
import mod.planning.PlanningActivity;
import mod.planning.PlanningChanges;
import mod.planning.PlanPreparation;
import arc.util.Log;
import mod.io.TileFiles;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.world.blocks.production.Drill;
import mod.io.NpyReader;
import mod.mining.*;
import mod.world.WorldSnapshot;

public final class HeatmapGenerator {
    public static final mod.planning.PlanCatalog catalog = new mod.planning.PlanCatalog();

    public static void continueDelivery() {
        var remaining = layout.deliveryPreview();
        catalog.transport(layout);
        selected = layout.drill;
        completed = revision.incrementAndGet();
        publish(remaining);
    }

    public static void planTransport() {
        catalog.draft = null;
        catalog.transport(layout);
        selected = layout.drill;
        revision.incrementAndGet();
        publish(layout.transportPreview());
        arc.Events.fire(new PlanningEvents.PlanRequested(false));
    }

    public static boolean canReset() {
        return PlanHistory.canReset();
    }

    public static boolean resetPlan() {
        return PlanHistory.resetPlan();
    }

    public static void clearEdits() {
        PlanHistory.clearEdits();
    }

    static void publishRestored(MiningLayout target) {
        completed = revision.incrementAndGet();
        publish(target);
    }

    public static boolean applyEdit(MiningLayout before, MiningLayout next) {
        if (layout != before || awaitingPlan() || next == null || !new mod.planning.PlanProgress().fits(next.plan))
            return false;
        var q = catalog.query();
        q.draft = before;
        q.found.addAll(catalog.entries());
        q.modular = catalog.modular;
        completed = revision.incrementAndGet();
        PlanHistory.publishEdit(q, next);
        return true;
    }

    public static boolean history(boolean forward) {
        return PlanHistory.history(forward);
    }

    public static void prepared(mod.planning.PlanCatalog.Query q, MiningLayout hit) {
        if (!awaitingPlan())
            return;
        completed = revision.get();
        PlanHistory.publishEdit(q, hit);
    }

    public static boolean awaitingPlan() {
        return completed != revision.get();
    }

    public static void edit(int direction, int exports, mod.planning.Delivery destination) {
        edit(direction, exports, destination, Collections.emptySet());
    }

    public static void edit(int direction, int exports, mod.planning.Delivery destination, Set<Integer> exits) {
        if (awaitingPlan())
            return;
        catalog.selectedExits = exits;
        catalog.draft = layout;
        catalog.direction = direction;
        catalog.exports = exports;
        catalog.delivery = destination;
        refreshSelection();
    }

    public static void refreshSelection() {
        refreshSelection(false);
    }

    public static void refreshSelection(boolean stale) {
        revision.incrementAndGet();
        if (stale || layout.plan == null || !Objects.equals(layout.key(), catalog.current())) {
            MiningLayout pending = new MiningLayout();
            planner.stage = "Reading map...";
            pending.status = "Planning...";
            publish(pending);
        }
        arc.Events.fire(new PlanningEvents.PlanRequested(stale));
    }

    private static final MiningPlanner planner = new MiningPlanner();

    public static String planningStage() {
        return planner.stage;
    }

    public static volatile MiningLayout layout = new MiningLayout();
    public static volatile List<int[]> placements = Collections.emptyList();
    private static final AtomicLong revision = new AtomicLong();
    private static volatile long completed = -1;
    private static volatile long changes;

    public static void worldChanged() {
        changes++;
    }

    public static long changeVersion() {
        return changes;
    }

    private static int width;

    public static mod.planning.BuildPlan activePlan() {
        return layout.plan;
    }

    private static volatile Drill selected;

    public static Drill preference() {
        return selected;
    }

    public static String inspecting, hovering, hint;
    public static mod.planning.Delivery destinationHover;
    public static Set<Integer> destinationExits = Collections.emptySet();
    public static int hoverTile = -1;

    public static Drill drillType() {
        return selected == null ? (Drill) Blocks.mechanicalDrill : selected;
    }

    public static void chooseDrill(Drill drill) {
        selected = drill;
        refreshSelection();
    }

    public static void variant(int i) {
        if (i >= 0 && i < layout.options.size())
            publish(layout.options.get(i));
    }

    // Keep the last drill when switching to transport blocks during construction.
    public static void observeSelection() {
        if (layout.transport || Vars.state.isMenu() || Vars.control == null || Vars.control.input == null)
            return;
        mindustry.world.Block block = Vars.control.input.block;
        if (block instanceof Drill && block != (selected != null ? selected
                : layout.drill != null ? layout.drill : Blocks.mechanicalDrill)) {
            selected = (Drill) block;
            revision.incrementAndGet();
            publish(new MiningLayout());
            arc.Events.fire(new PlanningEvents.PlanRequested(false));
        }
    }

    public static void reset() {
        clearEdits();
        destinationHover = null;
        catalog.reset();
        hovering = inspecting = null;
        selected = null;
        revision.incrementAndGet();
        publish(new MiningLayout());
    }

    static void publish(MiningLayout next) {
        layout = next;
        placements = Collections.unmodifiableList(next.drills);
    }

    public static long revision() {
        return revision.get();
    }

    // Delegate on the planning worker.
    public static void update(int mapWidth, long version, long generation, long since,
            java.util.concurrent.Callable<WorldSnapshot> snapshot, mod.planning.PlanPreparation prepared,
            long requested, Runnable resolved) {
        if (version != revision.get() || generation != changes)
            return;
        var activity = PlanningActivity.current;
        activity.searches.increment();
        long started = System.nanoTime();
        boolean awaiting = completed != version;
        MiningLayout prior = !awaiting && width == mapWidth ? layout : null;
        try {
            Drill drill = selected;
            var query = mod.planning.PlanRecovery.onGameThread(catalog::query);
            MiningLayout cached = prior == null ? prepared.take(query, drill, generation) : null;
            if (prior == null && query.target != null && cached == null)
                activity.miss(version);
            MiningLayout next = cached != null ? cached : planner.plan(snapshot, prior, drill, query);
            long computed = System.nanoTime();
            Core.app.post(() -> {
                // An immediate cache hit can complete the request while this worker is running.
                if (version != revision.get() || awaiting && completed == version || prior != null && prior != layout
                        || mod.planning.QueueTiles.unsettled() || !PlanningChanges.valid(since, next)
                        || generation != changes && (next.plan == null || !PlanPreparation.fits(next))) {
                    activity.discard(started);
                    return;
                }
                resolved.run();
                width = mapWidth;
                completed = version;
                if (next == prior)
                    return;
                if (query.draft != null) {
                    catalog.draft = null;
                    if (next.plan == null) {
                        catalog.delivery = query.draft.destination;
                        catalog.exports = query.draft.connectedCount();
                        mod.ui.PlannerNotice.show(next.status, 3f);
                        publish(query.draft);
                        activity.published(requested, started, computed, System.nanoTime(), cached != null);
                        return;
                    }
                }
                if (!PlanHistory.reconsider(prior, next, query))
                    PlanHistory.publishEdit(query, next);
                activity.published(requested, started, computed, System.nanoTime(), cached != null);
            });
        } catch (java.util.concurrent.CancellationException obsolete) {
            activity.discard(started);
        } catch (InterruptedException ex) {
            activity.discard(started);
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            Log.err("Mining plan failed", ex);
        }
    }

    /** Offline fixture replay only. Live snapshots are event driven. */
    public static void replaySnapshot() {
        try {
            publish(planner.plan(NpyReader.read(TileFiles.directory().resolve("TileData.npy")), false));
        } catch (Exception ex) {
            Log.err("Cannot replay mining plan", ex);
        }
    }
}
