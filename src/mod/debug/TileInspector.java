/*
 * Expose selected tile information for development and debugging.
 *
 * Referenced by TileDetection.
 * Uses AtomicFileWriter, TileDetection, TileRequestReader.
 */
package mod.debug;

import arc.Events;
import arc.util.Log;
import arc.util.serialization.Json;
import arc.util.serialization.JsonWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import mindustry.Vars;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.storage.CoreBlock;
import mod.io.AtomicFileWriter;

/**
 * Tile inspector used during mod development.
 *
 * Listens for world load events and file changes in the mod directory. When a
 * TileCheck request file is present (either `TileCheckRequest.json` or
 * `TileCheck.txt`) it reads coordinate requests, inspects the corresponding
 * `mindustry.world.Tile` objects from the currently loaded world, and writes a
 * `TileChecks.json` result file next to the mod JAR.
 *
 * Output is produced using Arc's `Json` serializer with strict JSON output and
 * without prototype metadata so tools can parse the result.
 */
public class TileInspector {

    private static class TileInfo {
        // Basic
        public int x;
        public int y;
        public String block;
        public String floor;
        public String overlay;

        // Drops
        public String blockItemDrop;
        public String floorItemDrop;

        // Tile state
        public boolean solid;
        public boolean passable;

        // Building data
        public boolean hasBuilding;
        public String buildingBlock;
        public float buildingHealth;

        public String team;

        public boolean isCore;

        public Integer rotation;

        public String note;
    }

    /**
     * Detects the build orientation for a tile using `tile.build.rotation`. Returns
     * null when the tile or its building is absent.
     */
    public static Integer detectOrientation(Tile tile) {
        if (tile == null || tile.build == null)
            return null;
        return tile.build.rotation;
    }

    public TileInspector() {
        Events.on(WorldLoadEvent.class, e -> performTileCheck());
        Log.info("CheckTiles: initialized (listening for world loads)");

        TileRequestWatcher.start(this::performTileCheck);
    }

    private void performTileCheck() {
        if (mod.TileDetection.pvp())
            return;
        if (Vars.world == null || Vars.world.width() == 0) {
            Log.info("CheckTiles: world not loaded, skipping");
            return;
        }

        Path dir = Paths.get(Vars.modDirectory.path());
        List<int[]> requestedCoordinates = TileRequestReader.read(dir);
        if (requestedCoordinates.isEmpty())
            return;

        List<TileInfo> out = new ArrayList<>(requestedCoordinates.size());
        for (int[] c : requestedCoordinates) {
            int x = c[0], y = c[1];
            TileInfo info = new TileInfo();
            info.x = x;
            info.y = y;

            if (x < 0 || y < 0 || x >= Vars.world.width() || y >= Vars.world.height()) {
                info.note = "out-of-bounds";
                out.add(info);
                continue;
            }

            Tile tile = Vars.world.tile(x, y);
            if (tile == null) {
                info.note = "no tile";
                out.add(info);
                continue;
            }

            Block block = tile.block();
            Block floorBlock = tile.floor();
            Block overlayBlock = tile.overlay();

            info.block = (block == null) ? "air" : block.name;
            info.floor = (floorBlock == null) ? null : floorBlock.name;
            info.overlay = (overlayBlock == null) ? null : overlayBlock.name;

            if (block != null && block.itemDrop != null)
                info.blockItemDrop = block.itemDrop.name;
            if (floorBlock != null && floorBlock.itemDrop != null)
                info.floorItemDrop = floorBlock.itemDrop.name;

            info.solid = tile.solid();
            info.passable = !info.solid;

            if (tile.build != null) {
                info.hasBuilding = true;
                info.buildingBlock = (tile.build.block != null) ? tile.build.block.name : info.block;
                info.buildingHealth = tile.build.health;
                info.team = (tile.build.team != null) ? tile.build.team.name : null;
                info.rotation = tile.build.rotation;
            } else {
                info.hasBuilding = false;
                info.team = null;
                info.rotation = null;
            }

            info.isCore = (block instanceof CoreBlock);

            out.add(info);
        }

        Json serializer = new Json();
        serializer.setOutputType(JsonWriter.OutputType.json);
        serializer.setUsePrototypes(false);
        serializer.setTypeName(null);
        String serialized = serializer.prettyPrint(out);

        try {
            AtomicFileWriter.write(dir.resolve("TileChecks.json"), serialized.getBytes(StandardCharsets.UTF_8));
            Log.info("CheckTiles: wrote TileChecks.json to " + dir.toString());
        } catch (IOException ioe) {
            Log.err("CheckTiles: failed to write TileChecks.json: " + ioe);
        }
    }

}
