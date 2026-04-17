package mod;

import arc.Core;
import arc.Events;
import arc.util.Log;
import arc.util.serialization.Json;
import mindustry.Vars;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.mod.Mod;
import mindustry.world.Block;
import mindustry.world.Tile;
import arc.util.serialization.JsonWriter;

import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.WatchKey;
import java.nio.file.WatchEvent;
import java.nio.file.WatchService;
import java.nio.file.StandardWatchEventKinds;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tile inspector for mod development.
 * Reads TileCheckRequest.json or TileCheck.txt next to the mod JAR and writes TileChecks.json
 * Uses Arc Json serializer and direct API access (no reflection).
 */
public class CheckTiles extends Mod {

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

        public String note;
    }

    public CheckTiles(){
        Events.on(WorldLoadEvent.class, e -> {
            try { runCheck(); } catch (Exception t) { Log.err("CheckTiles failed: " + t); }
        });
        Log.info("CheckTiles: initialized (listening for world loads)");

        // watch for changes to TileCheck files and trigger a check when modified
        try {
            final Path dir = Paths.get(Vars.modDirectory.path());
            final WatchService watcher = dir.getFileSystem().newWatchService();
            dir.register(watcher, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY, StandardWatchEventKinds.ENTRY_DELETE);
            Thread t = new Thread(() -> {
                try {
                    while (true) {
                        WatchKey key = watcher.take();
                        for (WatchEvent<?> ev : key.pollEvents()) {
                            Object ctx = ev.context();
                            if (!(ctx instanceof Path)) continue;
                            Path changed = (Path) ctx;
                            String name = changed.toString();
                            if ("TileCheck.txt".equalsIgnoreCase(name) || "TileCheckRequest.json".equalsIgnoreCase(name)) {
                                Core.app.post(() -> {
                                    if (Vars.world != null && Vars.world.width() > 0) runCheck();
                                });
                            }
                        }
                        boolean valid = key.reset();
                        if (!valid) break;
                    }
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            }, "CheckTiles-Watcher");
            t.setDaemon(true);
            t.start();
        } catch (IOException ioe) {
            Log.err("CheckTiles: failed to start watcher: " + ioe);
        }
    }

    private void runCheck() {
        if (Vars.world == null || Vars.world.width() == 0) { Log.info("CheckTiles: world not loaded, skipping"); return; }

        Path dir = Paths.get(Vars.modDirectory.path());
        Path reqJson = dir.resolve("TileCheckRequest.json");
        Path reqTxt = dir.resolve("TileCheck.txt");
        if (!Files.exists(reqJson) && !Files.exists(reqTxt)) return;

        List<int[]> coords = new ArrayList<>();
        if (Files.exists(reqJson)) {
            String content = null;
            try {
                content = new String(Files.readAllBytes(reqJson), StandardCharsets.UTF_8);
            } catch (IOException ioe) {
                Log.err("CheckTiles: failed to read TileCheckRequest.json: " + ioe);
            }
            if (content != null) {
                String trimmed = content.trim();
                Pattern obj = Pattern.compile("\\{[^}]*\\\"x\\\"\\s*:\\s*(-?\\d+)\\s*,[^}]*\\\"y\\\"\\s*:\\s*(-?\\d+)[^}]*\\}", Pattern.CASE_INSENSITIVE);
                Pattern arr = Pattern.compile("\\[\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*\\]");

                if (trimmed.startsWith("[[") || trimmed.contains("],[")) {
                    Matcher m = arr.matcher(content);
                    while (m.find()) {
                        coords.add(new int[]{ Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) });
                    }
                } else if (trimmed.startsWith("[{") || trimmed.contains("\"x\"")) {
                    Matcher m = obj.matcher(content);
                    while (m.find()) {
                        coords.add(new int[]{ Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) });
                    }
                } else if (trimmed.matches("^\\[\\s*-?\\d+\\s*,\\s*-?\\d+\\s*\\]$")) {
                    Matcher m = arr.matcher(content);
                    if (m.find()) {
                        coords.add(new int[]{ Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) });
                    }
                } else {
                    Matcher m = arr.matcher(content);
                    while (m.find()) {
                        coords.add(new int[]{ Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) });
                    }
                }
            }
        }

        if (Files.exists(reqTxt)) {
            List<String> lines = null;
            try {
                lines = Files.readAllLines(reqTxt, StandardCharsets.UTF_8);
            } catch (IOException ioe) {
                Log.err("CheckTiles: failed to read TileCheck.txt: " + ioe);
            }
            if (lines != null) {
                Pattern pairLine = Pattern.compile("^\\s*\\[?\\s*(-?\\d+)\\s*[, ]\\s*(-?\\d+)\\s*\\]?\\s*$");
                for (String line : lines) {
                    if (line == null) continue;
                    String s = line.trim();
                    if (s.isEmpty()) continue;
                    Matcher m = pairLine.matcher(s);
                    if (m.matches()) {
                        coords.add(new int[]{ Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) });
                    }
                }
            }
        }

        if (coords.isEmpty()) return;

        List<TileInfo> out = new ArrayList<>(coords.size());
        for (int[] c : coords) {
            int x = c[0], y = c[1];
            TileInfo info = new TileInfo();
            info.x = x; info.y = y;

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


            // cache block/floor/overlay (trust the API)
            Block blk = tile.block();
            Block fl = tile.floor();
            Block overlay = tile.overlay();

            info.block = (blk == null) ? "air" : blk.name;
            info.floor = (fl == null) ? null : fl.name;
            info.overlay = (overlay == null) ? null : overlay.name;

            if (blk != null && blk.itemDrop != null) info.blockItemDrop = blk.itemDrop.name;
            if (fl != null && fl.itemDrop != null) info.floorItemDrop = fl.itemDrop.name;

            // tile state
            info.solid = tile.solid();
            info.passable = !info.solid;

            // building data and team
            if (tile.build != null) {
                info.hasBuilding = true;
                info.buildingBlock = (tile.build.block != null) ? tile.build.block.name : info.block;
                info.buildingHealth = tile.build.health;
                info.team = (tile.build.team != null) ? tile.build.team.name : null;
            } else {
                info.hasBuilding = false;
                info.team = null;
            }

            out.add(info);
        }

        // write TileChecks.json using Arc Json serializer
        Path outPath = dir.resolve("TileChecks.json");
        Path tmp = dir.resolve("TileChecks.json.tmp");
        Json json = new Json();
        // strict JSON output and no prototype/class metadata
        json.setOutputType(JsonWriter.OutputType.json);
        json.setUsePrototypes(false);
        try { json.setTypeName(null); } catch (Exception ignored) { /* some Json versions may not support setTypeName */ }
        String serialized = json.prettyPrint(out);
        try {
            Files.write(tmp, serialized.getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, outPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException ex) {
                Files.move(tmp, outPath, StandardCopyOption.REPLACE_EXISTING);
            }
            Log.info("CheckTiles: wrote TileChecks.json to " + dir.toString());
        } catch (IOException ioe) {
            Log.err("CheckTiles: failed to write TileChecks.json: " + ioe);
        }
    }

}
