/*
 * Serialize active planning work and replace superseded waiting requests.
 *
 * Referenced by TileDetection.
 * Uses HeatmapGenerator, WorldSnapshot, PlanPreparation.
 */
package mod.planning;

import arc.Core;
import java.util.concurrent.*;
import mod.HeatmapGenerator;
import mod.world.WorldSnapshot;

public final class PlanningQueue {
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Coach-Planner");
        t.setDaemon(true);
        return t;
    });
    private final PlanPreparation prepared = new PlanPreparation();
    private WorldSnapshot pending, latest;
    private volatile WorldSnapshot shared;

    public void explicit(Runnable capture) {
        if (latest == null || epoch != HeatmapGenerator.changeVersion()) {
            capture.run();
            return;
        }
        var q = HeatmapGenerator.catalog.query();
        var hit = prepared.lookup(q, HeatmapGenerator.preference(), epoch);
        if (hit != null) {
            pending = null;
            resolved = blocks;
            HeatmapGenerator.prepared(q, hit);
        } else
            request(latest);
    }

    private long epoch;
    private int ticks;

    public void prepare() {
        if (latest == null || running != null || HeatmapGenerator.awaitingPlan()
                || epoch != HeatmapGenerator.changeVersion() || ++ticks % 10 != 0)
            return;
        // Every prepared layout needs its original snapshot for case exports.
        long bytes = (long) latest.bytes.length + (latest.floorDrops == null ? 0 : latest.floorDrops.length);
        if (bytes + mod.mining.MiningLayout.minimumBytes > PreparedPlans.budget)
            return;
        long token = session;
        WorldSnapshot map = latest;
        prepared.schedule(worker, () -> copyForSearch(map, token), epoch);
    }

    private Future<?> running;
    private long session;

    public void reset() {
        session++;
        QueueTiles.reset();
        mod.mining.MiningPlanner.clearTerrain();
        blocks = resolved = 0;
        latest = shared = null;
        prepared.clear();
        PlanningActivity.current = new PlanningActivity();
        pending = null;
        if (running != null)
            running.cancel(true);
        running = null;
    }

    private long blocks, resolved, inputs;

    public void capture(WorldSnapshot map, boolean changed) {
        long current = PlanningChanges.version();
        if (inputs != current || (changed || epoch != HeatmapGenerator.changeVersion())
                && PlanProgress.complete(HeatmapGenerator.activePlan()))
            blocks++;
        if (inputs != current)
            prepared.prune();
        inputs = current;
        latest = map;
        epoch = HeatmapGenerator.changeVersion();
        shared = null;
        if (blocks != resolved || HeatmapGenerator.awaitingPlan())
            request(map);
    }

    private void request(WorldSnapshot map) {
        if (HeatmapGenerator.awaitingPlan())
            prepared.promote(HeatmapGenerator.catalog.query(), HeatmapGenerator.preference(), epoch);
        if (running != null) {
            // Only the latest snapshot needs another pass.
            pending = map;
            return;
        }
        long token = session;
        long physical = blocks, since = inputs;
        long revision = HeatmapGenerator.revision(), generation = HeatmapGenerator.changeVersion();
        running = worker.submit(() -> {
            try {
                HeatmapGenerator.update(map.width, revision, generation, since, () -> copyForSearch(map, token),
                        prepared, () -> {
                            if (token == session)
                                resolved = physical;
                        });
            } finally {
                Core.app.post(() -> {
                    if (token != session)
                        return;
                    running = null;
                    if (pending != null) {
                        WorldSnapshot next = pending;
                        pending = null;
                        if (next == latest && epoch == HeatmapGenerator.changeVersion()
                                && (blocks != resolved || HeatmapGenerator.awaitingPlan()))
                            request(next);
                    }
                });
            }
        });
    }

    private WorldSnapshot copyForSearch(WorldSnapshot map, long token) throws Exception {
        WorldSnapshot cached = shared;
        if (cached != null)
            return cached;
        long expected = epoch;
        FutureTask<WorldSnapshot> copy = new FutureTask<>(() -> {
            if (token != session || map != latest || expected != HeatmapGenerator.changeVersion())
                throw new CancellationException();
            return shared = new WorldSnapshot(map.width, map.height, map.channels, map.bytes.clone(), map.offset,
                    map.floorDrops == null ? null : map.floorDrops.clone());
        });
        Core.app.post(copy);
        try {
            return copy.get(2, TimeUnit.SECONDS);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof CancellationException)
                throw (CancellationException) ex.getCause();
            throw ex;
        } finally {
            copy.cancel(false);
        }
    }
}
