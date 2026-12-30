/*
 * Exercise cold starts, saturation and resets without an open settings dialog.
 *
 * Referenced by the headless integration suite.
 * Uses PreviewFlow and Mindustry content definitions.
 */
package mod.mining;

import arc.struct.Seq;
import mindustry.content.*;
import mindustry.world.Block;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PreviewFlowTest extends mod.GameWorld {
    private PreviewFlow.Node node(Block block, int x) {
        var n = new PreviewFlow.Node();
        n.block = block;
        n.x = x;
        n.y = 5;
        return n;
    }

    @Test
    void feederStartsEmptyAndRefillsWithoutTouchingTheWorld() {
        var drill = node(Blocks.mechanicalDrill, 5);
        drill.oreCount = 4;
        drill.mineral = Items.copper;
        var belt = node(Blocks.conveyor, 7);
        belt.feeder = true;
        var turret = node(Blocks.duo, 8);
        var scene = new PreviewFlow(Seq.with(drill, belt, turret));
        for (int cycle = 0; cycle < 2; cycle++) {
            scene.warmup(Integer.MAX_VALUE);
            assertEquals(0, turret.stock);
            assertEquals(0, belt.count);
            scene.advance(600);
            assertTrue(turret.stock > 0);
            scene.advance(6000);
            assertEquals(((ItemTurret) turret.block).maxAmmo, turret.stock);
            assertNull(mindustry.Vars.world.build(8, 5));
            scene.reset();
        }
    }
}
