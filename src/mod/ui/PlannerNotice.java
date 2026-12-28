/*
 * Suppress duplicate planner notices while the first toast remains visible.
 *
 * Referenced by GameGUI, PlanDebug, HeatmapGenerator.
 */
package mod.ui;

import java.util.HashMap;
import mindustry.Vars;

/** Suppress repeated notices while their original toast is still visible. */
public final class PlannerNotice {
    private static final HashMap<String, Long> until = new HashMap<>();

    private PlannerNotice() {
    }

    static boolean visible() {
        long now = System.nanoTime();
        return until.values().stream().anyMatch(end -> end > now);
    }

    public static void show(String message, float seconds) {
        long now = System.nanoTime();
        until.values().removeIf(end -> now >= end);
        if (until.putIfAbsent(message, now + (long) ((seconds + .5f) * 1_000_000_000L)) == null)
            Vars.ui.showInfoToast(message, seconds);
    }
}
