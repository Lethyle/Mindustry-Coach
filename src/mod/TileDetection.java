package mod;

import arc.Core;
import arc.Events;
import arc.util.Log;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.game.EventType;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.mod.Mod;
import mindustry.world.Block;
import mindustry.world.Tile;

import java.io.FileOutputStream;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;


/**
 * Scans the world and writes TileData.json, TileData_debug.json and a single TileLegend.json.
 */
public class TileDetection extends Mod {

    private volatile boolean legendWritten = false;
    private volatile boolean scanRunning = false;
    private Timer timerRef = null;
    private int noWorldMisses = 0;
    private final int noWorldThreshold = 2;

    private final String[] canonicalOreList = {"copper","lead","coal","sand","scrap","titanium","thorium"};
    private final String[] canonicalFactoryList = {"graphite-press","multi-press","silicon-smelter","silicon-crucible","kiln","plastanium-compressor","phase-weaver","surge-smelter","cryofluid-mixer","pyratite-mixer","blast-mixer","melter","separator","disassembler","spore-press","pulverizer","coal-centrifuge"};

    private final String[] terrainWallsBase = new String[]{
            "stone-wall","spore-wall","dirt-wall","dacite-wall","ice-wall","snow-wall","dune-wall","regolith-wall","yellow-stone-wall","rhyolite-wall","carbon-wall","ferric-stone-wall","beryllic-stone-wall","arkyic-wall","crystalline-stone-wall","red-ice-wall","red-stone-wall","red-diamond-wall","sand-wall","salt-wall","shrubs","shale-wall","dark-metal","metal-wall-1","metal-wall-2","metal-wall-3","colored-wall","spore-pine","snow-pine","pine","white-tree","white-tree-dead","crystal-cluster","vibrant-crystal-cluster","large-crystal-cluster","crystal-blocks","crystal-orbs"
    };
    private final List<String> terrainWalls = new ArrayList<>();

    // known factory footprint sizes (from original heuristics)
    private final Map<String, Integer> hardcodedFactorySizes = new HashMap<>();

    // cached lookups and worker
    private final Map<Block, String> cachedBlockNameLower = new HashMap<>();
    private final Map<String, String> blockNameToFactoryLower = new HashMap<>();
    private final Map<Block, Integer> blockToFactoryIndex = new HashMap<>();
    private final Map<Object, String> floorNameCache = new HashMap<>();
    private java.lang.reflect.Method tileOverlayMethod = null;
    private final ExecutorService scanExecutor = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "TileDetection-Worker"); t.setDaemon(true); return t; });
    private volatile Future<?> currentScanFuture = null;

    public TileDetection(){
        // prepare terrain wall names (include large- variants)
        for (String s : terrainWallsBase){
            terrainWalls.add(s);
            terrainWalls.add("large-" + s);
        }

        hardcodedFactorySizes.put("graphite-press",2); hardcodedFactorySizes.put("multi-press",3); hardcodedFactorySizes.put("silicon-smelter",2); hardcodedFactorySizes.put("silicon-crucible",3); hardcodedFactorySizes.put("kiln",2); hardcodedFactorySizes.put("plastanium-compressor",2); hardcodedFactorySizes.put("phase-weaver",2); hardcodedFactorySizes.put("surge-smelter",3); hardcodedFactorySizes.put("cryofluid-mixer",2); hardcodedFactorySizes.put("pyratite-mixer",2); hardcodedFactorySizes.put("blast-mixer",2); hardcodedFactorySizes.put("melter",1); hardcodedFactorySizes.put("separator",2); hardcodedFactorySizes.put("disassembler",3); hardcodedFactorySizes.put("spore-press",2); hardcodedFactorySizes.put("pulverizer",1); hardcodedFactorySizes.put("coal-centrifuge",2);

        // attempt to write legend once (if file missing)
        try{ writeLegendOnce(); }catch(Throwable t){ try{ Log.err(t); }catch(Throwable ignored){} }

        // build static caches (block name lookups, factory mapping, overlay accessor)
        try{ buildStaticCaches(); }catch(Throwable t){ try{ Log.err("TileDetection: buildStaticCaches failed: " + t); }catch(Throwable ignored){} }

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

    // --- Static caches and helpers -----------------------------------
    private void buildStaticCaches(){
        try{
            for (Field f : Blocks.class.getFields()){
                try{
                    Object val = f.get(null);
                    if (val instanceof Block){
                        Block b = (Block)val;
                        String bn = getBlockName(b);
                        if (bn == null) bn = b.toString();
                        String key = bn.toLowerCase(Locale.ROOT);
                        cachedBlockNameLower.put(b, key);
                        // map blocks to factory indices when possible
                        for (int i = 0; i < canonicalFactoryList.length; i++){
                            String base = canonicalFactoryList[i];
                            if (key.equals(base) || key.contains(base)){
                                blockToFactoryIndex.put(b, i+1);
                                // also record name->base mapping for fallback lookups
                                blockNameToFactoryLower.put(key, base);
                            }
                        }
                    }
                }catch(Throwable ignored){}
            }

            // try to detect a Tile.overlay accessor if present
            try{
                Method m = Tile.class.getMethod("overlay");
                if (m != null) tileOverlayMethod = m;
            }catch(Throwable ignored){
                try{ Method m2 = Tile.class.getMethod("getOverlay"); tileOverlayMethod = m2; }catch(Throwable ignored2){}
            }
        }catch(Throwable t){ try{ Log.err("TileDetection: buildStaticCaches failed: " + t); }catch(Throwable ignored){} }
    }

    private String getBlockName(Block b){
        if (b == null) return null;
        try{ if (b.name != null) return b.name; }catch(Throwable ignored){}
        try{ return b.toString(); }catch(Throwable ignored){}
        return null;
    }

    private String extractKeyFromName(String s){
        if (s == null) return "";
        String key = s.toLowerCase(Locale.ROOT);
        if (key.startsWith("ore-")) key = key.substring(4);
        if (key.endsWith("-ore")) key = key.substring(0, key.length()-4);
        if (key.endsWith("-floor")) key = key.substring(0, key.length()-6);
        if (key.contains("sand")) return "sand";
        return key;
    }

    private int findCanonicalIndexForKey(String key){
        if (key == null) return -1;
        key = key.toLowerCase(Locale.ROOT);
        for (int i=0;i<canonicalOreList.length;i++) if (canonicalOreList[i].equals(key)) return i;
        for (int i=0;i<canonicalOreList.length;i++) if (key.contains(canonicalOreList[i])) return i;
        return -1;
    }

    private boolean hasItemDrop(Object floor){
        if (floor == null) return false;
        try{ Method m = floor.getClass().getMethod("hasItemDrop"); Object r = m.invoke(floor); if (r instanceof Boolean) return (Boolean)r; }catch(Throwable ignored){}
        try{ Field f = floor.getClass().getField("dropItem"); Object v = f.get(floor); return v != null; }catch(Throwable ignored){}
        return true;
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
            // ensure single scan at a time and run scan in background
            if (scanRunning) return;
            // start background scan (snapshots are taken on main thread)
            try{ startBackgroundScan(); }catch(Throwable t){ Log.err("startBackgroundScan failed: " + t); scanRunning = false; }

        }catch(Throwable t){ Log.err(t); }
    }

    private void cancelPeriodic(String reason){
        try{ if (timerRef != null){ timerRef.cancel(); timerRef = null; } }catch(Throwable ignored){}
        try{ if (currentScanFuture != null) currentScanFuture.cancel(true); }catch(Throwable ignored){}
        try{ scanRunning = false; }catch(Throwable ignored){}
        try{ Log.info("TileDetection: periodic scans cancelled: " + (reason == null ? "manual" : reason)); }catch(Throwable ignored){}
    }

    private void startBackgroundScan(){
        if (Vars.world == null) return;
        final int width = Vars.world.width();
        final int height = Vars.world.height();
        if (width <= 0 || height <= 0) return;
        // ensure caches are populated (Blocks may be initialized after mod ctor)
        try{ if (blockToFactoryIndex.isEmpty() || cachedBlockNameLower.isEmpty() || blockNameToFactoryLower.isEmpty()) buildStaticCaches(); }catch(Throwable ignored){}
        scanRunning = true;

        final Block[] blockArr = new Block[width * height];
        final Object[] floorArr = new Object[width * height];
        final Object[] overlayArr = new Object[width * height];
        final byte[] teamFlag = new byte[width * height]; // 0 none,1 friendly,2 enemy
        final String[] tileStrArr = new String[width * height];

        // snapshot on main thread
        try{
            for (int y = 0; y < height; y++){
                for (int x = 0; x < width; x++){
                    int idx = y * width + x;
                    Tile t = Vars.world.tile(x,y);
                    if (t == null) continue;
                    Block b = null; Object fl = null; Object ov = null;
                    try{ b = t.block(); }catch(Throwable ignored){}
                    try{ fl = t.floor(); }catch(Throwable ignored){}
                    if (tileOverlayMethod != null){
                        try{ ov = tileOverlayMethod.invoke(t); }catch(Throwable ignored){}
                    }
                    blockArr[idx] = b;
                    floorArr[idx] = fl;
                    overlayArr[idx] = ov;

                    // cache the tile string once per tile (lowercased) for reuse in analysis
                    try{ tileStrArr[idx] = t.toString().toLowerCase(Locale.ROOT); }catch(Throwable ignored){ tileStrArr[idx] = null; }

                    // cache floor name once per floor instance (avoid repeated lowercasing later)
                    if (fl != null && !floorNameCache.containsKey(fl)){
                        try{ String fn = getBlockName((Block)fl); if (fn == null) fn = fl.toString(); floorNameCache.put(fl, fn.toLowerCase(Locale.ROOT)); }catch(Throwable ignored){ try{ floorNameCache.put(fl, fl.toString().toLowerCase(Locale.ROOT)); }catch(Throwable ignored2){} }
                    }

                    // determine team flag only for factory blocks (cheap), allow name-based fallback
                    try{
                        if (b != null){
                            boolean looksLikeFactory = blockToFactoryIndex.containsKey(b);
                            if (!looksLikeFactory){
                                String bKey = cachedBlockNameLower.get(b);
                                if (bKey == null){ try{ String bn = getBlockName(b); if (bn != null) bKey = bn.toLowerCase(Locale.ROOT); }catch(Throwable ignored){} }
                                if (bKey != null && blockNameToFactoryLower.containsKey(bKey)) looksLikeFactory = true;
                            }
                            if (looksLikeFactory){ String tstrLocal = tileStrArr[idx]; if (tstrLocal != null){ if (tstrLocal.contains(":sharded")) teamFlag[idx] = 1; else if (tstrLocal.contains(":crux")) teamFlag[idx] = 2; } }
                        }
                    }catch(Throwable ignored){}
                }
            }
        }catch(Throwable t){ Log.err("TileDetection: snapshot failed: " + t); }

        // submit analysis to background thread
        currentScanFuture = scanExecutor.submit(() -> {
            try{
                analyzeAndWrite(blockArr, floorArr, overlayArr, teamFlag, tileStrArr, width, height);
            }catch(Throwable th){ Log.err("TileDetection: analyze failed: " + th); }
            finally {
                scanRunning = false;
                currentScanFuture = null;
                // schedule next run 0.5s after finish
                try{ if (timerRef != null) timerRef.schedule(new TimerTask(){ public void run(){ try{ Core.app.post(() -> runScheduledScan()); }catch(Throwable ignored){} } }, 500L); }catch(Throwable ignored){}
            }
        });
    }

    private void analyzeAndWrite(Block[] blockArr, Object[] floorArr, Object[] overlayArr, byte[] teamFlag, String[] tileStrArr, int width, int height){
        if (Thread.currentThread().isInterrupted()) return;
        final long start = System.currentTimeMillis();

        // prepare counts and samples
        Map<String,Integer> oreCounts = new HashMap<>();
        Map<String,List<Map<String,Integer>>> oreSamples = new HashMap<>();
        for (String k : canonicalOreList){ oreCounts.put(k,0); oreSamples.put(k, new ArrayList<>()); }

        Map<String,Integer> factoryRawCounts = new HashMap<>();
        Map<String,List<Map<String,Integer>>> factorySamples = new HashMap<>();
        for (String f : canonicalFactoryList){ factoryRawCounts.put(f + " (friendly)", 0); factoryRawCounts.put(f + " (enemy)", 0); factorySamples.put(f + " (friendly)", new ArrayList<>()); factorySamples.put(f + " (enemy)", new ArrayList<>()); }

        long scannedTiles = 0;
        int builtShardedCount = 0;
        int builtCruxCount = 0;

        // write TileData.npy (NumPy v1.0, dtype '<u1', shape=(height, width, 4))
        Path tdPath = scriptsPath().resolve("TileData.npy");
        Path tdTmp = scriptsPath().resolve("TileData.npy.tmp");
        try{
            if (!Files.exists(scriptsPath())) Files.createDirectories(scriptsPath());

            int totalBytes = width * height * 4;
            byte[] buffer = new byte[totalBytes];

            for (int y=0;y<height;y++){
                for (int x=0;x<width;x++){
                    int idx = y*width + x;
                    // flip Y axis for output: write to row (height-1-y)
                    int writeY = (height - 1) - y;
                    int writeIdx = writeY * width + x;
                    int basePos = writeIdx * 4;
                    int playable = 1;
                    int built = 0;
                    int oreIndex = 0;
                    int factoryIndex = 0;
                    try{
                        Block block = blockArr[idx];
                        Object floor = floorArr[idx];
                        Object overlay = overlayArr[idx];
                        if (block == null && floor == null && overlay == null){
                            // defaults
                        } else {
                            scannedTiles++;

                            // compute built flag once per tile using the cached tile string
                            try{
                                String tstr = tileStrArr[idx];
                                if (tstr != null){
                                    if (tstr.contains(":sharded") || tstr.contains(":crux")){
                                        built = 1;
                                        if (tstr.contains(":sharded")) builtShardedCount++;
                                        if (tstr.contains(":crux")) builtCruxCount++;
                                    } else if (tstr.contains(":derelict")){
                                        if (!tstr.contains("null")) built = 1;
                                        else built = 0;
                                    }
                                }
                            }catch(Throwable ignored){}

                            // cached block name lookup (with fallback)
                            String blockKey = null;
                            if (block != null) {
                                blockKey = cachedBlockNameLower.get(block);
                                if (blockKey == null){
                                    try{ String bn = getBlockName(block); if (bn != null) blockKey = bn.toLowerCase(Locale.ROOT); else blockKey = block.toString().toLowerCase(Locale.ROOT); }catch(Throwable ignored){ try{ blockKey = block.toString().toLowerCase(Locale.ROOT); }catch(Throwable ignored2){ blockKey = null; } }
                                }
                            }

                            // terrain walls override: treat as non-playable / no-ore
                            if (blockKey != null && terrainWalls.contains(blockKey)){
                                playable = 0; oreIndex = 0; factoryIndex = 0;
                            } else {
                                // ore detection: check block name for ore-, overlay name, then floor
                                if (blockKey != null && blockKey.contains("ore-")){
                                    String key = extractKeyFromName(blockKey);
                                    int ci = findCanonicalIndexForKey(key);
                                    if (ci >= 0) oreIndex = ci + 1;
                                }

                                if (oreIndex == 0 && overlay != null){
                                    try{
                                        String ovName = null;
                                        if (overlay instanceof Block) ovName = cachedBlockNameLower.get((Block)overlay);
                                        if (ovName == null) ovName = overlay.toString().toLowerCase(Locale.ROOT);
                                        if (ovName.contains("ore-")){
                                            String key = extractKeyFromName(ovName);
                                            int ci = findCanonicalIndexForKey(key);
                                            if (ci >= 0) oreIndex = ci + 1;
                                        }
                                    }catch(Throwable ignored){}
                                }

                                if (oreIndex == 0 && floor != null){
                                    String fn = floorNameCache.get(floor);
                                    if (fn == null){ try{ fn = floor.toString().toLowerCase(Locale.ROOT); floorNameCache.put(floor, fn); }catch(Throwable ignored){ fn = ""; } }
                                    if (fn.contains("ore-")){
                                        String key = extractKeyFromName(fn);
                                        int ci = findCanonicalIndexForKey(key);
                                        if (ci >= 0) oreIndex = ci + 1;
                                    } else if (fn.contains("sand") && !fn.contains("water") && hasItemDrop(floor)){
                                        // treat floors containing "sand" as sand only if their name does not include "water"
                                        oreIndex = 4; // sand
                                    }
                                }

                                // factory detection via cached mapping, with name-based fallback
                                int baseIdx = 0;
                                if (block != null && blockToFactoryIndex.containsKey(block)){
                                    baseIdx = blockToFactoryIndex.get(block);
                                } else if (blockKey != null && blockNameToFactoryLower.containsKey(blockKey)){
                                    String base = blockNameToFactoryLower.get(blockKey);
                                    for (int fi=0; fi<canonicalFactoryList.length; fi++){ if (canonicalFactoryList[fi].equals(base)){ baseIdx = fi+1; break; } }
                                }

                                if (baseIdx > 0){
                                    int tf = teamFlag[idx];
                                    if (tf == 1){ factoryIndex = baseIdx; String k = canonicalFactoryList[baseIdx-1] + " (friendly)"; factoryRawCounts.put(k, factoryRawCounts.getOrDefault(k,0)+1); if (factorySamples.get(k).size() < 5) factorySamples.get(k).add(coord(x,y)); }
                                    else if (tf == 2){ factoryIndex = baseIdx + canonicalFactoryList.length; String k = canonicalFactoryList[baseIdx-1] + " (enemy)"; factoryRawCounts.put(k, factoryRawCounts.getOrDefault(k,0)+1); if (factorySamples.get(k).size() < 5) factorySamples.get(k).add(coord(x,y)); }
                                }
                            }

                            if (oreIndex > 0){
                                String oreKey = (oreIndex-1) < canonicalOreList.length ? canonicalOreList[oreIndex-1] : null;
                                if (oreKey != null && oreCounts.containsKey(oreKey)){
                                    oreCounts.put(oreKey, oreCounts.get(oreKey) + 1);
                                    List<Map<String,Integer>> samples = oreSamples.get(oreKey);
                                    if (samples != null && samples.size() < 5) samples.add(coord(x,y));
                                }
                            }
                        }
                    }catch(ThreadDeath td){ throw td; }
                    catch(Throwable t){ playable = 1; oreIndex = 0; factoryIndex = 0; }

                    buffer[basePos] = (byte) playable;
                    buffer[basePos+1] = (byte) built;
                    buffer[basePos+2] = (byte) oreIndex;
                    buffer[basePos+3] = (byte) factoryIndex;
                }
            }

            // build numpy header (v1.0)
            String dict = "{'descr': '<u1', 'fortran_order': False, 'shape': (" + height + ", " + width + ", 4) }";
            byte[] dictBytes = dict.getBytes(StandardCharsets.US_ASCII);
            int initial = dictBytes.length;
            int pad = (16 - ((10 + initial + 1) % 16)) % 16; // ensure (10 + header_len) % 16 == 0, header_len includes newline
            StringBuilder headerBuilder = new StringBuilder();
            headerBuilder.append(dict);
            for (int i=0;i<pad;i++) headerBuilder.append(' ');
            headerBuilder.append('\n');
            byte[] headerBytes = headerBuilder.toString().getBytes(StandardCharsets.US_ASCII);
            int headerLen = headerBytes.length;

            try(FileOutputStream fos = new FileOutputStream(tdTmp.toFile())){
                // magic string
                fos.write(new byte[] {(byte)0x93, 'N','U','M','P','Y'});
                // version 1.0
                fos.write((byte)1); fos.write((byte)0);
                // header length little-endian uint16
                fos.write((byte)(headerLen & 0xFF));
                fos.write((byte)((headerLen >> 8) & 0xFF));
                // header
                fos.write(headerBytes);
                // data
                fos.write(buffer);
            }

            try{ Files.move(tdTmp, tdPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }catch(Exception ex){ Files.move(tdTmp, tdPath, StandardCopyOption.REPLACE_EXISTING); }

        }catch(Throwable t){ Log.err(t); }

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

            dbg.append("  \"oreCounts\": {\n");
            for (int i=0;i<canonicalOreList.length;i++){
                String k = canonicalOreList[i]; dbg.append("    \"" + k + "\": " + oreCounts.getOrDefault(k,0)); if (i < canonicalOreList.length-1) dbg.append(",\n"); else dbg.append("\n");
            }
            dbg.append("  },\n");
            dbg.append("  \"builtCounts\": {\n");
            dbg.append("    \"sharded\": " + builtShardedCount + ",\n");
            dbg.append("    \"crux\": " + builtCruxCount + "\n");
            dbg.append("  },\n");
            // compute total friendly/enemy factories (normalized)
            int totalFriendlyFactories = 0;
            int totalEnemyFactories = 0;
            for (String f : canonicalFactoryList){
                String fk = f + " (friendly)"; totalFriendlyFactories += factoryCountsNormalized.getOrDefault(fk, 0);
                String ek = f + " (enemy)"; totalEnemyFactories += factoryCountsNormalized.getOrDefault(ek, 0);
            }

            dbg.append("  \"factoryTotals\": {\n    \"friendly\": " + totalFriendlyFactories + ",\n    \"enemy\": " + totalEnemyFactories + "\n  },\n");

            dbg.append("  \"factoryCounts\": {\n");
            for (String f : canonicalFactoryList){ String fk = f + " (friendly)"; dbg.append("    \"" + fk + "\": " + factoryCountsNormalized.getOrDefault(fk,0) + ",\n"); }
            for (int i=0;i<canonicalFactoryList.length;i++){ String f = canonicalFactoryList[i]; String ek = f + " (enemy)"; dbg.append("    \"" + ek + "\": " + factoryCountsNormalized.getOrDefault(ek,0)); if (i < canonicalFactoryList.length-1) dbg.append(",\n"); else dbg.append("\n"); }
            dbg.append("  },\n");

            dbg.append("  \"oreSamples\": {\n");
            for (int i=0;i<canonicalOreList.length;i++){
                String k = canonicalOreList[i]; List<Map<String,Integer>> samples = oreSamples.getOrDefault(k, new ArrayList<>());
                dbg.append("    \"" + k + "\": [\n");
                for (int j=0;j<samples.size();j++){ Map<String,Integer> c = samples.get(j); dbg.append("      {\"x\": " + c.get("x") + ", \"y\": " + c.get("y") + "}"); if (j < samples.size()-1) dbg.append(",\n"); else dbg.append("\n"); }
                dbg.append("    ]"); if (i < canonicalOreList.length-1) dbg.append(",\n"); else dbg.append("\n");
            }
            dbg.append("  },\n");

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
        }catch(Throwable t){ Log.err(t); }

        try{ Log.info("TileDetection: scan completed in " + (System.currentTimeMillis()-start) + "ms"); }catch(Throwable ignored){}
    }

    private Map<String,Integer> coord(int x, int y){ Map<String,Integer> m = new HashMap<>(); m.put("x", x); m.put("y", y); return m; }

}
