package mod;

import arc.Core;
import arc.util.Log;
import java.nio.file.Paths;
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
        // Keep this exact transport first and fill the remaining slots on fixed drills.
        arc.Events.fire(new PlanningEvents.PlanRequested(false));
    }

    public static void prepared(mod.planning.PlanCatalog.Query q, MiningLayout hit) {
        catalog.draft = null;
        catalog.publish(q);
        completed = revision.get();
        publish(hit);
    }

    public static boolean awaitingPlan() {
        return completed != revision.get();
    }

    public static void edit(int direction, int exports, mod.planning.Delivery destination) {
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
            pending.status = "Planning...";
            publish(pending);
        }
        arc.Events.fire(new PlanningEvents.PlanRequested(stale));
    }

    private static final MiningPlanner planner = new MiningPlanner();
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

    // Called on the planning worker. Validate the active plan against live blocks,
    // including direction and bridge links.
    public static void update(int mapWidth, long version, long generation,
            java.util.concurrent.Callable<WorldSnapshot> snapshot, mod.planning.PlanPreparation prepared) {
        if (version != revision.get() || generation != changes)
            return;
        MiningLayout prior = completed == version && width == mapWidth ? layout : null;
        try {
            Drill drill = selected;
            var query = mod.planning.PlanRecovery.onGameThread(catalog::query);
            MiningLayout cached = prior == null ? prepared.take(query, drill, generation) : null;
            MiningLayout next = cached != null ? cached : planner.plan(snapshot, prior, drill, query);
            if (next == prior)
                return;
            if (version != revision.get() || generation != changes)
                return;
            width = mapWidth;
            completed = version;
            Core.app.post(() -> {
                if (version == revision.get() && generation == changes) {
                    if (query.draft != null) {
                        catalog.draft = null;
                        if (next.plan == null) {
                            catalog.delivery = query.draft.destination;
                            catalog.exports = query.draft.exports();
                            mod.ui.PlannerNotice.show(next.status, 3f);
                            publish(query.draft);
                            return;
                        }
                    }
                    catalog.publish(query);
                    publish(next);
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
            publish(planner.plan(NpyReader.read(Paths.get(Vars.modDirectory.path()).resolve("TileData.npy")), false));
        } catch (Exception ex) {
            Log.err("Cannot replay mining plan", ex);
        }
    }
}
