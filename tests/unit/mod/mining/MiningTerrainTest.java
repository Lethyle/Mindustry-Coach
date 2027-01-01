/*
 * Check independent reuse of ore groups and access distances.
 *
 * Referenced by the unit suite.
 * Uses MiningTerrain and WorldSnapshot.
 */
package mod.mining;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static mod.world.TileChannels.*;
import mod.world.WorldSnapshot;

class MiningTerrainTest {
    @Test
    void scannerCanReuseItsBuffer() {
        byte[] bytes = new byte[COUNT * 16];
        for (int i = 0; i < 16; i++)
            bytes[i * COUNT + PLAYABLE] = 1;
        bytes[FRIENDLY_CORE] = 1;
        bytes[COUNT + ORE] = 1;
        var map = new WorldSnapshot(4, 4, COUNT, bytes, 0);
        var a = MiningTerrain.read(map);
        bytes[3 * COUNT + BUILT] = 1;
        var b = MiningTerrain.read(map);
        assertSame(a.veins, b.veins);
        assertNotSame(a.destinations, b.destinations);
        bytes[COUNT + ORE] = 0;
        var c = MiningTerrain.read(map);
        assertSame(b.destinations, c.destinations);
        assertTrue(c.veins.isEmpty());
        assertEquals(1, b.veins.size());
        var d = MiningTerrain.read(new WorldSnapshot(2, 8, COUNT, bytes, 0));
        assertNotSame(c.destinations, d.destinations);
        MiningTerrain.clear();
    }
}
