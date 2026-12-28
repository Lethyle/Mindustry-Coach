/*
 * Coalesce bursts of world changes and serialize scanner work.
 *
 * Referenced by TileDetection.
 */
package mod.world;

import arc.Core;
import arc.util.Log;
import arc.util.Timer;
import java.util.concurrent.*;
import java.util.function.Supplier;

/**
 * A one-shot deadline per burst. The worker has exclusive read access until it
 * returns.
 */
public final class ScanScheduler {
    private static final long BATCH_NS = 25_000_000L, MIN_INTERVAL_NS = 100_000_000L;
    private final Supplier<Runnable> capture;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "TileDetection-Worker");
        thread.setDaemon(true);
        return thread;
    });
    private Timer.Task pending;
    private Future<?> current;
    private boolean active, dirty;
    private long session, earliest, deadline;
    private long batches;

    public long batches() {
        return batches;
    }

    public ScanScheduler(Supplier<Runnable> capture) {
        this.capture = capture;
    }

    public void start() {
        stop();
        active = true;
        earliest = System.nanoTime();
        request();
    }

    public void stop() {
        session++;
        active = dirty = false;
        if (pending != null)
            pending.cancel();
        if (current != null)
            current.cancel(true);
        pending = null;
        current = null;
    }

    public void request() {
        if (!active || dirty)
            return;
        dirty = true;
        deadline = Math.max(earliest, System.nanoTime() + BATCH_NS);
        if (current == null)
            schedule();
    }

    private void schedule() {
        long token = session;
        float delay = Math.max(0, deadline - System.nanoTime()) / 1_000_000_000f;
        pending = Timer.schedule(() -> {
            if (session != token)
                return;
            pending = null;
            // More edits can push the deadline back while this timer is waiting.
            if (System.nanoTime() < deadline) {
                schedule();
                return;
            }
            dirty = false;
            earliest = System.nanoTime() + MIN_INTERVAL_NS;
            Runnable work;
            try {
                batches++;
                // Read live tiles here. Only the captured batch may cross to the worker.
                work = capture.get();
            } catch (RuntimeException ex) {
                Log.err("TileDetection: capture failed", ex);
                return;
            }
            if (work == null)
                return;
            current = worker.submit(() -> {
                try {
                    work.run();
                } catch (RuntimeException ex) {
                    Log.err("TileDetection: processing failed", ex);
                } finally {
                    Core.app.post(() -> {
                        if (session != token)
                            return;
                        current = null;
                        if (dirty)
                            schedule();
                    });
                }
            });
        }, delay);
    }
}
