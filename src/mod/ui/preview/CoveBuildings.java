/*
 * Render conveyor cargo beneath buildings and bridge spans.
 *
 * Referenced by CovePreview.
 * Uses CoveSimulation.
 */
package mod.ui.preview;

import arc.Core;
import mindustry.Vars;
import arc.graphics.*;
import arc.graphics.g2d.*;
import mindustry.world.Block;
import mindustry.world.draw.DrawTurret;
import mindustry.world.blocks.defense.turrets.Turret;
import mindustry.graphics.Drawf;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.Drill;
import mod.ui.preview.CoveSimulation.Cell;
import static mindustry.content.Blocks.*;
import static arc.math.geom.Geometry.*;

final class CoveBuildings {
    private final CoveSimulation scene;

    CoveBuildings(CoveSimulation scene) {
        this.scene = scene;
    }

    void draw(boolean built) {
        if (built)
            drawConveyors();
        boolean status = Core.settings.getBool("blockstatus");
        for (Cell c : built ? scene.buildings : scene.terminals) {
            Block b = c.block;
            float cx = scene.px(c) + b.offset * 4, cy = scene.py(c) + b.offset * 4, s = b.size * 32;
            if (b instanceof Drill d) {
                Draw.rect(d.region, cx, cy, s, s);
                Draw.rect(d.rotatorRegion, cx, cy, d.rotatorRegion.width, d.rotatorRegion.height, c.spin);
                Draw.rect(d.topRegion, cx, cy, d.topRegion.width, d.topRegion.height);
                Draw.color(c.mineral.color);
                if (d.drawMineItem)
                    Draw.rect(d.itemRegion, cx, cy, d.itemRegion.width, d.itemRegion.height);
                Draw.reset();
            } else if (b instanceof Turret gun && gun.drawer instanceof DrawTurret drawer) {
                float angle = c.dir * 90 - 90, offset = gun.elevation * 4;
                TextureRegion head = drawer.preview;
                Draw.rect(drawer.base, cx, cy, s, s);
                Drawf.shadow(head, cx - offset, cy - offset, head.width, head.height, angle);
                Draw.rect(head, cx, cy, head.width, head.height, angle);
                if (drawer.top.found())
                    Draw.rect(drawer.top, cx, cy, drawer.top.width, drawer.top.height, angle);
            } else
                Draw.rect(b.fullIcon, cx, cy, s, s);
            if (status && (c.turret() || b instanceof Drill || b == graphitePress)) {
                float tx = cx + s / 2 - 9, ty = cy - s / 2 + 9;
                Draw.color(Color.darkGray);
                Fill.square(tx, ty, 7, 45);
                Draw.color(c.turret() ? (!built || c.stock == 0 ? Color.scarlet : Color.orange)
                        : b == graphitePress && (!built || c.stock < 2) ? Color.scarlet : Color.lime);
                Fill.square(tx, ty, 4.5f, 45);
                Draw.reset();
            }
        }
        if (built)
            drawBridges();
    }

    private void drawConveyors() {
        for (Cell c : scene.conveyors) {
            Conveyor belt = (Conveyor) c.block;
            int index = c.count == 3 ? 0 : (int) (scene.ticks * belt.speed * 8) % 4;
            Draw.rect(belt.regions[c.blend][index], scene.px(c), scene.py(c), 32 * c.sx, 32 * c.sy, c.dir * 90);
        }
        for (Cell c : scene.conveyors) {
            for (int i = 0; i < c.count; i++) {
                float p = (c.distance[i] - .5f) * 32;
                int dir = c.dir;
                float side = c.lateral[i] * 16f, size = 5f * 32 / mindustry.Vars.tilesize;
                Draw.rect(c.cargo[i].fullIcon, scene.px(c) + p * d4x(dir) - side * d4y(dir),
                        scene.py(c) + p * d4y(dir) + side * d4x(dir), size, size);
            }
        }
    }

    private void drawBridges() {
        float opacity = Core.settings.getInt("bridgeopacity", 100) / 100f;
        for (Cell c : scene.bridges) {
            ItemBridge b = (ItemBridge) c.block;
            Draw.color(Color.white, opacity);
            for (int i = 1; i < c.span(); i++)
                Draw.rect(b.bridgeRegion, scene.px(c) + i * 32 * d4x(c.dir), scene.py(c) + i * 32 * d4y(c.dir), 32, 32,
                        c.dir * 90);
            Draw.rect(b.endRegion, scene.px(c), scene.py(c), 32, 32, c.dir * 90 + 180);
            Draw.rect(b.endRegion, scene.px(c.link), scene.py(c.link), 32, 32, c.dir * 90);
            Draw.reset();
        }
    }

}
