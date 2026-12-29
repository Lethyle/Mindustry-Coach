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

    private boolean receives(Building b, BitSet outlets) {
        var block = mod.planning.PlanStep.blockOf(b);
        if (block == null || outlets.isEmpty())
            return false;
        int start = key(b) + block.sizeOffset * (width + 1);
        for (int i = 0; i < block.size; i++, start += width) {
            int p = outlets.nextSetBit(start);
            if (p >= 0 && p < start + block.size)
                return true;
        }
        return false;
    }

    private boolean touches(Building b, BitSet planned) {
        if (b instanceof ItemBridgeBuild bridge && bridge.link != -1) {
            var target = mindustry.Vars.world.tile(bridge.link);
            if (target != null && planned.get(target.x + width * target.y))
                return true;
        }
        var block = mod.planning.PlanStep.blockOf(b);
        if (block == null)
            return true;
        int left = b.tileX() + block.sizeOffset, bottom = b.tileY() + block.sizeOffset;
        for (int y = Math.max(0, bottom - 1); y <= bottom + block.size; y++) {
            int start = planned.nextSetBit(y * width + Math.max(0, left - 1));
            if (start >= 0 && start <= y * width + Math.min(width - 1, left + block.size))
                return true;
        }
        return false;
    }

    public java.util.function.BooleanSupplier watch(BitSet planned, boolean edited, BitSet outlets) {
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
                    // Manual routes depend on adjacent feeds and remote bridge inputs.
                    if (!planned.get(pos) && (!edited || touches(b, planned) && !receives(b, outlets)))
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
