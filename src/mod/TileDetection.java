/*
 * Start the mod and connect game lifecycle events to world scans and planning.
 *
 * Referenced by GameGUI, NativeQueue, PlacementRenderer.
 * Uses GameGUI, HeatmapGenerator, PlanningQueue.
 */
package mod;

import arc.Events;
import arc.util.Log;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import mindustry.Vars;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.game.EventType;
import mindustry.mod.Mod;
import mod.debug.TileInspector;
import mod.io.*;
import mod.ui.GameGUI;
import mod.world.*;

public class TileDetection extends Mod {
    private GameGUI gui;
    private WorldScanner scanner;
    private final LiveMap live = new LiveMap();
    private final mod.planning.PlanningQueue planning = new mod.planning.PlanningQueue();
    private final ScanScheduler scheduler = new ScanScheduler(this::capture);

    public static boolean pvp() {
        return Vars.state != null && Vars.state.rules != null && Vars.state.rules.pvp;
    }

    private boolean loaded;

    private void restart() {
        live.close();
        scheduler.stop();
        planning.reset();
        HeatmapGenerator.reset();
        scanner = loaded && !pvp() ? new WorldScanner() : null;
        if (scanner != null)
            scheduler.start();
    }

    public TileDetection() {
        Events.on(WorldLoadEvent.class, event -> {
            loaded = true;
            restart();
        });
        Events.on(EventType.StateChangeEvent.class, event -> {
            if (event.to == mindustry.core.GameState.State.menu) {
                loaded = false;
                restart();
            }
        });
        new PlanningEvents(tile -> {
            if (scanner != null)
                scanner.mark(tile);
            if (scanner != null)
                mod.planning.QueueTiles.mark(tile);
            live.mark(tile);
            changed();
        }, () -> {
            mod.planning.PlanningChanges.reset();
            changed();
        }, () -> planning.explicit(scheduler::request));
        Events.run(EventType.Trigger.update, () -> {
            if (loaded && (scanner != null) == pvp())
                restart();
            if (scanner != null) {
                boolean queueChanged = mod.planning.QueueTiles.refresh();
                live.update(queueChanged, gui);
                if (queueChanged)
                    changed();
                planning.prepare();
            }
        });
        new TileInspector();
        gui = new GameGUI();

    }

    private void changed() {
        if (scanner == null)
            return;
        HeatmapGenerator.worldChanged();
        scheduler.request();
    }

    private Runnable capture() {
        if (scanner == null || pvp() || Vars.world.width() == 0)
            return null;
        long start = System.nanoTime();
        if (mod.planning.QueueTiles.refresh()) {
            HeatmapGenerator.worldChanged();
            live.update(true, gui);
        }
        WorldSnapshot map = scanner.capture();
        int touched = scanner.touched();
        ScanStatistics stats = scanner.statistics();
        Log.info("Coach capture @ tiles in @ us", touched, (System.nanoTime() - start) / 1000);
        planning.capture(map, scanner.blocksChanged());
        return touched == 0 ? null : () -> export(map, stats);
    }

    private void export(WorldSnapshot map, ScanStatistics stats) {
        Path dir = TileFiles.directory();
        try {
            Files.createDirectories(dir);
            NpyWriter.write(dir.resolve("TileData.npy"), map);
            DebugJsonWriter.write(dir.resolve("TileData_debug.json"), map.width, map.height, stats);
        } catch (IOException | RuntimeException ex) {
            Log.err("TileDetection: export failed", ex);
        }
    }
}
