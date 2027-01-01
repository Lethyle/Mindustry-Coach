/*
 * Reuse ore detection and destination distances across equivalent map inputs.
 *
 * Referenced by MiningSearch and MiningPlanner.
 * Uses WorldSnapshot, OreVeinDetector and DestinationField.
 */
package mod.mining;

import java.util.*;
import mod.planning.layout.DestinationField;
import mod.world.WorldSnapshot;
import static mod.world.TileChannels.*;

final class MiningTerrain {
    // One immutable analysis for the current world. Never retain the scanner
    // buffer.
    private static volatile MiningTerrain last;
    final int width;
    final byte[] ore, blocked;
    final boolean[] cores;
    final DestinationField destinations;
    final List<OreVein> veins;

    static void clear() {
        last = null;
    }

    static MiningTerrain read(WorldSnapshot map) {
        var terrain = new MiningTerrain(map, last);
        last = terrain;
        return terrain;
    }

    private MiningTerrain(WorldSnapshot map, MiningTerrain previous) {
        int w = width = map.width, h = map.height;
        ore = new byte[w * h];
        blocked = new byte[w * h];
        cores = new boolean[w * h];
        boolean hasCore = false;
        for (int y = 0; y < h; y++) {
            // Snapshot rows start at the top. World y increases from the bottom.
            int b = map.offset + (h - 1 - y) * w * map.channels;
            for (int x = 0; x < w; x++, b += map.channels) {
                int p = y * w + x;
                if (map.bytes[b + FRIENDLY_CORE] != 0) {
                    hasCore = true;
                    cores[p] = true;
                }
                if (map.bytes[b + BUILT] != 0 || map.bytes[b + PLAYABLE] == 0)
                    blocked[p] = 1;
                ore[p] = map.bytes[b + ORE];
            }
        }

        // The two stages depend on different channels. A wall can change
        // access without changing a single deposit, and vice versa.
        boolean sameShape = previous != null && previous.width == w && previous.ore.length == ore.length;
        veins = sameShape && Arrays.equals(previous.ore, ore) ? previous.veins
                : Collections.unmodifiableList(OreVeinDetector.detect(w, h, ore));
        destinations = !hasCore ? null
                : sameShape && Arrays.equals(previous.cores, cores) && Arrays.equals(previous.blocked, blocked)
                        ? previous.destinations
                        : new DestinationField(w, cores, blocked);
    }
}
