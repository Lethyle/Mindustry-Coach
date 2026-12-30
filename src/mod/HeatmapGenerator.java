/*
 * Coordinate planner selection, published layouts and edit history across world revisions.
 *
 * Referenced by GameGUI, PlanPreparation, PlanningQueue.
 * Uses MiningLayout, PlanCatalog, Delivery.
 */
package mod;

import arc.Core;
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

    private static final int historyLimit = 50;

    private static final class Checkpoint {
        final MiningLayout plan;
        final boolean automatic;

        Checkpoint(MiningLayout plan, boolean automatic) {
            this.plan = plan;
            this.automatic = automatic;
        }
    }

    private static final Deque<Checkpoint> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private static MiningLayout edited, original;

    public static boolean canReset() {
        return original != null && edited == layout && original != layout && !awaitingPlan();
    }

    public static boolean resetPlan() {
        if (!canReset())
            return false;
        var target = original.restoreOn(layout);
        if (target == null)
            return false;
        original = target;
        return applyEdit(layout, target);
    }

    // Repeated searches during a demolition share a single undo boundary.
    private static MiningLayout automatic, restoredChoice;

    public static void clearEdits() {
        undo.clear();
        redo.clear();
        automatic = restoredChoice = original = edited = null;
    }

    private static void publishEdit(mod.planning.PlanCatalog.Query q, MiningLayout next) {
        if (q.draft != null) {
            if (edited != q.draft)
                clearEdits();
            if (original == null)
                original = q.draft;
            if (next != original && original.sameLayout(next) && new mod.planning.PlanProgress().fits(original.plan))
                next = original;
            undo.addLast(new Checkpoint(q.draft, false));
            if (undo.size() > historyLimit) {
                int manual = 0;
                for (var entry : undo)
                    if (!entry.automatic)
                        manual++;
                while (manual > historyLimit || undo.size() > 2 * historyLimit + 1)
                    if (!undo.removeFirst().automatic)
                        manual--;
            }
            redo.clear();
            automatic = restoredChoice = null;
            edited = next;
            catalog.delivery = next.destination;
            catalog.exports = next.connectedCount();
        } else
            clearEdits();
        catalog.draft = null;
        catalog.publish(q);
        publish(next);
    }

    private static boolean reconsider(MiningLayout prior, MiningLayout next, mod.planning.PlanCatalog.Query query) {
        if (prior == null || prior != layout || prior != edited || prior == original || query.draft != null
                || next.plan == null || next.plan.steps.isEmpty() || prior.key() == null
                || !prior.key().equals(next.key()) || prior.transport != next.transport
                || prior.deliveryOnly != next.deliveryOnly)
            return false;
        boolean repeat = prior == automatic;
        var checkpoint = repeat ? undo.getLast().plan : prior;
        var restored = checkpoint.restoreOn(next);
        if (restored != null && prior == restoredChoice) {
            catalog.publish(query);
            restoredChoice = edited = restored;
            publish(restored);
            return true;
        }
        restoredChoice = null;
        if (repeat)
            undo.removeLast();
        undo.addLast(new Checkpoint(restored == null ? checkpoint : restored, true));
        redo.clear();
        automatic = edited = next;
        catalog.publish(query);
        publish(next);
        if (!repeat && restored != null)
            mod.ui.PlannerNotice.show("Plan updated. Ctrl+Z to restore your layout.", 4f);
        return true;
    }

    public static boolean applyEdit(MiningLayout before, MiningLayout next) {
        if (layout != before || awaitingPlan() || next == null || !new mod.planning.PlanProgress().fits(next.plan))
            return false;
        var q = catalog.query();
        q.draft = before;
        q.found.addAll(catalog.entries());
        q.modular = catalog.modular;
        completed = revision.incrementAndGet();
        publishEdit(q, next);
        return true;
    }

    public static boolean history(boolean forward) {
        var from = forward ? redo : undo;
        if (awaitingPlan() || edited != layout || from.isEmpty())
            return false;
        var target = from.peekLast().plan.restoreOn(layout);
        if (target == null) {
            mod.ui.PlannerNotice.show("That layout no longer fits.", 3f);
            return false;
        }
        var entry = from.removeLast();
        (forward ? undo : redo).addLast(new Checkpoint(layout, entry.automatic));
        var previous = entry.plan;
        if (previous == original)
            original = target;
        if (previous == automatic)
            automatic = target;
        restoredChoice = !forward && entry.automatic ? target : null;
        edited = target;
        catalog.delivery = edited.destination;
        catalog.exports = edited.connectedCount();
        completed = revision.incrementAndGet();
        publish(edited);
        return true;
    }

    public static void prepared(mod.planning.PlanCatalog.Query q, MiningLayout hit) {
        completed = revision.get();
        publishEdit(q, hit);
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

    private static void publish(MiningLayout next) {
        layout = next;
        placements = Collections.unmodifiableList(next.drills);
    }

    public static long revision() {
        return revision.get();
    }

    // Delegate on the planning worker.
    public static void update(int mapWidth, long version, long generation,
            java.util.concurrent.Callable<WorldSnapshot> snapshot, mod.planning.PlanPreparation prepared,
            Runnable resolved) {
        if (version != revision.get() || generation != changes)
            return;
        MiningLayout prior = completed == version && width == mapWidth ? layout : null;
        try {
            Drill drill = selected;
            var query = mod.planning.PlanRecovery.onGameThread(catalog::query);
            MiningLayout cached = prior == null ? prepared.take(query, drill, generation) : null;
            MiningLayout next = cached != null ? cached : planner.plan(snapshot, prior, drill, query);
            Core.app.post(() -> {
                if (version == revision.get() && generation == changes && (prior == null || prior == layout)) {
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
                            return;
                        }
                    }
                    if (!reconsider(prior, next, query))
                        publishEdit(query, next);
                }
            });
        } catch (java.util.concurrent.CancellationException obsolete) {
            // A newer scanner generation is already pending.
        } catch (InterruptedException ex) {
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
