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
        long start = System.nanoTime();
        supersede();
        if (latest == null || epoch != HeatmapGenerator.changeVersion()) {
            capture.run();
            return;
        }
        var q = HeatmapGenerator.catalog.query();
        var hit = prepared.lookup(q, HeatmapGenerator.preference(), epoch);
        if (hit != null) {
            long found = System.nanoTime();
            cancelRunning();
            resolved = blocks;
            HeatmapGenerator.prepared(q, hit);
            PlanningActivity.current.published(start, start, found, System.nanoTime(), true);
        } else
            request(latest, start);
    }

    private long epoch;
    private int ticks;

    public void prepare() {
        supersede();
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

    // A snapshot refresh can keep the same player intent. A new revision
    // supersedes even a valid search on the very same snapshot.
    private static final class Search {
        final long revision;
        Future<?> job;

        Search(long revision) {
            this.revision = revision;
        }

        boolean superseded(long current) {
            return revision != current;
        }
    }

    private Search running;
    private long pendingSince;

    private void supersede() {
        if (running != null && running.superseded(HeatmapGenerator.revision()))
            cancelRunning();
    }

    private void cancelRunning() {
        pending = null;
        if (running != null) {
            if (running.job.cancel(true))
                PlanningActivity.current.superseded.increment();
            running = null;
        }
    }

    private long session;

    public void reset() {
        session++;
        QueueTiles.reset();
        mod.mining.MiningPlanner.clearTerrain();
        blocks = resolved = 0;
        latest = shared = null;
        prepared.clear();
        cancelRunning();
        PlanningActivity.current = new PlanningActivity();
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
            request(map, System.nanoTime());
    }

    private void request(WorldSnapshot map, long requested) {
        supersede();
        if (HeatmapGenerator.awaitingPlan())
            prepared.promote(HeatmapGenerator.catalog.query(), HeatmapGenerator.preference(), epoch);
        if (running != null) {
            // Only the latest snapshot needs another pass.
            if (pending == null)
                pendingSince = requested;
            pending = map;
            return;
        }
        long token = session;
        long physical = blocks, since = inputs;
        long revision = HeatmapGenerator.revision(), generation = HeatmapGenerator.changeVersion();
        Search search = new Search(revision);
        running = search;
        search.job = worker.submit(() -> {
            try {
                HeatmapGenerator.update(map.width, revision, generation, since, () -> copyForSearch(map, token),
                        prepared, requested, () -> {
                            if (token == session)
                                resolved = physical;
                        });
            } finally {
                Core.app.post(() -> {
                    // A cancelled task can finish after its replacement was submitted.
                    if (running != search)
                        return;
                    running = null;
                    if (pending != null) {
                        WorldSnapshot next = pending;
                        pending = null;
                        if (next == latest && epoch == HeatmapGenerator.changeVersion()
                                && (blocks != resolved || HeatmapGenerator.awaitingPlan()))
                            request(next, pendingSince);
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
