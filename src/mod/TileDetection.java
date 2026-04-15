package mod;

import arc.Core;
import arc.Events;
import arc.util.Log;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.content.Items;
import mindustry.game.EventType;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.mod.Mod;
import mindustry.world.Block;
import mindustry.world.Tile;

import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Timer;
import java.util.TimerTask;


/**
 * Scans the world and writes TileData.json, TileData_debug.json and a single TileLegend.json.
 */
public class TileDetection extends Mod {

    private volatile boolean legendWritten = false;
    private volatile boolean scanRunning = false;
    private Timer timerRef = null;
    private int noWorldMisses = 0;
    private final int noWorldThreshold = 2;

    private final String[] canonicalOreList = {"copper","lead","coal","sand-floor","scrap","titanium","thorium"};
    private final String[] canonicalFactoryList = {"graphite-press","multi-press","silicon-smelter","silicon-crucible","kiln","plastanium-compressor","phase-weaver","surge-smelter","cryofluid-mixer","pyratite-mixer","blast-mixer","melter","separator","disassembler","spore-press","pulverizer","coal-centrifuge"};

    private final String[] terrainWallsBase = new String[]{
            "stone-wall","spore-wall","dirt-wall","dacite-wall","ice-wall","snow-wall","dune-wall","regolith-wall","yellow-stone-wall","rhyolite-wall","carbon-wall","ferric-stone-wall","beryllic-stone-wall","arkyic-wall","crystalline-stone-wall","red-ice-wall","red-stone-wall","red-diamond-wall","sand-wall","salt-wall","shrubs","shale-wall","dark-metal","metal-wall-1","metal-wall-2","metal-wall-3","colored-wall","spore-pine","snow-pine","pine","white-tree","white-tree-dead","crystal-cluster","vibrant-crystal-cluster","large-crystal-cluster","crystal-blocks","crystal-orbs"
    };
    private final List<String> terrainWalls = new ArrayList<>();

    // known factory footprint sizes (from original heuristics)
    private final Map<String, Integer> hardcodedFactorySizes = new HashMap<>();

    public TileDetection(){
        // prepare terrain wall names (include large- variants)
        for (String s : terrainWallsBase){
            terrainWalls.add(s);
            terrainWalls.add("large-" + s);
        }

        hardcodedFactorySizes.put("graphite-press",2); hardcodedFactorySizes.put("multi-press",3); hardcodedFactorySizes.put("silicon-smelter",2); hardcodedFactorySizes.put("silicon-crucible",3); hardcodedFactorySizes.put("kiln",2); hardcodedFactorySizes.put("plastanium-compressor",2); hardcodedFactorySizes.put("phase-weaver",2); hardcodedFactorySizes.put("surge-smelter",3); hardcodedFactorySizes.put("cryofluid-mixer",2); hardcodedFactorySizes.put("pyratite-mixer",2); hardcodedFactorySizes.put("blast-mixer",2); hardcodedFactorySizes.put("melter",1); hardcodedFactorySizes.put("separator",2); hardcodedFactorySizes.put("disassembler",3); hardcodedFactorySizes.put("spore-press",2); hardcodedFactorySizes.put("pulverizer",1); hardcodedFactorySizes.put("coal-centrifuge",2);

        // attempt to write legend once (if file missing)
        try{ writeLegendOnce(); }catch(Throwable t){ try{ Log.err(t); }catch(Throwable ignored){} }

        // When a world is loaded start the scanning loop
        Events.on(WorldLoadEvent.class, e -> {
            try{ runInitialAndSchedule(); } catch(Throwable t){ Log.err(t); }
        });

        // If we return to menu, cancel periodic scans
        Events.on(EventType.StateChangeEvent.class, e -> {
            try {
                if (e.to == mindustry.core.GameState.State.menu) cancelPeriodic("returned-to-menu");
            } catch(Throwable ignored){}
        });

        // instantiate helper that handles TileCheck requests (reads files and writes TileChecks.json)
        try { new CheckTiles(); } catch(Throwable ignored) {}
    }

    // --- File helpers ---------------------------------------------------
    private Path scriptsPath(){
        // write files into the mod directory (same location as the mod .jar when deployed)
        return Paths.get(Vars.modDirectory.path());
    }

    private boolean safeWrite(String filename, String content){
        try{
            Path dir = scriptsPath();
            if (!Files.exists(dir)) Files.createDirectories(dir);
            Path target = dir.resolve(filename);
            Path tmp = dir.resolve(filename + ".tmp");
            Files.write(tmp, content.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            try{
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            }catch(Exception ex){
                // fallback to non-atomic replace
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        }catch(Throwable t){
            try{ Log.err("safeWrite failed for " + filename + ": " + t); } catch(Throwable ignored){}
            return false;
        }
    }

    // --- Legend (written once) -----------------------------------------
    private void writeLegendOnce(){
        if (legendWritten) return;
        try{
            Path target = scriptsPath().resolve("TileLegend.json");
            if (Files.exists(target)) { legendWritten = true; return; }

            List<String> oreIndices = new ArrayList<>();
            oreIndices.add("0 = none");
            for (int i=0;i<canonicalOreList.length;i++) oreIndices.add((i+1) + " = " + canonicalOreList[i]);

            List<String> factoryIndexKeys = new ArrayList<>();
            factoryIndexKeys.add("0 = none");
            for (int i=0;i<canonicalFactoryList.length;i++) factoryIndexKeys.add((i+1) + " = " + canonicalFactoryList[i] + " (friendly)");
            for (int i=0;i<canonicalFactoryList.length;i++) factoryIndexKeys.add((i+1+canonicalFactoryList.length) + " = " + canonicalFactoryList[i] + " (enemy)");

            StringBuilder sb = new StringBuilder();
            sb.append("{");
            sb.append("\n  \"oreIndices\":");
            sb.append(listToJsonArray(oreIndices));
            sb.append(",\n  \"factoryIndices\":");
            sb.append(listToJsonArray(factoryIndexKeys));
            sb.append("\n}");

            safeWrite("TileLegend.json", sb.toString());
            legendWritten = true;
        }catch(Throwable ignored){ }
    }

    private String listToJsonArray(List<String> items){
        StringBuilder sb = new StringBuilder();
        sb.append("[\n    ");
        for (int i=0;i<items.size();i++){
            if (i>0) sb.append(",\n    ");
            sb.append(jsonString(items.get(i)));
        }
        sb.append("\n  ]");
        return sb.toString();
    }

    private String jsonString(String s){
        String esc = s.replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n").replace("\r","\\r");
        return "\"" + esc + "\"";
    }

    // --- Scheduling -----------------------------------------------------
    private void runInitialAndSchedule(){
        // If already running, ignore
        if (timerRef != null) return;
        // create as a daemon timer thread so it cannot keep the JVM alive after shutdown
        timerRef = new Timer("TileDetection-Scheduler", true);

        // Immediate scan on the main thread
        try{ runScheduledScan(); } catch(Throwable t){ Log.err(t); }
    }

    private void runScheduledScan(){
        try{
            if (Vars.world == null || Vars.world.width() == 0){
                noWorldMisses++;
                if (noWorldMisses >= noWorldThreshold){ cancelPeriodic("no-world"); }
                return;
            }
            noWorldMisses = 0;

            // ensure single scan at a time
            if (scanRunning) return;
            scanRunning = true;

            // perform scan on main thread (we're already on main when called from Events)
            try { scanAndWrite(); } catch(Throwable t){ Log.err(t); }
            finally { scanRunning = false; }

            // schedule next run 5 seconds after this scan finishes
            if (timerRef != null){
                timerRef.schedule(new TimerTask(){ public void run(){ try{ Core.app.post(() -> runScheduledScan()); }catch(Throwable ignored){} } }, 5000L);
            }

        }catch(Throwable t){ Log.err(t); }
    }

    private void cancelPeriodic(String reason){
        try{
            if (timerRef != null){ timerRef.cancel(); timerRef = null; }
        }catch(Throwable ignored){}
        try{ scanRunning = false; }catch(Throwable ignored){}
        try{ Log.info("TileDetection: periodic scans cancelled: " + (reason == null ? "manual" : reason)); }catch(Throwable ignored){}
    }

    // --- Discovery helpers ---------------------------------------------
    private static class DetectedOre { String key; Block block; Object item; DetectedOre(String key, Block block, Object item){ this.key = key; this.block = block; this.item = item; } }

    private List<DetectedOre> discoverOres(){
        List<DetectedOre> ores = new ArrayList<>();
        try{
            // reflect Blocks static fields
            Field[] fields = Blocks.class.getFields();
            for (Field f : fields){
                try{
                    Object val = f.get(null);
                    if (val instanceof Block){
                        Block b = (Block) val;
                        String name = getBlockName(b);
                        if (name == null) continue;
                        String lower = name.toLowerCase(Locale.ROOT);
                        boolean isOre = lower.contains("ore") || hasItemDrop(b);
                        if (isOre){
                            String key = extractKeyFromName(lower);
                            ores.add(new DetectedOre(key, b, null));
                        }
                    }
                }catch(Throwable ignored){}
            }
        }catch(Throwable ignored){}

        // fallback to common vanilla ores if detection failed
        if (ores.isEmpty()){
            try{ ores.add(new DetectedOre("copper", (Block)Blocks.oreCopper, Items.copper)); }catch(Throwable ignored){}
            try{ ores.add(new DetectedOre("lead", (Block)Blocks.oreLead, Items.lead)); }catch(Throwable ignored){}
            try{ ores.add(new DetectedOre("thorium", (Block)Blocks.oreThorium, Items.thorium)); }catch(Throwable ignored){}
        }

        return ores;
    }

    private String extractKeyFromName(String name){
        try{
            String key = null;
            int idx = name.indexOf("ore-");
            if (idx >= 0){ key = name.substring(idx + 4); }
            if (key == null || key.isEmpty()){
                // try to remove non-alphanum and take cleaned name
                key = name.replaceAll("[^a-z0-9\\-]","-");
            }
            key = key.replaceAll("[^a-z0-9\\-]",
                    "");
            key = key.replaceAll("^-+|-+$", "");
            if (key.isEmpty()) key = name.replaceAll("[^a-z0-9\\-]","-").replaceAll("^-+|-+$","");
            return key;
        }catch(Throwable t){ return name; }
    }

    private String getBlockName(Block b){
        if (b == null) return null;
        try{
            // try public field "name"
            Class<?> c = b.getClass();
            while (c != null){
                try{
                    Field nf = c.getDeclaredField("name");
                    nf.setAccessible(true);
                    Object v = nf.get(b);
                    if (v != null) return v.toString();
                }catch(NoSuchFieldException nsf){ c = c.getSuperclass(); continue; }
                break;
            }
        }catch(Throwable ignored){}
        try{
            Method m = b.getClass().getMethod("name");
            Object r = m.invoke(b);
            if (r != null) return r.toString();
        }catch(Throwable ignored){}
        try{ return b.toString(); }catch(Throwable ignored){ return null; }
    }

    private boolean hasItemDrop(Object obj){
        if (obj == null) return false;
        try{
            Class<?> c = obj.getClass();
            while (c != null){
                try{
                    Field f = c.getDeclaredField("itemDrop");
                    f.setAccessible(true);
                    Object v = f.get(obj);
                    return v != null;
                }catch(NoSuchFieldException nsf){ c = c.getSuperclass(); continue; }
            }
        }catch(Throwable ignored){}
        return false;
    }

    // --- Core scanning -------------------------------------------------
    private void scanAndWrite(){
        if (Vars.world == null || Vars.world.width() == 0) return;

        final long start = System.currentTimeMillis();
        final int width = Vars.world.width();
        final int height = Vars.world.height();

        List<DetectedOre> detected = discoverOres();

        // normalize detected ores to canonical ordering if available
        List<DetectedOre> finalOres = new ArrayList<>();
        for (String key : canonicalOreList){
            for (DetectedOre d : detected){ if (d.key.equals(key)) finalOres.add(d); }
        }
        if (finalOres.isEmpty()) finalOres = detected;

        // factory index maps
        int numFactories = canonicalFactoryList.length;
        Map<String,Integer> factoryFriendlyIndex = new HashMap<>();
        Map<String,Integer> factoryEnemyIndex = new HashMap<>();
        for (int i=0;i<numFactories;i++){
            factoryFriendlyIndex.put(canonicalFactoryList[i], i+1);
            factoryEnemyIndex.put(canonicalFactoryList[i], i+1+numFactories);
        }

        // prepare counts and samples
        Map<String,Integer> oreCounts = new HashMap<>();
        Map<String,List<Map<String,Integer>>> oreSamples = new HashMap<>();
        for (String k : canonicalOreList){ oreCounts.put(k,0); oreSamples.put(k, new ArrayList<>()); }

        Map<String,Integer> factoryRawCounts = new HashMap<>();
        Map<String,List<Map<String,Integer>>> factorySamples = new HashMap<>();
        for (String f : canonicalFactoryList){ factoryRawCounts.put(f + " (friendly)", 0); factoryRawCounts.put(f + " (enemy)", 0); factorySamples.put(f + " (friendly)", new ArrayList<>()); factorySamples.put(f + " (enemy)", new ArrayList<>()); }

        long scannedTiles = 0;

        // build a simple map of block name -> factory base name for quick detection
        Map<String,String> blockNameToFactory = new HashMap<>();
        try{
            for (Field f : Blocks.class.getFields()){
                try{
                    Object val = f.get(null);
                    if (val instanceof Block){
                        Block b = (Block)val;
                        String bn = getBlockName(b);
                        if (bn == null) continue;
                        String key = bn.toLowerCase(Locale.ROOT);
                        for (String base : canonicalFactoryList){ if (key.equals(base)) blockNameToFactory.put(key, base); }
                    }
                }catch(Throwable ignored){}
            }
        }catch(Throwable ignored){}

        // open streaming writer for TileData.json
        Path tdPath = scriptsPath().resolve("TileData.json");
        Path tdTmp = scriptsPath().resolve("TileData.json.tmp");
        try{
            if (!Files.exists(scriptsPath())) Files.createDirectories(scriptsPath());
            try(BufferedWriter writer = Files.newBufferedWriter(tdTmp, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)){
                writer.write("{\n  \"map_data\": [\n");

                for (int y = 0; y < height; y++){
                    writer.write("    [\n");
                    for (int x = 0; x < width; x++){
                        try{
                            Tile t = Vars.world.tile(x,y);
                            if (t == null){ writer.write("      [1,0,0]"); }
                            else{
                                scannedTiles++;
                                int playable = 1;
                                int oreIndex = 0;
                                int factoryIndex = 0;

                                Block block = null; try{ block = t.block(); }catch(Throwable ignored){}
                                String blockName = getBlockName(block);
                                String blockKey = blockName == null ? "" : blockName.toLowerCase(Locale.ROOT);

                                // terrain walls
                                if (blockKey != null && terrainWalls.contains(blockKey)){
                                    playable = 0; oreIndex = 0; factoryIndex = 0;
                                } else {
                                    // Ore detection order: tile string, block.itemDrop, floor.itemDrop
                                    // 1) check block name for ore-
                                    if (blockKey != null && blockKey.contains("ore-")){
                                        String key = extractKeyFromName(blockKey);
                                        for (int i=0;i<finalOres.size();i++){ if (finalOres.get(i).key.equals(key)){ oreIndex = i+1; break; } }
                                    }

                                    // 2) if no ore yet, check block/item drop
                                    if (oreIndex == 0 && hasItemDrop(block)){
                                        // try to map by detected ore keys
                                        for (int i=0;i<finalOres.size();i++){
                                            DetectedOre d = finalOres.get(i);
                                            try{ if (d.block != null && d.block.getClass() == block.getClass()){ oreIndex = i+1; break; } }catch(Throwable ignored){}
                                        }
                                    }

                                    // 3) check floor drop if still none
                                    if (oreIndex == 0){
                                        try{
                                            Object floor = t.floor();
                                            if (hasItemDrop(floor)){
                                                // try to match by name
                                                String fn = floor == null ? null : floor.toString();
                                                if (fn != null){
                                                    String key = extractKeyFromName(fn.toLowerCase(Locale.ROOT));
                                                    for (int i=0;i<finalOres.size();i++){ if (finalOres.get(i).key.equals(key)){ oreIndex = i+1; break; } }
                                                }
                                            }
                                        }catch(Throwable ignored){}
                                    }

                                    // factory detection: check block exact name matches a canonical factory
                                    if (blockKey != null && blockNameToFactory.containsKey(blockKey)){
                                        String base = blockNameToFactory.get(blockKey);
                                        String tileStr = t.toString().toLowerCase(Locale.ROOT);
                                        boolean friendly = tileStr.contains(":sharded");
                                        boolean enemy = tileStr.contains(":crux");
                                        if (friendly){ factoryIndex = factoryFriendlyIndex.getOrDefault(base, 0); String k = base + " (friendly)"; factoryRawCounts.put(k, factoryRawCounts.getOrDefault(k,0)+1); if (factorySamples.get(k).size() < 5) factorySamples.get(k).add(coord(x,y)); }
                                        else if (enemy){ factoryIndex = factoryEnemyIndex.getOrDefault(base, 0); String k = base + " (enemy)"; factoryRawCounts.put(k, factoryRawCounts.getOrDefault(k,0)+1); if (factorySamples.get(k).size() < 5) factorySamples.get(k).add(coord(x,y)); }
                                    }
                                }

                                // record ore counts and samples
                                if (oreIndex > 0){
                                    String oreKey = (oreIndex-1) < finalOres.size() ? finalOres.get(oreIndex-1).key : null;
                                    if (oreKey != null && oreCounts.containsKey(oreKey)){
                                        oreCounts.put(oreKey, oreCounts.get(oreKey) + 1);
                                        List<Map<String,Integer>> samples = oreSamples.get(oreKey);
                                        if (samples != null && samples.size() < 5) samples.add(coord(x,y));
                                    }
                                }

                                writer.write("      [" + playable + "," + oreIndex + "," + factoryIndex + "]");
                            }
                        }catch(Throwable t){ writer.write("      [1,0,0]"); }

                        // comma between tiles
                        if (x < width-1) writer.write(",\n"); else writer.write("\n");
                    }

                    writer.write("    ]");
                    if (y < height-1) writer.write(",\n"); else writer.write("\n");
                }

                writer.write("  ]\n}\n");
            }

            // atomically move into place
            try{ Files.move(tdTmp, tdPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }catch(Exception ex){ Files.move(tdTmp, tdPath, StandardCopyOption.REPLACE_EXISTING); }

        }catch(Throwable t){ try{ Log.err(t); }catch(Throwable ignored){} }

        // compute normalized factory counts and write debug file
        Map<String,Integer> factoryCountsNormalized = new HashMap<>();
        for (String f : canonicalFactoryList){
            String fk = f + " (friendly)"; int rawF = factoryRawCounts.getOrDefault(fk,0); int size = hardcodedFactorySizes.getOrDefault(f,1); int normalized = Math.round((float)rawF / (size * size)); factoryCountsNormalized.put(fk, normalized);
            String ek = f + " (enemy)"; int rawE = factoryRawCounts.getOrDefault(ek,0); int normalizedE = Math.round((float)rawE / (size * size)); factoryCountsNormalized.put(ek, normalizedE);
        }

        // build debug JSON
        try{
            StringBuilder dbg = new StringBuilder();
            dbg.append("{\n");
            dbg.append("  \"mapSize\": {\n    \"width\": " + width + ",\n    \"height\": " + height + "\n  },\n");
            dbg.append("  \"totalTiles\": " + (width * height) + ",\n");
            dbg.append("  \"scannedTiles\": " + scannedTiles + ",\n");

            // oreCounts (ensure canonical ordering)
            dbg.append("  \"oreCounts\": {\n");
            for (int i=0;i<canonicalOreList.length;i++){
                String k = canonicalOreList[i]; dbg.append("    \"" + k + "\": " + oreCounts.getOrDefault(k,0)); if (i < canonicalOreList.length-1) dbg.append(",\n"); else dbg.append("\n");
            }
            dbg.append("  },\n");

            // factoryCounts
            dbg.append("  \"factoryCounts\": {\n");
            int idx = 0; int totalFactoryEntries = canonicalFactoryList.length * 2;
            for (String f : canonicalFactoryList){ String fk = f + " (friendly)"; dbg.append("    \"" + fk + "\": " + factoryCountsNormalized.getOrDefault(fk,0) + ",\n"); }
            for (int i=0;i<canonicalFactoryList.length;i++){ String f = canonicalFactoryList[i]; String ek = f + " (enemy)"; dbg.append("    \"" + ek + "\": " + factoryCountsNormalized.getOrDefault(ek,0)); if (i < canonicalFactoryList.length-1) dbg.append(",\n"); else dbg.append("\n"); }
            dbg.append("  },\n");

            // ore samples
            dbg.append("  \"oreSamples\": {\n");
            for (int i=0;i<canonicalOreList.length;i++){
                String k = canonicalOreList[i]; List<Map<String,Integer>> samples = oreSamples.getOrDefault(k, new ArrayList<>());
                dbg.append("    \"" + k + "\": [\n");
                for (int j=0;j<samples.size();j++){ Map<String,Integer> c = samples.get(j); dbg.append("      {\"x\": " + c.get("x") + ", \"y\": " + c.get("y") + "}"); if (j < samples.size()-1) dbg.append(",\n"); else dbg.append("\n"); }
                dbg.append("    ]"); if (i < canonicalOreList.length-1) dbg.append(",\n"); else dbg.append("\n");
            }
            dbg.append("  },\n");

            // factory samples
            dbg.append("  \"factorySamples\": {\n");
            for (int i=0;i<canonicalFactoryList.length;i++){
                String k = canonicalFactoryList[i] + " (friendly)"; List<Map<String,Integer>> s = factorySamples.getOrDefault(k, new ArrayList<>());
                dbg.append("    \"" + k + "\": [\n");
                for (int j=0;j<s.size();j++){ Map<String,Integer> c = s.get(j); dbg.append("      {\"x\": " + c.get("x") + ", \"y\": " + c.get("y") + "}"); if (j < s.size()-1) dbg.append(",\n"); else dbg.append("\n"); }
                dbg.append("    ],\n");
            }
            for (int i=0;i<canonicalFactoryList.length;i++){
                String k = canonicalFactoryList[i] + " (enemy)"; List<Map<String,Integer>> s = factorySamples.getOrDefault(k, new ArrayList<>());
                dbg.append("    \"" + k + "\": [\n");
                for (int j=0;j<s.size();j++){ Map<String,Integer> c = s.get(j); dbg.append("      {\"x\": " + c.get("x") + ", \"y\": " + c.get("y") + "}"); if (j < s.size()-1) dbg.append(",\n"); else dbg.append("\n"); }
                dbg.append("    ]"); if (i < canonicalFactoryList.length-1) dbg.append(",\n"); else dbg.append("\n");
            }
            dbg.append("  }\n}");

            safeWrite("TileData_debug.json", dbg.toString());
        }catch(Throwable t){ try{ Log.err(t); }catch(Throwable ignored){} }

        try{ Log.info("TileDetection: scan completed in " + (System.currentTimeMillis()-start) + "ms"); }catch(Throwable ignored){}
    }

    private Map<String,Integer> coord(int x, int y){ Map<String,Integer> m = new HashMap<>(); m.put("x", x); m.put("y", y); return m; }

}
