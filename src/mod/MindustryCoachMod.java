package mod;

import arc.Events;
import arc.files.Fi;
import arc.util.Log;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.content.Items;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.mod.Mod;
import mindustry.world.Tile;
import mindustry.world.Block;
import mindustry.game.EventType;
import mindustry.core.GameState;


import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Timer;
import java.util.TimerTask;

/**
 * Port of the original MindustryCoach JS mod to Java.
 * This class preserves detection heuristics, ordering and output structure.
 */
public class MindustryCoachMod extends Mod {

    private volatile boolean legendWritten = false;
    private volatile boolean scanRunning = false;
    private Timer timerRef = null;

    // canonical lists as required
    private final String[] canonicalOreList = {"copper","lead","coal","sand-floor","scrap","titanium","thorium"};
    private final String[] canonicalFactoryList = {"graphite-press","multi-press","silicon-smelter","silicon-crucible","kiln","plastanium-compressor","phase-weaver","surge-smelter","cryofluid-mixer","pyratite-mixer","blast-mixer","melter","separator","disassembler","spore-press","pulverizer","coal-centrifuge"};

    // explicit terrain walls (includes large- variants when checking)
    private final String[] terrainWallsBase = new String[]{
            "stone-wall","spore-wall","dirt-wall","dacite-wall","ice-wall","snow-wall","dune-wall","regolith-wall","yellow-stone-wall","rhyolite-wall","carbon-wall","ferric-stone-wall","beryllic-stone-wall","arkyic-wall","crystalline-stone-wall","red-ice-wall","red-stone-wall","red-diamond-wall","sand-wall","salt-wall","shrubs","shale-wall","dark-metal","metal-wall-1","metal-wall-2","metal-wall-3","colored-wall","spore-pine","snow-pine","pine","white-tree","white-tree-dead","crystal-cluster","vibrant-crystal-cluster","large-crystal-cluster","crystal-blocks","crystal-orbs"
    };
    private final List<String> terrainWalls = new ArrayList<>();

    public MindustryCoachMod(){
        // seed terrainWalls with both normal and large- variants
        for (String s : terrainWallsBase) {
            terrainWalls.add(s);
            terrainWalls.add("large-" + s);
        }

        // write legend once at startup (silently swallow failures as original)
        try { writeLegendOnce(); } catch (Throwable t) { try { Log.err(t); } catch (Throwable ignored){ } }

        // Register world events
        Events.on(WorldLoadEvent.class, e -> {
            try { runInitialAndSchedule(); } catch (Throwable t) { try { Log.err(t); } catch (Throwable ignored){ } }
        });

        Events.on(EventType.StateChangeEvent.class, e -> {
            if(e.to == GameState.State.menu){
                try {
                    cancelPeriodic("world unload");
                } catch (Throwable t) {
                    try { Log.err(t); } catch (Throwable ignored){ }
                }
            }
        });

    }

    // --- Safe write logic (attempt temp write -> atomic move -> fallback) ---
    private boolean safeWrite(String relPath, String content) {
        final String tmpName = relPath + ".tmp";
        try {
            // first attempt: use arc.files API to write temp
            try {
                Fi tmp = Vars.modDirectory.child(tmpName);
                tmp.writeString(content, false);
            } catch (Throwable ignored) { }

            // try atomic move via NIO
            try {
                Path tmpP = Paths.get(Vars.modDirectory.path(), tmpName);
                Path tgtP = Paths.get(Vars.modDirectory.path(), relPath);
                try {
                    Files.move(tmpP, tgtP, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (Throwable mv) {
                    // try non-atomic replace
                    Files.move(tmpP, tgtP, StandardCopyOption.REPLACE_EXISTING);
                }
                return true;
            } catch (Throwable jnie) { /* fall through to overwrite fallback */ }

            // fallback: write target directly using arc.files
            try {
                Fi tgt = Vars.modDirectory.child(relPath);
                tgt.writeString(content, false);
                try { Vars.modDirectory.child(tmpName).delete(); } catch (Throwable ignored){ }
                return true;
            } catch (Throwable e3) { try { Log.err("safeWrite fallback failed (engine write): " + e3); } catch (Throwable ignored){ } }

        } catch (Throwable outer) { try { Log.err("safeWrite outer error: " + outer); } catch (Throwable ignored){ } }

        // last-resort: Java NIO write
        try {
            Path p = Paths.get(Vars.modDirectory.path(), relPath);
            Path parent = p.getParent();
            if (parent != null && !Files.exists(parent)) Files.createDirectories(parent);
            Files.write(p, content.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            return true;
        } catch (Throwable eFinal) {
            try { Log.err("safeWrite failed for " + relPath + ": " + eFinal); } catch (Throwable ignored){ }
            return false;
        }
    }

    // --- Legend writer run once at startup ---
    private void writeLegendOnce() {
        if (legendWritten) return;
        try {
            // Ore indices: '0 = none', then canonical ores in order
            List<String> oreIndexKeys = new ArrayList<>();
            oreIndexKeys.add("none");
            for (String o : canonicalOreList) oreIndexKeys.add(o);
            List<String> oreIndices = new ArrayList<>();
            for (int i = 0; i < oreIndexKeys.size(); i++) {
                String k = oreIndexKeys.get(i);
                oreIndices.add(i + " = " + (i == 0 ? "none" : k));
            }

            // Factory legend: none + friendly list + enemy list
            List<String> factoryIndexKeys = new ArrayList<>();
            factoryIndexKeys.add("none");
            for (String f : canonicalFactoryList) factoryIndexKeys.add(f + " (friendly)");
            for (String f : canonicalFactoryList) factoryIndexKeys.add(f + " (enemy)");
            List<String> factoryIndices = new ArrayList<>();
            for (int i = 0; i < factoryIndexKeys.size(); i++) {
                factoryIndices.add(i + " = " + factoryIndexKeys.get(i));
            }

            // build JSON object with stable ordering
            StringBuilder sb = new StringBuilder();
            sb.append("{");
            sb.append("\"oreIndices\":");
            sb.append(listToJsonArray(oreIndices));
            sb.append(",\"factoryIndices\":");
            sb.append(listToJsonArray(factoryIndices));
            sb.append("}");

            safeWrite("TileLegend.json", prettyJson(sb.toString()));
            legendWritten = true;
            try { Log.info("MindustryCoach: wrote TileLegend.json (startup)"); } catch (Throwable ignored){ }
        } catch (Throwable ignored) { }
    }

    private String listToJsonArray(List<String> items) {
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(jsonString(items.get(i)));
        }
        sb.append("]");
        return sb.toString();
    }

    private String jsonString(String s) {
        String esc = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
        return "\"" + esc + "\"";
    }

    private String prettyJson(String compact) {
        // The legend is small; produce a simple pretty-printed form
        try {
            String out = compact.replace("\",\"factoryIndices\":", "\",\n  \"factoryIndices\":");
            out = out.replace("[", "[\n    ").replace("]", "\n  ]");
            out = out.replace("{", "{\n  ").replace("}", "\n}");
            return out;
        } catch (Throwable t) { return compact; }
    }

    // --- Scheduling and scan orchestration ---
    private void runInitialAndSchedule() {
        // run initial scan synchronously (swallow errors)
        try { scanAndWrite(); } catch (Throwable t) { try { Log.err("initial scan failed: " + t); } catch (Throwable ignored){ } }

        // schedule periodic scans every 5 seconds using Java Timer
        if (timerRef != null) return;
        timerRef = new Timer("MindustryCoach-ScanTimer");
        timerRef.scheduleAtFixedRate(new TimerTask() {
            @Override
            public void run() {
                try { scanAndWrite(); } catch (Throwable t) { try { Log.err(t); } catch (Throwable ignored){ } }
            }
        }, 5000L, 5000L);
    }

    private void cancelPeriodic(String reason) {
        try {
            if (timerRef != null) {
                try { timerRef.cancel(); } catch (Throwable ignored){ }
                timerRef = null;
            }
        } catch (Throwable ignored){ }
        try { scanRunning = false; } catch (Throwable ignored){ }
        try { Log.info("MindustryCoach: periodic scans cancelled: " + (reason == null ? "manual" : reason)); } catch (Throwable ignored){ }
    }

    // --- Core scanning logic ---
    private void scanAndWrite() {
        // guard: world must be present
        if (Vars.world == null || Vars.world.width() == 0) return;
        if (scanRunning) { try { Log.info("scanAndWrite: previous scan still running, skipping this invocation"); } catch (Throwable ignored){ } return; }
        scanRunning = true;
        try {
            final long scanStart = System.currentTimeMillis();
            final int width = Vars.world.width();
            final int height = Vars.world.height();

            // Discover ores similar to JS: try content.blocks() then Blocks fallback
            List<DetectedOre> ores = discoverOres();

            // Normalize to canonical list ordering if any found
            List<DetectedOre> finalOres = new ArrayList<>();
            for (String key : canonicalOreList) {
                for (DetectedOre o : ores) if (o.key.equals(key)) finalOres.add(o);
            }
            if (finalOres.isEmpty()) finalOres = ores;

            // factories: seed with canonical list
            List<String> factoryBaseNames = new ArrayList<>();
            for (String s : canonicalFactoryList) factoryBaseNames.add(s);

            // build factory index keys: none + friendly + enemy
            List<String> factoryIndexKeys = new ArrayList<>();
            factoryIndexKeys.add("none");
            for (String s : factoryBaseNames) factoryIndexKeys.add(s + " (friendly)");
            for (String s : factoryBaseNames) factoryIndexKeys.add(s + " (enemy)");

            // build array of block refs for factoryBaseNames (best-effort)
            List<Block> factoryBlockRefs = new ArrayList<>();
            for (String slug : factoryBaseNames) {
                Block ref = null;
                try {
                    for (java.lang.reflect.Field f : Blocks.class.getFields()) {
                        try {
                            Object val = f.get(null);
                            if (!(val instanceof Block)) continue;
                            Block cand = (Block) val;
                            String cname = (cand.name != null) ? cand.name.toLowerCase() : String.valueOf(cand).toLowerCase();
                            if (f.getName().toLowerCase().equals(slug) || cname.contains(slug) || String.valueOf(cand).toLowerCase().contains(slug)) { ref = cand; break; }
                        } catch (Throwable ignored){ }
                    }
                } catch (Throwable ignored){ }
                factoryBlockRefs.add(ref);
            }

            // initialize counters and samples
            Map<String, Integer> oreCounts = new HashMap<>();
            Map<String, List<String>> oreSamples = new HashMap<>();
            for (DetectedOre o : finalOres) { oreCounts.put(o.key, 0); oreSamples.put(o.key, new ArrayList<>()); }
            Map<String, Integer> factoryCounts = new HashMap<>();
            Map<String, List<String>> factorySamples = new HashMap<>();
            for (String fk : factoryIndexKeys) { factoryCounts.put(fk, 0); factorySamples.put(fk, new ArrayList<>()); }

            List<int[]> tensorFlat = new ArrayList<>(); // we will store rows sequentially
            int scanned = 0;

            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    Tile tile = Vars.world.tile(x, y);
                    if (tile == null) { tensorFlat.add(new int[]{0,0,0}); continue; }
                    scanned++;

                    int foundOreIndex = 0; // 0 = none
                    // 1) overlay 'ore-<key>' in tile string
                    try {
                        String tstr = String.valueOf(tile).toLowerCase();
                        for (int i = 0; i < finalOres.size(); i++) {
                            DetectedOre o = finalOres.get(i);
                            String token = "ore-" + o.key;
                            if (tstr.contains(token)) { foundOreIndex = i + 1; break; }
                        }
                    } catch (Throwable ignored){ }

                    // 2) block identity or itemDrop
                    if (foundOreIndex == 0) {
                        try {
                            Block b = tile.block();
                            if (b != null) {
                                for (int i = 0; i < finalOres.size(); i++) {
                                    DetectedOre o = finalOres.get(i);
                                    if (o.block != null && o.block == b) { foundOreIndex = i + 1; break; }
                                    try {
                                        if (o.item != null && b.itemDrop == o.item) { foundOreIndex = i + 1; break; }
                                    } catch (Throwable ignored){ }
                                }
                            }
                        } catch (Throwable ignored){ }
                    }

                    // 3) floor.itemDrop
                    if (foundOreIndex == 0) {
                        try {
                            for (int i = 0; i < finalOres.size(); i++) {
                                DetectedOre o = finalOres.get(i);
                                try {
                                    if (o.item != null && tile.floor().itemDrop == o.item) { foundOreIndex = i + 1; break; }
                                } catch (Throwable ignored){ }
                            }
                        } catch (Throwable ignored){ }
                    }

                    int oreValue = (foundOreIndex > 0) ? foundOreIndex : 0;

                    // Factory detection
                    int factoryValue = 0;
                    try {
                        String tstr = String.valueOf(tile).toLowerCase();
                        int idx = -1;
                        for (int i = 0; i < factoryBaseNames.size(); i++) {
                            String slug = factoryBaseNames.get(i).toLowerCase();
                            if (tstr.contains(slug)) { idx = i; break; }
                        }
                        if (idx != -1) {
                            // ownership detection
                            boolean friendly = tstr.contains(":sharded");
                            boolean enemy = tstr.contains(":crux");
                            if (friendly) factoryValue = idx + 1; else if (enemy) factoryValue = idx + 1 + factoryBaseNames.size(); else factoryValue = 0;
                        }
                    } catch (Throwable ignored){ factoryValue = 0; }

                    // record factory counts/samples
                    try {
                        String fk = (factoryValue >= 0 && factoryValue < factoryIndexKeys.size()) ? factoryIndexKeys.get(factoryValue) : "none";
                        if (!factoryCounts.containsKey(fk)) factoryCounts.put(fk, 0);
                        factoryCounts.put(fk, factoryCounts.getOrDefault(fk, 0) + ((factoryValue > 0) ? 1 : 0));
                        if (factoryValue > 0 && factorySamples.get(fk).size() < 5) factorySamples.get(fk).add(x + "," + y);
                    } catch (Throwable ignored){ }

                    // Determine wall flag and clear ore if wall
                    int playable = 0;
                    try {
                        String blkName = null;
                        try { blkName = tile.block() != null && tile.block().name != null ? tile.block().name : null; } catch (Throwable ignored){ blkName = null; }
                        if (blkName != null && terrainWalls.contains(blkName)) { playable = 1; oreValue = 0; }
                    } catch (Throwable ignored){ }

                    // Only count ores not inside environmental walls
                    try {
                        if (oreValue > 0) {
                            String k = finalOres.get(oreValue - 1).key;
                            oreCounts.put(k, oreCounts.getOrDefault(k, 0) + 1);
                            if (oreSamples.get(k).size() < 5) oreSamples.get(k).add(x + "," + y);
                        }
                    } catch (Throwable ignored){ }

                    tensorFlat.add(new int[]{playable, oreValue, factoryValue});
                }
            }

            // Build outputs
            try {
                // Debug object
                Map<String, Object> debug = new HashMap<>();
                debug.put("mapSize", mapOf("width", width, "height", height));
                debug.put("totalTiles", width * height);
                debug.put("scannedTiles", scanned);

                // normalize ore counts to canonical set
                Map<String, Integer> oreCountsNormalized = new HashMap<>();
                for (String k : canonicalOreList) oreCountsNormalized.put(k, oreCounts.getOrDefault(k, 0));
                // include any discovered non-canonical ores
                for (String k : oreCounts.keySet()) if (!oreCountsNormalized.containsKey(k)) oreCountsNormalized.put(k, oreCounts.get(k));
                debug.put("oreCounts", oreCountsNormalized);
                debug.put("oreSamples", oreSamples);

                // factory counts normalized by hardcoded sizes
                Map<String, Integer> factoryCountsFull = new HashMap<>();
                Map<String, Double> factoryCountsNormalized = new HashMap<>();
                Map<String, Integer> hardcodedFactorySizes = new HashMap<>();
                hardcodedFactorySizes.put("graphite-press",2); hardcodedFactorySizes.put("multi-press",3); hardcodedFactorySizes.put("silicon-smelter",2); hardcodedFactorySizes.put("silicon-crucible",3); hardcodedFactorySizes.put("kiln",2); hardcodedFactorySizes.put("plastanium-compressor",2); hardcodedFactorySizes.put("phase-weaver",2); hardcodedFactorySizes.put("surge-smelter",3); hardcodedFactorySizes.put("cryofluid-mixer",2); hardcodedFactorySizes.put("pyratite-mixer",2); hardcodedFactorySizes.put("blast-mixer",2); hardcodedFactorySizes.put("melter",1); hardcodedFactorySizes.put("separator",2); hardcodedFactorySizes.put("disassembler",3); hardcodedFactorySizes.put("spore-press",2); hardcodedFactorySizes.put("pulverizer",1); hardcodedFactorySizes.put("coal-centrifuge",2);

                for (int i = 0; i < factoryIndexKeys.size(); i++) {
                    String fk = factoryIndexKeys.get(i);
                    int raw = factoryCounts.getOrDefault(fk, 0);
                    factoryCountsFull.put(fk, raw);
                    // extract base name without ' (friendly)' or ' (enemy)'
                    String base = fk.equals("none") ? "none" : fk.replace(" (friendly)", "").replace(" (enemy)", "");
                    int size = hardcodedFactorySizes.getOrDefault(base, 1);
                    double norm = (double) raw / (double) size;
                    factoryCountsNormalized.put(fk, norm);
                }
                debug.put("factoryCounts", factoryCountsNormalized);
                debug.put("factorySamples", factorySamples);

                // write debug JSON pretty
                String debugJson = mapToPrettyJson(debug);
                safeWrite("TileData_debug.json", debugJson);
            } catch (Throwable e) { try { Log.err("Failed to write TileData_debug.json: " + e); } catch (Throwable ignored){ } }

            try {
                // TileData.json compact with map_data key
                StringBuilder compact = new StringBuilder();
                compact.append('{');
                compact.append("\"map_data\":");
                compact.append(tensorToCompactJson(tensorFlat, width, height));
                compact.append('}');
                safeWrite("TileData.json", compact.toString());
            } catch (Throwable e) { try { Log.err("Failed to write TileData.json: " + e); } catch (Throwable ignored){ } }

            try { Log.info("scanAndWrite: completed in " + (System.currentTimeMillis() - scanStart) + " ms"); } catch (Throwable ignored){ }

        } finally {
            scanRunning = false;
        }
    }

    // --- helpers and tiny JSON builders (stable ordering) ---
    private String tensorToCompactJson(List<int[]> flat, int w, int h) {
        // output as array of rows for readability/compatibility
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        int idx = 0;
        for (int y = 0; y < h; y++) {
            if (y > 0) sb.append(',');
            sb.append('[');
            for (int x = 0; x < w; x++) {
                if (x > 0) sb.append(',');
                int[] cell = flat.get(idx++);
                sb.append('[').append(cell[0]).append(',').append(cell[1]).append(',').append(cell[2]).append(']');
            }
            sb.append(']');
        }
        sb.append(']');
        return sb.toString();
    }

    private String mapToPrettyJson(Map<String, Object> map) {
        // Very small pretty-printer sufficient for our debug structure.
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (!first) sb.append(','); first = false;
            sb.append('\"').append(e.getKey()).append('\"').append(':');
            sb.append(objectToJson(e.getValue()));
        }
        sb.append('}');
        return sb.toString();
    }

    private String objectToJson(Object v) {
        if (v == null) return "null";
        if (v instanceof String) return jsonString((String) v);
        if (v instanceof Number) return v.toString();
        if (v instanceof Map) {
            StringBuilder sb = new StringBuilder(); sb.append('{'); boolean f = true;
            Map<?,?> m = (Map<?,?>) v; for (Map.Entry<?,?> ee : m.entrySet()) { if (!f) sb.append(','); f=false; sb.append(jsonString(String.valueOf(ee.getKey()))).append(':').append(objectToJson(ee.getValue())); } sb.append('}'); return sb.toString();
        }
        if (v instanceof List) {
            StringBuilder sb = new StringBuilder(); sb.append('['); boolean f=true; for (Object o : (List<?>)v) { if (!f) sb.append(','); f=false; sb.append(objectToJson(o)); } sb.append(']'); return sb.toString();
        }
        return jsonString(String.valueOf(v));
    }

    private Map<String, Object> mapOf(Object... kv) {
        Map<String,Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i+1]);
        return m;
    }

    private static class DetectedOre { String key; Block block; Object item; DetectedOre(String key, Block block, Object item){ this.key=key; this.block=block; this.item=item; } }

    private List<DetectedOre> discoverOres() {
        List<DetectedOre> ores = new ArrayList<>();
        try {
            // try content.blocks()
            try {
                for (Object o : Vars.content.blocks()) {
                    try {
                        if (!(o instanceof Block)) continue;
                        Block b = (Block) o;
                        String name = b.name != null ? b.name.toLowerCase() : String.valueOf(b).toLowerCase();
                        String cls = b.getClass().getName().toLowerCase();
                        Object item = null;
                        try { item = b.itemDrop; } catch (Throwable ignored){ item = null; }
                        if (name.contains("ore") || cls.contains("ore") || item != null) {
                            String key = name;
                            if (name.contains("ore-")) key = name.split("ore-")[1].split("[^a-z0-9\\-]")[0];
                            key = key.replaceAll("[^a-z0-9\\-]", "").replaceAll("^\\-+|\\-+$", "");
                            if (key.isEmpty()) key = name.replaceAll("[^a-z0-9\\-]", "");
                            boolean dup = false; for (DetectedOre ex : ores) if (ex.key.equals(key)) { dup = true; break; }
                            if (!dup) ores.add(new DetectedOre(key, b, item));
                        }
                    } catch (Throwable ignored){ }
                }
            } catch (Throwable ignored){ }
        } catch (Throwable ignored){ }

        // fallback: iterate Blocks static fields
        try {
            for (java.lang.reflect.Field f : Blocks.class.getFields()) {
                try {
                    Object val = f.get(null);
                    if (!(val instanceof Block)) continue;
                    Block b = (Block) val;
                    String name = b.name != null ? b.name.toLowerCase() : String.valueOf(b).toLowerCase();
                    String cls = b.getClass().getName().toLowerCase();
                    Object item = null; try { item = b.itemDrop; } catch (Throwable ignored){ item = null; }
                    if (name.contains("ore") || cls.contains("ore") || item != null) {
                        String key = name;
                        if (name.contains("ore-")) key = name.split("ore-")[1].split("[^a-z0-9\\-]")[0];
                        key = key.replaceAll("[^a-z0-9\\-]", "").replaceAll("^\\-+|\\-+$", "");
                        if (key.isEmpty()) key = name.replaceAll("[^a-z0-9\\-]", "");
                        boolean dup=false; for (DetectedOre ex : ores) if (ex.key.equals(key)) { dup=true; break; }
                        if (!dup) ores.add(new DetectedOre(key, b, item));
                    }
                } catch (Throwable ignored){ }
            }
        } catch (Throwable ignored){ }

        // fallback to common ores if detection failed
        if (ores.isEmpty()) {
            try { ores.add(new DetectedOre("copper", Blocks.oreCopper, Items.copper)); } catch (Throwable ignored){ }
            try { ores.add(new DetectedOre("lead", Blocks.oreLead, Items.lead)); } catch (Throwable ignored){ }
            try { ores.add(new DetectedOre("thorium", Blocks.oreThorium, Items.thorium)); } catch (Throwable ignored){ }
        }

        return ores;
    }

}
