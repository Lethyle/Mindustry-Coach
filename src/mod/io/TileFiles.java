/*
 * Keep tile snapshots, inspection files and exported cases together under the active game profile.
 *
 * Referenced by TileDetection, HeatmapGenerator, TileInspector, TileRequestWatcher and PlanningCase.
 * Uses Mindustry's Vars.modDirectory.
 */
package mod.io;

import java.nio.file.Path;
import mindustry.Vars;

public final class TileFiles {
    private TileFiles() {
    }

    public static Path directory() {
        return Vars.modDirectory.file().toPath().resolve("MindustryCoach");
    }
}
