/*
 * Serialize diagnostic values for exported planning cases.
 *
 * Referenced by TileDetection.
 * Uses ScanStatistics, AtomicFileWriter, BlockRegistry.
 */
package mod.io;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import mod.world.ScanStatistics;
import static mod.world.BlockRegistry.*;

public final class DebugJsonWriter {
    public static void write(Path path, int width, int height, ScanStatistics stats) throws IOException {
        Map<String, Integer> factories = stats.factories();
        StringBuilder dbg = new StringBuilder();
        dbg.append("{\n");
        dbg.append("  \"mapSize\": {\n    \"width\": " + width + ",\n    \"height\": " + height + "\n  },\n");
        dbg.append("  \"totalTiles\": " + (width * height) + ",\n");
        dbg.append("  \"scannedTiles\": " + stats.scanned + ",\n");
        dbg.append("  \"coreCounts\": {\n    \"friendly\": " + stats.cores(true) + ",\n    \"enemy\": "
                + stats.cores(false) + "\n  },\n");

        dbg.append("  \"oreCounts\": {\n");
        for (int i = 0; i < canonicalOreList.length; i++) {
            String k = canonicalOreList[i];
            int cnt = stats.oreCounts[i];
            dbg.append("    \"" + k + "\": " + cnt);
            if (i < canonicalOreList.length - 1)
                dbg.append(",\n");
            else
                dbg.append("\n");
        }
        dbg.append("  },\n");
        dbg.append("  \"builtCounts\": {\n");
        dbg.append("    \"friendly\": " + stats.builtFriendly + ",\n");
        dbg.append("    \"enemy\": " + stats.builtEnemy + ",\n");
        dbg.append("    \"total\": " + (stats.builtFriendly + stats.builtEnemy) + "\n");
        dbg.append("  },\n");
        // compute total friendly/enemy factories (normalized)
        int totalFriendlyFactories = 0;
        int totalEnemyFactories = 0;
        for (String f : canonicalFactoryList) {
            String fk = f + " (friendly)";
            totalFriendlyFactories += factories.getOrDefault(fk, 0);
            String ek = f + " (enemy)";
            totalEnemyFactories += factories.getOrDefault(ek, 0);
        }

        dbg.append("  \"factoryTotals\": {\n    \"friendly\": " + totalFriendlyFactories + ",\n    \"enemy\": "
                + totalEnemyFactories + "\n  },\n");

        dbg.append("  \"factoryCounts\": {\n");
        int remaining = factories.size();
        for (String suffix : new String[] { " (friendly)", " (enemy)" }) {
            for (String name : canonicalFactoryList) {
                String key = name + suffix;
                dbg.append("    \"").append(key).append("\": ").append(factories.get(key));
                dbg.append(--remaining > 0 ? ",\n" : "\n");
            }
        }
        dbg.append("  }\n");

        dbg.append("}\n");

        AtomicFileWriter.write(path, dbg.toString().getBytes(StandardCharsets.UTF_8));
    }
}
