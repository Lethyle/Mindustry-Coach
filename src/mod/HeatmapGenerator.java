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

    public static void planTransport() {
        revision.incrementAndGet();
        catalog.transport(layout);
        selected = layout.drill;
        publish(layout.transportPreview());
        arc.Events.fire(new PlanningEvents.ScanRequested());
    }

    public static void refreshSelection() {
        revision.incrementAndGet();
        MiningLayout pending = new MiningLayout();
        pending.status = "Planning...";
        publish(pending);
        arc.Events.fire(new PlanningEvents.ScanRequested());
    }

    private static final MiningPlanner planner = new MiningPlanner();
    public static volatile MiningLayout layout = new MiningLayout();
    public static volatile List<int[]> placements = Collections.emptyList();
    private static final AtomicLong revision = new AtomicLong();
    private static long completed = -1;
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
            arc.Events.fire(new PlanningEvents.ScanRequested());
        }
    }

    public static void reset() {
        catalog.reset();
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
            java.util.concurrent.Callable<WorldSnapshot> snapshot) {
        if (version != revision.get() || generation != changes)
            return;
        MiningLayout prior = completed == version && width == mapWidth ? layout : null;
        try {
            Drill drill = selected;
            var query = mod.planning.PlanRecovery.onGameThread(catalog::query);
            MiningLayout next = planner.plan(snapshot, prior, drill, query);
            if (next == prior)
                return;
            if (version != revision.get() || generation != changes)
                return;
            width = mapWidth;
            completed = version;
            Core.app.post(() -> {
                if (version == revision.get() && generation == changes) {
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

    public static void generateAndLabel() {
        if (Core.app != null) {
            observeSelection();
            // Refresh the world independently of the current objective.
            if (activePlan() == null || activePlan().steps.isEmpty()
                    || mod.planning.PlanRecovery.complete(activePlan()))
                revision.incrementAndGet();
            arc.Events.fire(new PlanningEvents.RebuildRequested());
            return;
        }
        try {
            publish(planner.plan(NpyReader.read(Paths.get(Vars.modDirectory.path()).resolve("TileData.npy")), false));
        } catch (Exception ex) {
            Log.err("Cannot replay mining plan", ex);
        }
    }
}
