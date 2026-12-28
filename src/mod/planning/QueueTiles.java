/*
 * Reserve the player's pending construction footprints on the game thread.
 *
 * Referenced by TileDetection, MiningSite, PlanStep, PlacementRules, BeltSplice and ConveyorEdit.
 * Uses native unit plans and LayoutGrid.
 */
package mod.planning;

import arc.math.geom.Point2;
import java.util.Objects;
import mindustry.Vars;
import mindustry.entities.units.BuildPlan;
import mod.planning.layout.LayoutGrid;

public final class QueueTiles {
    private static final arc.struct.IntMap<BuildPlan> tiles = new arc.struct.IntMap<>();
    private static long fingerprint;

    private QueueTiles() {
    }

    // Rotation and bridge configuration can change without changing queue size.
    public static boolean refresh() {
        var unit = Vars.player == null ? null : Vars.player.unit();
        long hash = 0;
        if (unit != null)
            for (var p : unit.plans()) {
                if (p.breaking || p.block == null)
                    continue;
                hash = hash * 1000003 + Point2.pack(p.x, p.y);
                hash = hash * 1000003 + p.block.id + 1;
                hash = hash * 1000003 + p.rotation;
                hash = hash * 1000003 + Objects.hashCode(p.config);
            }
        if (hash == fingerprint)
            return false;
        fingerprint = hash;
        tiles.clear();
        if (unit != null)
            for (var p : unit.plans()) {
                if (p.breaking || p.block == null)
                    continue;
                int offset = p.block.sizeOffset;
                for (int i = 0; i < p.block.size; i++)
                    for (int j = 0; j < p.block.size; j++)
                        tiles.put(Point2.pack(p.x + offset + i, p.y + offset + j), p);
            }
        return true;
    }

    public static boolean contains(int pos) {
        return tiles.containsKey(pos);
    }

    // A future belt has one outgoing face. A drill can dump from any
    // edge, so protect neighbouring routes from its other mineable drops.
    public static boolean emits(int x, int y, int tx, int ty, mindustry.type.Item desired) {
        var p = tiles.get(Point2.pack(x, y));
        if (p == null)
            return false;
        if (p.block instanceof mindustry.world.blocks.distribution.Conveyor)
            return x + arc.math.geom.Geometry.d4x(p.rotation) == tx && y + arc.math.geom.Geometry.d4y(p.rotation) == ty;
        if (p.block instanceof mindustry.world.blocks.production.Drill drill) {
            for (int i = 0; i < drill.size; i++)
                for (int j = 0; j < drill.size; j++) {
                    var t = Vars.world.tile(p.x + drill.sizeOffset + i, p.y + drill.sizeOffset + j);
                    if (t != null && drill.canMine(t) && drill.getDrop(t) != desired)
                        return true;
                }
        }
        return false;
    }

    static PlanStep.State state(PlanStep step) {
        if (tiles.size == 0)
            return null;
        int offset = step.block.sizeOffset;
        for (int i = 0; i < step.block.size; i++)
            for (int j = 0; j < step.block.size; j++) {
                var p = tiles.get(Point2.pack(step.x + offset + i, step.y + offset + j));
                if (p != null)
                    return p.x == step.x && p.y == step.y && p.block == step.block && p.rotation == step.rotation
                            && Objects.equals(p.config, step.config) ? PlanStep.State.QUEUED : PlanStep.State.CONFLICT;
            }
        return null;
    }

    // Apply after transport capture so installed belt reuse cannot reopen
    // a tile that is about to be replaced. Pending belts have no spare flow.
    public static void reserve(LayoutGrid grid) {
        if (tiles.size == 0)
            return;
        for (var entry : tiles) {
            int x = Point2.x(entry.key) - grid.left, y = Point2.y(entry.key) - grid.bottom;
            if (x < 0 || y < 0 || x >= grid.width || y >= grid.height)
                continue;
            int p = x + y * grid.width;
            grid.free[p] = grid.bridgeFree[p] = grid.junction[p] = grid.destination[p] = false;
            grid.residual[p] = 0;
            grid.suffix[p] = 0;
        }
    }
}
