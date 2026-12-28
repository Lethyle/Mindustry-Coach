/*
 * Collect measurements about the world scan pipeline.
 *
 * Referenced by WorldScanner, DebugJsonWriter, TileClassifier.
 * Uses BlockRegistry.
 */
package mod.world;

import java.util.HashMap;
import java.util.Map;
import static mod.world.BlockRegistry.*;

public final class ScanStatistics {
    public final int[] oreCounts = new int[canonicalOreList.length];
    final int[] friendly = new int[canonicalFactoryList.length];
    final int[] enemy = new int[canonicalFactoryList.length];
    final Map<String, Integer> friendlyCores = new HashMap<>();
    final Map<String, Integer> enemyCores = new HashMap<>();
    public int builtFriendly, builtEnemy, scanned;

    public int cores(boolean own) {
        int count = 0;
        for (Map.Entry<String, Integer> entry : (own ? friendlyCores : enemyCores).entrySet()) {
            int side = coreSizeMap.getOrDefault(entry.getKey(), 1);
            count += entry.getValue() / (side * side);
        }
        return count;
    }

    public Map<String, Integer> factories() {
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < canonicalFactoryList.length; i++) {
            String name = canonicalFactoryList[i];
            int side = hardcodedFactorySizes.getOrDefault(name, 1);
            float area = side * side;
            counts.put(name + " (friendly)", Math.round(friendly[i] / area));
            counts.put(name + " (enemy)", Math.round(enemy[i] / area));
        }
        return counts;
    }
}
