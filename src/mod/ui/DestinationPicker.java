/*
 * Convert pointer coordinates into an exact belt tile or a snapped receiving face.
 *
 * Referenced by GameGUI.
 * Uses Delivery, Mindustry world tiles.
 */
package mod.ui;

import arc.Core;
import mindustry.Vars;

final class DestinationPicker {
    static mod.planning.Delivery at(int x, int y, boolean snap, int rotation) {
        var pt = Core.input.mouseWorld(x, y);
        var tile = Vars.world.tileWorld(pt.x, pt.y);
        if (tile == null)
            return null;
        // Segment and waypoint drags need the exact tile, even over a building.
        // Only destination gestures may project the pointer onto a receiving face.
        if (!snap)
            return new mod.planning.Delivery(null, tile.x, tile.y, 0);
        var b = tile.build;
        int u = tile.x, v = tile.y, dir = rotation;
        if (b != null) {
            float dx = (pt.x - b.x) / Vars.tilesize, dy = (pt.y - b.y) / Vars.tilesize;
            // A centre hit leaves the approach open. Near an edge, reserve the belt
            // outside that face and point it back into the building.
            float radius = Math.max(Math.abs(dx), Math.abs(dy));
            if (radius < Math.min(.5f, b.block.size * .2f))
                dir = -1;
            else if (Math.abs(dx) >= Math.abs(dy)) {
                dir = dx > 0 ? 2 : 0;
                u = b.tileX() + b.block.sizeOffset + (dx > 0 ? b.block.size : -1);
            } else {
                dir = dy > 0 ? 3 : 1;
                v = b.tileY() + b.block.sizeOffset + (dy > 0 ? b.block.size : -1);
            }
        }
        if (b == null && dir >= 0) {
            var receiver = Vars.world.build(u + arc.math.geom.Geometry.d4x(dir), v + arc.math.geom.Geometry.d4y(dir));
            if (receiver instanceof mindustry.world.blocks.storage.StorageBlock.StorageBuild
                    || receiver != null && receiver.block instanceof mindustry.world.blocks.production.GenericCrafter)
                b = receiver;
        }
        return new mod.planning.Delivery(b, u, v, dir);
    }
}
