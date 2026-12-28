/*
 * Translate game tiles into the channel values consumed by world analysis.
 *
 * Referenced by WorldScanner.
 * Uses BlockRegistry, ScanStatistics, TileChannels.
 */
package mod.world;

import java.util.Map;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.storage.CoreBlock;
import static mod.world.BlockRegistry.*;
import static mod.world.TileChannels.*;

final class TileClassifier {
    private final BlockRegistry registry;
    private final Object team;
    private final ScanStatistics stats;

    TileClassifier(BlockRegistry registry, Object team, ScanStatistics stats) {
        this.registry = registry;
        this.team = team;
        this.stats = stats;
    }

    // Only the six active channels need writing. Reserved offsets stay zero.
    void write(Tile tile, byte[] data, int base) {
        Block block = tile.block();
        Block floor = tile.floor();
        Block overlay = tile.overlay();
        if (block == null && floor == null && overlay == null) {
            java.util.Arrays.fill(data, base, base + COUNT, (byte) 0);
            data[base + PLAYABLE] = 1;
            return;
        }
        stats.scanned++;
        mindustry.gen.Building building = tile.build;
        boolean friendly = building != null && building.team == team;
        boolean core = building != null && building.block instanceof CoreBlock;
        data[base + BUILT] = (byte) (building == null ? 0 : 1);
        data[base + FRIENDLY_CORE] = (byte) (core && friendly ? 1 : 0);
        data[base + ENEMY_CORE] = (byte) (core && !friendly ? 1 : 0);
        if (building != null) {
            if (friendly)
                stats.builtFriendly++;
            else
                stats.builtEnemy++;
            if (core) {
                Map<String, Integer> counts = friendly ? stats.friendlyCores : stats.enemyCores;
                String name = getBlockName(building.block);
                counts.put(name, counts.getOrDefault(name, 0) + 1);
            }
        }

        boolean playable = !terrainWalls.contains(getBlockName(block));
        int ore = 0, factory = 0;
        if (playable) {
            ore = registry.drops.getOrDefault(tile.drop(), 0);
            if (ore > 0)
                stats.oreCounts[ore - 1]++;
            if (building != null) {
                Integer index = registry.factoryIndexMap.get(building.block);
                if (index != null) {
                    factory = index + 1 + (friendly ? 0 : canonicalFactoryList.length);
                    (friendly ? stats.friendly : stats.enemy)[index]++;
                }
            }
        }
        data[base + PLAYABLE] = (byte) (playable ? 1 : 0);
        data[base + ORE] = (byte) ore;
        data[base + FACTORY] = (byte) factory;
    }
}
