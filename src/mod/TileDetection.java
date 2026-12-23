package mod;

import arc.Events;
import arc.util.Log;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import mindustry.Vars;
import mindustry.game.EventType.StateChangeEvent;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.game.EventType;
import mindustry.mod.Mod;
import mod.debug.TileInspector;
import mod.io.*;
import mod.ui.GameGUI;
import mod.world.*;

/** Mindustry entry point and scan pipeline. */
public class TileDetection extends Mod {
    private WorldScanner scanner;
    private final mod.planning.PlanningQueue planning = new mod.planning.PlanningQueue();
    private final ScanScheduler scheduler = new ScanScheduler(this::capture);

    public TileDetection() {
        Events.on(WorldLoadEvent.class, event -> {
            planning.reset();
            HeatmapGenerator.reset();
            scanner = new WorldScanner();
            scheduler.start();
        });
        Events.on(EventType.StateChangeEvent.class, event -> {
            if (event.to == mindustry.core.GameState.State.menu) {
                scheduler.stop();
                planning.reset();
                scanner = null;
                HeatmapGenerator.reset();
            }
        });
        new PlanningEvents(tile -> {
            if (scanner != null)
                scanner.mark(tile);
            changed();
        }, this::changed, () -> {
            if (scanner != null)
                scanner.invalidate();
            changed();
        });
        new TileInspector();
        new GameGUI();
    }

    private void changed() {
        if (scanner == null)
            return;
        HeatmapGenerator.worldChanged();
        scheduler.request();
    }

    private Runnable capture() {
        if (scanner == null || Vars.world.width() == 0)
            return null;
        long start = System.nanoTime();
        WorldSnapshot map = scanner.capture();
        int touched = scanner.touched();
        ScanStatistics stats = scanner.statistics();
        Log.info("Coach capture @ tiles in @ us", touched, (System.nanoTime() - start) / 1000);
        planning.request(map);
        return touched == 0 ? null : () -> export(map, stats);
    }

    private void export(WorldSnapshot map, ScanStatistics stats) {
        Path dir = Paths.get(Vars.modDirectory.path());
        try {
            Files.createDirectories(dir);
            NpyWriter.write(dir.resolve("TileData.npy"), map);
            DebugJsonWriter.write(dir.resolve("TileData_debug.json"), map.width, map.height, stats);
        } catch (IOException | RuntimeException ex) {
            Log.err("TileDetection: export failed", ex);
        }
    }
}
