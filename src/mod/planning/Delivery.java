/*
 * Describe a selected delivery target and its permitted approach geometry.
 *
 * Referenced by ConveyorEdit, MiningLayout, GameGUI.
 * Uses LayoutGrid, TransportNetwork.
 */
package mod.planning;

import arc.math.geom.Geometry;
import mindustry.Vars;
import mindustry.gen.Building;
import mindustry.type.Item;
import mindustry.world.Block;
import mindustry.world.Build;
import mindustry.world.blocks.storage.StorageBlock;
import mod.planning.layout.LayoutGrid;
import java.util.Arrays;

/**
 * Immutable selection. A specific port reserves the last belt outside the
 * footprint.
 */
public final class Delivery {
    public final Building building;
    public final boolean inlet;

    public static Delivery inlet(int x, int y, int rotation) {
        return new Delivery(null, x, y, rotation, true);
    }

    public final int x, y, rotation, left, bottom, size;

    public Delivery(Building b, int x, int y, int rotation) {
        this(b, x, y, rotation, false);
    }

    private Delivery(Building b, int x, int y, int rotation, boolean inlet) {
        this.inlet = inlet;
        building = b;
        this.x = x;
        this.y = y;
        this.rotation = rotation;
        size = b == null ? 1 : b.block.size;
        left = b == null ? x : b.tileX() + b.block.sizeOffset;
        bottom = b == null ? y : b.tileY() + b.block.sizeOffset;
    }

    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof Delivery other))
            return false;
        return inlet == other.inlet && building == other.building && left == other.left && bottom == other.bottom
                && size == other.size && rotation == other.rotation && (rotation < 0 || x == other.x && y == other.y);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(inlet, System.identityHashCode(building), left, bottom, size, rotation,
                rotation < 0 ? 0 : x, rotation < 0 ? 0 : y);
    }

    private boolean protectOutputs() {
        return building != null && !(building.block instanceof mindustry.world.blocks.storage.CoreBlock);
    }

    public int tx() {
        return x + Geometry.d4x(rotation);
    }

    public int ty() {
        return y + Geometry.d4y(rotation);
    }

    public boolean inside(int u, int v) {
        return u >= left && v >= bottom && u < left + size && v < bottom + size;
    }

    public static boolean accepts(Block block, Item item) {
        return block instanceof StorageBlock || block.consumesItem(item)
                || block instanceof mindustry.world.blocks.defense.turrets.ItemTurret turret
                        && turret.ammoTypes.containsKey(item);
    }

    public boolean valid(Item item, Block belt) {
        if (building != null) {
            if (Vars.world.build(left, bottom) != building || building.team != Vars.player.team())
                return false;
            if (rotation < 0)
                return true;
            if (!inside(tx(), ty()))
                return false;
        } else if (Vars.world.tile(tx(), ty()) == null || Vars.world.build(tx(), ty()) != null)
            return false;
        for (int d = 0; d < 4; d++) {
            var other = Vars.world.build(x + Geometry.d4x(d), y + Geometry.d4y(d));
            if (other != null && other != building && mod.planning.layout.TransportNetwork.emits(other, x, y, item))
                return false;
        }
        return Vars.world.tile(x, y) != null && Vars.world.build(x, y) == null
                && Build.validPlace(belt, Vars.player.team(), x, y, rotation);
    }

    public void mark(boolean[] goals, byte[] blocked, int width) {
        Arrays.fill(goals, false);
        if (rotation >= 0) {
            goals[y * width + x] = true;
            blocked[y * width + x] = 1;
            if (building == null)
                blocked[ty() * width + tx()] = 1;
        } else {
            for (int j = bottom; j < bottom + size; j++)
                Arrays.fill(goals, j * width + left, j * width + left + size, true);
        }
    }

    public void restrict(LayoutGrid g) {
        Arrays.fill(g.connected, false);
        Arrays.fill(g.residual, 0);
        g.hasResidual = false;
        for (int p = 0; p < g.size; p++) {
            if (rotation >= 0 && building != null && inside(g.x(p), g.y(p)))
                g.footprint.set(p);
            if (g.installedPath[p] || g.destination[p])
                g.free[p] = g.bridgeFree[p] = false;
            if (!protectOutputs())
                continue;
            for (int d : new int[] { 1, -1, g.width, -g.width }) {
                if (!inside(g.x(p + d), g.y(p + d)))
                    continue;
                // Keep side-loading belts and bridge receivers away from factory outputs.
                g.bridgeFree[p] = false;
                if (rotation >= 0)
                    g.free[p] = false;
                else if (g.junction[p])
                    g.free[p] = false;
                else
                    g.requiredTarget[p] = p + d;
            }
        }
        g.candidates.removeIf(p -> !g.clear(p));
    }

    public boolean finish(java.util.List<int[]> links) {
        int count = 0;
        for (int[] a : links) {
            if (a[4] != 0) {
                if (rotation < 0 ? !inside(a[2], a[3]) : a[2] != x || a[3] != y)
                    return false;
                count++;
            }
            if (protectOutputs() && (inside(a[0] + 1, a[1]) || inside(a[0] - 1, a[1]) || inside(a[0], a[1] + 1)
                    || inside(a[0], a[1] - 1)) && (a[5] != 0 || !inside(a[2], a[3])))
                return false;
        }
        if (count == 0)
            return false;
        if (rotation >= 0) {
            for (int[] a : links)
                if (a[4] != 0)
                    a[4] = 0;
            links.add(new int[] { x, y, tx(), ty(), 1, 0 });
        }
        return true;
    }
}
