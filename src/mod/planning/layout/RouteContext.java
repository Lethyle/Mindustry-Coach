/*
 * Capture infrastructure and remote inputs relevant to the local routing grid.
 *
 * Referenced by MiningSite.
 * Uses LayoutGrid, PlanStep.
 */
package mod.planning.layout;

import java.util.*;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild;

/**
 * Snapshot friendly infrastructure, including remote feeds into the local
 * route. Check only on world changes. A matching planned step is handled
 * independently by PlanProgress.
 */
public final class RouteContext {
    private final Team team;
    private final int width, left, right, bottom, top;
    private final Map<Integer, Long> states = new HashMap<>();

    public RouteContext(LayoutGrid g, Team team, int width) {
        this.team = team;
        this.width = width;
        left = g.left;
        right = left + g.width;
        bottom = g.bottom;
        top = bottom + g.height;
        for (Building b : team.data().buildings)
            if (relevant(b))
                states.put(key(b), state(b));
    }

    private boolean relevant(Building b) {
        return b.block.hasItems || b.block.outputsItems()
                || b.tileX() >= left && b.tileX() < right && b.tileY() >= bottom && b.tileY() < top;
    }

    private int key(Building b) {
        return b.tileX() + width * b.tileY();
    }

    private long state(Building b) {
        // A reserved drill changes from ConstructBuild to DrillBuild while
        // transport is being compared. Track the intended producer throughout.
        var block = mod.planning.PlanStep.blockOf(b);
        if (block instanceof mindustry.world.blocks.production.Drill)
            return ((long) block.id << 8) | (b.enabled ? 4L : 0L);
        int link = b instanceof ItemBridgeBuild bridge ? bridge.link : -1;
        return ((long) link << 32) | ((long) b.block.id << 8) | (b.rotation & 3) | (b.enabled ? 4L : 0L);
    }

    public java.util.function.BooleanSupplier watch(BitSet planned) {
        // A planned crossing may replace an existing belt. Removing or
        // rotating that original belt invalidates the crossing assumption.
        return () -> {
            int seen = 0;
            for (Building b : team.data().buildings) {
                if (!relevant(b))
                    continue;
                int pos = key(b);
                Long expected = states.get(pos);
                if (expected == null) {
                    if (!planned.get(pos))
                        return false;
                    continue;
                }
                if (expected.longValue() != state(b))
                    return false;
                seen++;
            }
            return seen == states.size();
        };
    }
}
