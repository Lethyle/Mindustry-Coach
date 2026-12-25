package mod.planning;

import arc.Core;
import java.util.concurrent.*;
import mod.HeatmapGenerator;
import mod.world.WorldSnapshot;

/**
 * One running search and one replaceable follow-up, independent of scanner and
 * file I/O.
 */
public final class PlanningQueue {
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Coach-Planner");
        t.setDaemon(true);
        return t;
    });
    private WorldSnapshot pending;
    private Future<?> running;
    private long session;

    public void reset() {
        session++;
        pending = null;
        if (running != null)
            running.cancel(true);
        running = null;
    }

    public void request(WorldSnapshot map) {
        if (running != null) {
            pending = map;
            return;
        }
        long token = session;
        long revision = HeatmapGenerator.revision(), generation = HeatmapGenerator.changeVersion();
        running = worker.submit(() -> {
            try {
                HeatmapGenerator.update(map.width, revision, generation, () -> copyForSearch(map, token));
            } finally {
                Core.app.post(() -> {
                    if (token != session)
                        return;
                    running = null;
                    if (pending != null) {
                        WorldSnapshot next = pending;
                        pending = null;
                        request(next);
                    }
                });
            }
        });
    }

    // Only a new search requires private bytes. Cached plan checks never copy the
    // map.
    private WorldSnapshot copyForSearch(WorldSnapshot map, long token) throws Exception {
        FutureTask<WorldSnapshot> copy = new FutureTask<>(() -> {
            if (token != session)
                throw new CancellationException();
            return new WorldSnapshot(map.width, map.height, map.channels, map.bytes.clone(), map.offset,
                    map.floorDrops == null ? null : map.floorDrops.clone());
        });
        Core.app.post(copy);
        try {
            return copy.get(2, TimeUnit.SECONDS);
        } finally {
            copy.cancel(false);
        }
    }
}
