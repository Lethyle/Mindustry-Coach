/*
 * Check press ownership on isolation tiles and real crossings.
 *
 * Referenced by the headless integration suite.
 * Uses ConveyorEdit and the live tile lookup.
 */
package mod.mining;

import static org.junit.jupiter.api.Assertions.*;
import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;
import arc.math.geom.Point2;
import arc.math.geom.Geometry;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JunctionEditTest extends mod.GameWorld {
    @ParameterizedTest
    @ValueSource(ints = { 0, 1, 2, 3 })
    void protectsPerpendicularTraffic(int dir) {
        int dx = Geometry.d4x(dir), dy = Geometry.d4y(dir);
        var layout = HistoryLayout.at(0);
        layout.input.belt = (mindustry.world.blocks.distribution.Conveyor) conveyor;
        layout.input.beltRate = 5;
        layout.input.unitRate = 1;
        for (int i = -4; i < 4; i++)
            layout.links.add(new int[] { 12 + i * dx, 12 + i * dy, 12 + (i + 1) * dx, 12 + (i + 1) * dy, i == 3 ? 1 : 0,
                    i == 0 ? 2 : 0 });
        layout.input.destination[12 + 4 * dx + 40 * (12 + 4 * dy)] = true;
        var link = layout.editTopology().edges.get(Point2.pack(12, 12));
        assertNotNull(link);
        var edit = new ConveyorEdit(layout, link, false, false, null, java.util.List.of());
        assertTrue(JunctionEdit.isolation(edit, link));
        assertEquals(2, layout.links.get(4)[5], "Press must leave the published junction intact");
        world.tile(12 + dy, 12 - dx).setBlock(conveyor, player.team(), (dir + 1) % 4);
        world.tile(12 - dy, 12 + dx).setBlock(conveyor, player.team(), (dir + 1) % 4);
        assertFalse(JunctionEdit.isolation(edit, link), "A crossing must not be removable");
    }
}
