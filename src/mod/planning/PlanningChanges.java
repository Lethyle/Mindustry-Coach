/*
 * Track changes to planning inputs separately from physical construction progress.
 *
 * Referenced by QueueTiles, MiningSite, HeatmapGenerator and PlanPreparation.
 * Uses LayoutGrid and MiningLayout.
 */
package mod.planning;

import arc.math.geom.Point2;
import java.util.*;
import mod.mining.MiningLayout;
import mod.planning.layout.LayoutGrid;

public final class PlanningChanges {
    private static final Deque<int[]> batches = new ArrayDeque<>();
    private static volatile long version;
    private static int retained;

    private PlanningChanges() {
    }

    public static long version() {
        return version;
    }

    public static synchronized void reset() {
        batches.clear();
        retained = 0;
        version++;
    }

    static synchronized void record(Set<Integer> positions) {
        if (positions.isEmpty())
            return;
        batches.addLast(positions.stream().mapToInt(Integer::intValue).toArray());
        retained += positions.size();
        // Fall back to a fresh search when a request predates the retained changes.
        while (retained > 8192)
            retained -= batches.removeFirst().length;
        version++;
    }

    public static synchronized boolean valid(long since, LayoutGrid grid) {
        if (since == version)
            return true;
        if (grid == null || expired(since))
            return false;
        long cursor = version - batches.size();
        for (int[] batch : batches) {
            if (++cursor <= since)
                continue;
            for (int pos : batch)
                if (affected(grid, Point2.x(pos), Point2.y(pos)))
                    return false;
        }
        return true;
    }

    static synchronized boolean expired(long since) {
        return since > version || since < version - batches.size();
    }

    // Even an unused tile can change a rejected route and hence the final order.
    // Reuse only complete results whose search inputs still match.
    private static boolean affected(LayoutGrid g, int x, int y) {
        if (g.dependsOn(x, y))
            return true;
        if (g.neighbor != null && g.neighbor.grid.dependsOn(x, y))
            return true;
        for (var peer : g.additionalNeighbors)
            if (peer.grid.dependsOn(x, y))
                return true;
        return false;
    }

    public static boolean valid(long since, MiningLayout result) {
        if (since == version)
            return true;
        if (result.plan == null || result.options.isEmpty())
            return false;
        for (var option : result.options)
            if (!valid(since, option.input))
                return false;
        return true;
    }
}
