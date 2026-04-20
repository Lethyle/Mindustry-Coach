package mod;

import arc.Core;
import arc.Events;
import arc.util.Log;
import mindustry.Vars;
import mindustry.game.EventType;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.mod.Mod;
import mindustry.world.Block;
import mindustry.content.Items;
import mindustry.world.Tile;
import mindustry.world.blocks.storage.CoreBlock;

import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Timer;

import java.util.TimerTask;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;


/**
 * Scans the world and writes TileData.npy, TileData_debug.json and TileLegend.json (once).
 *
 * Channel order in output arrays (`TileData.npy`, shape=(height, width, 6), dtype uint8):
 * - Channel 0: Playable flag — 1 = playable tile, 0 = non-playable / wall / none
 * - Channel 1: Friendly core — 0 = none, 1 = friendly core present (detected via instanceof CoreBlock and team)
 * - Channel 2: Enemy core — 0 = none, 1 = enemy core present (detected via instanceof CoreBlock and team)
 * - Channel 3: Built flag — 1 = building present on tile, 0 = no building
 * - Channel 4: Ore index — 0 = none, 1..N = canonical ores (1=copper, 2=lead, ...)
 * - Channel 5: Factory index — 0 = none; 1..M = friendly factory indices; M+1..2M = enemy factory indices
 *
 * This class performs a single-pass tile scan of the loaded world and emits:
 * - `TileData.npy` (binary NumPy array with per-tile bytes)
 * - `TileData_debug.json` (human-readable summary and samples)
 * - `TileLegend.json` (legend for ore & factory indices)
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
            "stone-wall","world-processor","spore-wall","dirt-wall","dacite-wall","ice-wall","snow-wall","dune-wall","regolith-wall","graphitic-wall","yellow-stone-wall","rhyolite-wall","carbon-wall","ferric-stone-wall","beryllic-stone-wall","arkyic-wall","crystalline-stone-wall","red-ice-wall","red-stone-wall","red-diamond-wall","sand-wall","salt-wall","shrubs","shale-wall","dark-metal","metal-wall-1","metal-wall-2","metal-wall-3","colored-wall","spore-pine","snow-pine","pine","white-tree","white-tree-dead","crystal-cluster","vibrant-crystal-cluster","large-crystal-cluster","crystal-blocks","crystal-orbs"
    };
    private final Set<String> terrainWalls = new HashSet<>();

    // factory sizes
    private final Map<String, Integer> hardcodedFactorySizes = new HashMap<>();

    // worker
    private final Map<String, Integer> overlayToOreIndex = new HashMap<>();
    private final Map<Block, Integer> factoryIndexMap = new HashMap<>();
    // core size mapping: block name -> tile area
    private final Map<String, Integer> coreSizeMap = new HashMap<>();
    private final ExecutorService scanExecutor = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "TileDetection-Worker"); t.setDaemon(true); return t; });
    private volatile Future<?> currentScanFuture = null;

    public TileDetection(){
        // prepare terrain wall names (include large- variants. I'm lazy.)
        for (String s : terrainWallsBase){
            terrainWalls.add(s);
            terrainWalls.add("large-" + s);
        }

        hardcodedFactorySizes.put("graphite-press",2); hardcodedFactorySizes.put("multi-press",3); hardcodedFactorySizes.put("silicon-smelter",2); hardcodedFactorySizes.put("silicon-crucible",3); hardcodedFactorySizes.put("kiln",2); hardcodedFactorySizes.put("plastanium-compressor",2); hardcodedFactorySizes.put("phase-weaver",2); hardcodedFactorySizes.put("surge-smelter",3); hardcodedFactorySizes.put("cryofluid-mixer",2); hardcodedFactorySizes.put("pyratite-mixer",2); hardcodedFactorySizes.put("blast-mixer",2); hardcodedFactorySizes.put("melter",1); hardcodedFactorySizes.put("separator",2); hardcodedFactorySizes.put("disassembler",3); hardcodedFactorySizes.put("spore-press",2); hardcodedFactorySizes.put("pulverizer",1); hardcodedFactorySizes.put("coal-centrifuge",2);

        // core sizes (side length). normalization uses size*size to get tile area
        coreSizeMap.put("core-shard", 3);
        coreSizeMap.put("core-foundation", 4);
        coreSizeMap.put("core-nucleus", 5);
        coreSizeMap.put("core-bastion", 3);
        coreSizeMap.put("core-citadel", 4);
        coreSizeMap.put("core-acropolis", 5);

        // attempt to write legend once
        writeLegendOnce();

        // initialize static resources
        buildStaticCaches();
        // build overlay->ore index map once for O(1) ore detection
        buildOverlayMap();

        // When a world is loaded start the scanning loop
        Events.on(WorldLoadEvent.class, e -> {
            runInitialAndSchedule();
            buildStaticCaches();
        });

        // If player returns to menu, cancel periodic scans
        Events.on(EventType.StateChangeEvent.class, e -> {
            if (e.to == mindustry.core.GameState.State.menu) cancelPeriodic("returned-to-menu");
        });

        // instantiate helper that handles TileCheck requests (reads files and writes TileChecks.json)
        new CheckTiles();
    }

    // --- File helpers ---------------------------------------------------
    private Path scriptsPath(){
        // write files into the mod directory
        return Paths.get(Vars.modDirectory.path());
    }

    private boolean safeWrite(String filename, String content){
        Path dir = scriptsPath();
        try {
            if (!Files.exists(dir)) Files.createDirectories(dir);
            Path target = dir.resolve(filename);
            Path tmp = dir.resolve(filename + ".tmp");
            Files.write(tmp, content.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException ex) {
                // fallback to non-atomic replace
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException ioe) {
            Log.err("safeWrite failed for " + filename + ": " + ioe);
            return false;
        }
    }

    // --- Legend (written once) -----------------------------------------
    private void writeLegendOnce(){
        if (legendWritten) return;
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

        // Build a mapping from Block -> canonical factory index (0-based)
        factoryIndexMap.clear();
        // name -> index map for quick lookup
        Map<String,Integer> nameToIndex = new HashMap<>();
        for (int i = 0; i < canonicalFactoryList.length; i++) nameToIndex.put(canonicalFactoryList[i], i);

        // iterate all registered blocks and map matching names
        for (Block b : Vars.content.blocks()){
            if (b == null || b.name == null) continue;
            Integer idx = nameToIndex.get(b.name);
            if (idx != null) factoryIndexMap.put(b, idx);
        }
    }

    private void buildOverlayMap(){
        overlayToOreIndex.clear();
        for (int i = 0; i < canonicalOreList.length; i++){
            overlayToOreIndex.put("ore-" + canonicalOreList[i], i + 1);
        }
    }

    private String getBlockName(Block b){
        if (b == null) return null;
        if (b.name != null) return b.name;
        return b.toString();
    }

    // --- Scheduling -----------------------------------------------------
    private void runInitialAndSchedule(){
        // If already running, ignore
        if (timerRef != null) return;
        // create as a daemon timer thread so it cannot keep the JVM alive after shutdown
        timerRef = new Timer("TileDetection-Scheduler", true);

        // Immediate scan on the main thread
        runScheduledScan();
    }

    private void runScheduledScan(){
        if (Vars.world == null || Vars.world.width() == 0){
            noWorldMisses++;
            if (noWorldMisses >= noWorldThreshold){ cancelPeriodic("no-world"); }
            return;
        }
        noWorldMisses = 0;
        // ensure single scan at a time and run scan in background
        if (scanRunning) return;
        // start background scan (snapshots are taken on main thread)
        startBackgroundScan();
    }

    private void cancelPeriodic(String reason){
        if (timerRef != null){ timerRef.cancel(); timerRef = null; }
        if (currentScanFuture != null) currentScanFuture.cancel(true);
        scanRunning = false;
        Log.info("TileDetection: periodic scans cancelled: " + (reason == null ? "manual" : reason));
    }

    private void startBackgroundScan(){
        if (Vars.world == null) return;
        final int width = Vars.world.width();
        final int height = Vars.world.height();
        if (width <= 0 || height <= 0) return;
        scanRunning = true;

        // submit analysis to background thread - process tiles directly
        currentScanFuture = scanExecutor.submit(() -> {
            try{
                analyzeAndWrite(width, height);
            } finally {
                scanRunning = false;
                currentScanFuture = null;
                // schedule next run 1s after finish
                if (timerRef != null) timerRef.schedule(new TimerTask(){ public void run(){ Core.app.post(() -> runScheduledScan()); } }, 1000L);
            }
        });
    }

    private void analyzeAndWrite(int width, int height){
        if (Thread.currentThread().isInterrupted()) return;
        final long start = System.currentTimeMillis();

        // prepare counts
        int[] oreCounts = new int[canonicalOreList.length];

        // factory counts as primitive arrays for performance (index matches canonicalFactoryList order)
        int[] factoryFriendlyCounts = new int[canonicalFactoryList.length];
        int[] factoryEnemyCounts = new int[canonicalFactoryList.length];

        final long[] scannedTilesRef = new long[]{0};
        final Map<String,Integer> coreFriendlyTileCounts = new HashMap<>();
        final Map<String,Integer> coreEnemyTileCounts = new HashMap<>();
        final int[] builtShardedRef = new int[]{0};
        final int[] builtCruxRef = new int[]{0};
        // cache player team once per scan for efficiency
        final Object playerTeam = Vars.player.team();

        // write TileData.npy (NumPy v1.0, dtype '<u1', shape=(height, width, 6))
        Path tdPath = scriptsPath().resolve("TileData.npy");
        Path tdTmp = scriptsPath().resolve("TileData.npy.tmp");

        try {
            if (!Files.exists(scriptsPath())) Files.createDirectories(scriptsPath());

            int totalBytes = width * height * 6;
            byte[] buffer = new byte[totalBytes];
            int[] tileOut = new int[6];

        final long coreStart = System.currentTimeMillis();

        for (int y=0;y<height;y++){
            for (int x=0;x<width;x++){
                // flip Y axis for output
                int writeY = (height - 1) - y;
                int writeIdx = writeY * width + x;
                int basePos = writeIdx * 6;

                Tile t = Vars.world.tile(x,y);
                if (t != null) {

                    // default per-tile values (channels: playable, friendly-core, enemy-core, built, ore, factory)
                    tileOut[0] = 1;
                    tileOut[1] = 0;
                    tileOut[2] = 0;
                    tileOut[3] = 0;
                    tileOut[4] = 0;
                    tileOut[5] = 0;

                    if (!(t.block() == null && t.floor() == null && t.overlay() == null)){
                        // process tile and update shared maps/counters (core counts passed through)
                        processSingleTile(t, x, y, tileOut, oreCounts, factoryFriendlyCounts, factoryEnemyCounts, builtShardedRef, builtCruxRef, scannedTilesRef, coreFriendlyTileCounts, coreEnemyTileCounts, playerTeam);
                    }
                }

                buffer[basePos] = (byte) tileOut[0];
                buffer[basePos+1] = (byte) tileOut[1];
                buffer[basePos+2] = (byte) tileOut[2];
                buffer[basePos+3] = (byte) tileOut[3];
                buffer[basePos+4] = (byte) tileOut[4];
                buffer[basePos+5] = (byte) tileOut[5];
            }
        }

        final long coreEnd = System.currentTimeMillis();
        Log.info("TileDetection: Core loop completed in " + (coreEnd - coreStart) + "ms");

            // delegate .npy serialization and atomic move to helper
            writeNpyFile(tdTmp, tdPath, buffer, height, width);
        } catch (IOException ioe) {
            Log.err("TileDetection: I/O error while writing TileData.npy: " + ioe);
        }
        // compute normalized factory counts and write debug file
        Map<String,Integer> factoryCountsNormalized = normalizeFactoryCounts(factoryFriendlyCounts, factoryEnemyCounts);

        // normalize core tile counts by core sizes (use area = size*size) and sum to get real core counts
        int normalizedFriendlyCores = 0;
        for (Map.Entry<String,Integer> e : coreFriendlyTileCounts.entrySet()){
            int tiles = e.getValue();
            int size = coreSizeMap.getOrDefault(e.getKey(), 1);
            int area = size * size;
            normalizedFriendlyCores += (tiles / area);
        }
        int normalizedEnemyCores = 0;
        for (Map.Entry<String,Integer> e : coreEnemyTileCounts.entrySet()){
            int tiles = e.getValue();
            int size = coreSizeMap.getOrDefault(e.getKey(), 1);
            int area = size * size;
            normalizedEnemyCores += (tiles / area);
        }

        // build debug JSON and write (samples removed)
        String dbg = buildDebugJson(width, height, scannedTilesRef[0], normalizedFriendlyCores, normalizedEnemyCores, oreCounts, builtShardedRef[0], builtCruxRef[0], factoryCountsNormalized);

        safeWrite("TileData_debug.json", dbg);

        Log.info("TileDetection: Scan + file output completed in " + (System.currentTimeMillis()-start) + "ms");
    }

    // --- Extracted helpers -------------------------------------------------
    private void processSingleTile(Tile t, int x, int y, int[] out,
                                   int[] oreCounts,
                                   int[] factoryFriendlyCounts,
                                   int[] factoryEnemyCounts,
                                   int[] builtShardedRef,
                                   int[] builtCruxRef,
                                   long[] scannedTilesRef,
                                   Map<String,Integer> coreFriendlyTileCounts,
                                   Map<String,Integer> coreEnemyTileCounts,
                                   final Object playerTeam){
        Block block = t.block();
        Block floor = t.floor();
        Block overlay = t.overlay();

        scannedTilesRef[0]++;

        // Core detection: only consider tiles with an existing build object.
        // If the building block is a CoreBlock, mark friendly/enemy core channels accordingly.
        if (t.build != null && t.build.block instanceof CoreBlock) {
            boolean friendlyCore = t.build.team == playerTeam;
            Block buildingBlock = t.build.block;
            String coreName = (buildingBlock != null && buildingBlock.name != null) ? buildingBlock.name : getBlockName(buildingBlock);
            if (friendlyCore) {
                out[1] = 1; out[2] = 0;
                coreFriendlyTileCounts.put(coreName, coreFriendlyTileCounts.getOrDefault(coreName, 0) + 1);
            } else {
                out[1] = 0; out[2] = 1;
                coreEnemyTileCounts.put(coreName, coreEnemyTileCounts.getOrDefault(coreName, 0) + 1);
            }
        } else {
            out[1] = 0; out[2] = 0;
        }

        // Built detection moved to channel 3 (was channel 2 previously)
        if (t.build != null) {
            out[3] = 1;
        } else {
            out[3] = 0;
        }

        // block name lookup (direct)
        String blockKey = null;
        if (block != null) {
            String bn = getBlockName(block);
            blockKey = (bn != null) ? bn : block.toString();
        }

        // terrain walls override: treat as non-playable / no-ore (preserve built/core behavior)
        if (blockKey != null && terrainWalls.contains(blockKey)){
            out[0] = 0; out[4] = 0; out[5] = 0;
        } else {
            // ore detection: O(1) lookup using precomputed map based on overlay.name
            String overlayName = (overlay != null && overlay.name != null) ? overlay.name : null;
            out[4] = overlayToOreIndex.getOrDefault(overlayName, 0);
            // strict fallback for sand: if overlay yields no ore, detect sand via floor.itemDrop
            if (out[4] == 0) {
                if (floor.itemDrop != null && floor.itemDrop == Items.sand) {
                    out[4] = 4; // canonicalOreList index for "sand" is 4 (1-based)
                }
            }

            // factory detection using precomputed Block -> index map for O(1) lookup
            if (t.build != null) {
                Block buildingBlock = t.build.block;
                Integer idx = (buildingBlock != null) ? factoryIndexMap.get(buildingBlock) : null;
                if (idx != null) {
                    int fi = idx.intValue();
                    int baseIdx = fi + 1;
                    boolean friendly = t.build.team == playerTeam;
                    if (friendly) {
                        out[5] = baseIdx;
                        factoryFriendlyCounts[fi]++;
                    } else {
                        out[5] = baseIdx + canonicalFactoryList.length;
                        factoryEnemyCounts[fi]++;
                    }
                }
            }
        }

        if (out[4] > 0){
            int oi = out[4] - 1;
            if (oi >= 0 && oi < oreCounts.length){
                oreCounts[oi]++;
            }
        }
    }

    private void writeNpyFile(Path tdTmp, Path tdPath, byte[] buffer, int height, int width) throws IOException{
        // build numpy header (v1.0)
        String dict = "{'descr': '<u1', 'fortran_order': False, 'shape': (" + height + ", " + width + ", 6) }";
        byte[] dictBytes = dict.getBytes(StandardCharsets.US_ASCII);
        int initial = dictBytes.length;
        int pad = (16 - ((10 + initial + 1) % 16)) % 16; // ensure (10 + header_len) % 16 == 0, header_len includes newline
        StringBuilder headerBuilder = new StringBuilder();
        headerBuilder.append(dict);
        for (int i=0;i<pad;i++) headerBuilder.append(' ');
        headerBuilder.append('\n');
        byte[] headerBytes = headerBuilder.toString().getBytes(StandardCharsets.US_ASCII);
        int headerLen = headerBytes.length;

        try (FileOutputStream fos = new FileOutputStream(tdTmp.toFile())){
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

        try {
            Files.move(tdTmp, tdPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            Files.move(tdTmp, tdPath, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private Map<String,Integer> normalizeFactoryCounts(int[] friendlyCounts, int[] enemyCounts){
        Map<String,Integer> factoryCountsNormalized = new HashMap<>();
        for (int i = 0; i < canonicalFactoryList.length; i++){
            String f = canonicalFactoryList[i];
            String fk = f + " (friendly)";
            int rawF = (friendlyCounts != null && i < friendlyCounts.length) ? friendlyCounts[i] : 0;
            int size = hardcodedFactorySizes.getOrDefault(f,1);
            int normalized = Math.round((float)rawF / (size * size));
            factoryCountsNormalized.put(fk, normalized);

            String ek = f + " (enemy)";
            int rawE = (enemyCounts != null && i < enemyCounts.length) ? enemyCounts[i] : 0;
            int normalizedE = Math.round((float)rawE / (size * size));
            factoryCountsNormalized.put(ek, normalizedE);
        }
        return factoryCountsNormalized;
    }

    private String buildDebugJson(int width, int height, long scannedTiles, int coreFriendlyCount, int coreEnemyCount, int[] oreCounts, int builtShardedCount, int builtCruxCount, Map<String,Integer> factoryCountsNormalized){
        StringBuilder dbg = new StringBuilder();
        dbg.append("{\n");
        dbg.append("  \"mapSize\": {\n    \"width\": " + width + ",\n    \"height\": " + height + "\n  },\n");
        dbg.append("  \"totalTiles\": " + (width * height) + ",\n");
        dbg.append("  \"scannedTiles\": " + scannedTiles + ",\n");
        dbg.append("  \"coreCounts\": {\n    \"friendly\": " + coreFriendlyCount + ",\n    \"enemy\": " + coreEnemyCount + "\n  },\n");

        dbg.append("  \"oreCounts\": {\n");
        for (int i=0;i<canonicalOreList.length;i++){
            String k = canonicalOreList[i];
            int cnt = (oreCounts != null && i < oreCounts.length) ? oreCounts[i] : 0;
            dbg.append("    \"" + k + "\": " + cnt);
            if (i < canonicalOreList.length-1) dbg.append(",\n"); else dbg.append("\n");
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
        dbg.append("  }\n");

        dbg.append("}\n");

        return dbg.toString();
    }
}
