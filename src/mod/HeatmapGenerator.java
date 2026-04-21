package mod;

import arc.util.Log;
import mindustry.Vars;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.BitSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads TileData.npy and computes a heatmap for drill placement based on:
 * - ore channel (channel 1)
 * - friendly core channel (channel 3)
 * - built channel (channel 5)
 *
 * Algorithm (per user):
 * - base value = 1
 * - if no ore or built -> value = 0
 * - compute distance from friendly core (centroid of core tiles)
 * - normalizedDistance = (distance / sqrt(width^2 + height^2)) * 0.99
 * - final = clamp(base - normalizedDistance, 0, 1)
 * - find tile with highest final value and label it
 */
public class HeatmapGenerator {

    // Public result fields for rendering and state
    // Each entry is a top-left `{x,y}` coordinate for a 2x2 placement
    public static final List<int[]> placements = Collections.synchronizedList(new ArrayList<>());
    public static boolean hasResult = false;

    // When a vein is selected we anchor on a tile index so subsequent runs
    // continue focusing on the same vein until it's fully covered.
    private static int selectedVeinAnchor = -1; // tile index (y*width + x)
    private static int selectedVeinOreType = 0;

    private static class Vein {
        int oreType;
        List<Integer> tiles = new ArrayList<>();
        double centroidX;
        double centroidY;
    }

    private static class Placement {
        int x,y;
        BitSet covers; // bits indexed by vein-local tile index
        int[] tiles; // physical tile indices (p00,p10,p01,p11)
        Placement(int x,int y, BitSet c, int[] tiles){ this.x=x; this.y=y; this.covers=c; this.tiles = tiles; }
    }

    public static void generateAndLabel(){
        // clear previous transient result; we'll set hasResult=true only when placements exist
        hasResult = false;
        placements.clear();

        Path npy = Paths.get(Vars.modDirectory.path()).resolve("TileData.npy");
        if (!Files.exists(npy)){
            Log.warn("Heatmap: TileData.npy not found: " + npy.toAbsolutePath());
            return;
        }

        try {
            byte[] all = Files.readAllBytes(npy);
            if (all.length < 10) {
                Log.err("Heatmap: file too small");
                return;
            }
            // verify magic
            if ((all[0] & 0xFF) != 0x93 || all[1] != 'N' || all[2] != 'U' || all[3] != 'M' || all[4] != 'P' || all[5] != 'Y'){
                Log.err("Heatmap: not a .npy file (magic mismatch)");
                return;
            }
            int headerLen = (all[8] & 0xFF) | ((all[9] & 0xFF) << 8);
            String header = new String(all, 10, headerLen, StandardCharsets.US_ASCII);

            Pattern p = Pattern.compile("'shape'\s*:\s*\\(\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)\\s*\\)");
            Matcher m = p.matcher(header);
            if (!m.find()){
                Log.err("Heatmap: failed to parse header shape: " + header);
                return;
            }
            int height = Integer.parseInt(m.group(1));
            int width = Integer.parseInt(m.group(2));
            int channels = Integer.parseInt(m.group(3));
            if (channels < 6){
                Log.warn("Heatmap: unexpected channel count: " + channels + " (expect >=6)");
            }

            int dataOffset = 10 + headerLen;
            int expected = height * width * channels;
            if (all.length < dataOffset + expected){
                Log.err("Heatmap: file truncated (expected data bytes: " + expected + ")");
                return;
            }

            // store per-tile channels in arrays indexed by tileY*width + tileX
            byte[] ore = new byte[width * height]; // ore type index (0=no ore)
            byte[] built = new byte[width * height];
            byte[] friendly = new byte[width * height];

            for (int row = 0; row < height; row++){
                for (int col = 0; col < width; col++){
                    int base = dataOffset + ((row * width + col) * channels);
                    int oreVal = all[base + 1] & 0xFF;
                    int friendlyVal = all[base + 3] & 0xFF;
                    int builtVal = all[base + 5] & 0xFF;
                    // writer flipped Y when writing; convert back to world tile Y
                    int tileX = col;
                    int tileY = (height - 1) - row;
                    int pos = tileY * width + tileX;
                    ore[pos] = (byte)oreVal;
                    built[pos] = (byte)builtVal;
                    friendly[pos] = (byte)friendlyVal;
                }
            }

            // compute friendly core centroid
            double sumx = 0, sumy = 0; int coreCount = 0;
            for (int ty = 0; ty < height; ty++){
                for (int tx = 0; tx < width; tx++){
                    int pos = ty * width + tx;
                    if ((friendly[pos] & 0xFF) > 0){ sumx += tx; sumy += ty; coreCount++; }
                }
            }
            if (coreCount == 0){
                Log.warn("Heatmap: no friendly core tiles found");
                return;
            }
            double coreX = sumx / coreCount;
            double coreY = sumy / coreCount;

            double maxDist = Math.sqrt((double)width * width + (double)height * height);

            // --- Step 1: identify veins (connected components of same ore type, 4-neighbors)
            int total = width * height;
            boolean[] visited = new boolean[total];
            List<Vein> veins = new ArrayList<>();
            int[] dx = new int[]{1,-1,0,0};
            int[] dy = new int[]{0,0,1,-1};

            for (int pos = 0; pos < total; pos++){
                int oreType = ore[pos] & 0xFF;
                if (oreType == 0) continue;
                if (visited[pos]) continue;
                // BFS
                Vein v = new Vein(); v.oreType = oreType;
                Deque<Integer> q = new ArrayDeque<>();
                q.add(pos); visited[pos] = true;
                double sx = 0, sy = 0; int count = 0;
                while (!q.isEmpty()){
                    int cur = q.removeFirst();
                    v.tiles.add(cur);
                    int cx = cur % width; int cy = cur / width;
                    sx += cx; sy += cy; count++;
                    for (int di = 0; di < 4; di++){
                        int nx = cx + dx[di];
                        int ny = cy + dy[di];
                        if (nx < 0 || nx >= width || ny < 0 || ny >= height) continue;
                        int npos = ny * width + nx;
                        if (visited[npos]) continue;
                        if ((ore[npos] & 0xFF) != oreType) continue;
                        visited[npos] = true;
                        q.add(npos);
                    }
                }
                v.centroidX = sx / count;
                v.centroidY = sy / count;
                veins.add(v);
            }

            if (veins.isEmpty()){
                Log.info("Heatmap: no ore veins found");
                return;
            }

            // quick mapping: pos -> vein index
            int[] posToVein = new int[total]; for (int i=0;i<total;i++) posToVein[i] = -1;
            int maxVeinSize = 0;
            for (int vi = 0; vi < veins.size(); vi++){
                Vein v = veins.get(vi);
                if (v.tiles.size() > maxVeinSize) maxVeinSize = v.tiles.size();
                for (int posi : v.tiles) posToVein[posi] = vi;
            }

            int targetVeinIndex = -1;
            // If we previously selected a vein anchor, try to keep focusing it
            if (selectedVeinAnchor >= 0 && selectedVeinAnchor < total){
                int vi = posToVein[selectedVeinAnchor];
                if (vi >= 0){
                    targetVeinIndex = vi;
                } else {
                    // anchor lost (ore mined) - clear anchor so we can pick a new vein
                    selectedVeinAnchor = -1; selectedVeinOreType = 0;
                }
            }

            // choose a target vein if no anchored one
            if (targetVeinIndex == -1){
                double bestScore = Double.NEGATIVE_INFINITY;
                for (int vi = 0; vi < veins.size(); vi++){
                    Vein v = veins.get(vi);
                    double dxv = v.centroidX - coreX;
                    double dyv = v.centroidY - coreY;
                    double dist = Math.sqrt(dxv*dxv + dyv*dyv);
                    double distNorm = dist / maxDist;
                        // simple heuristic: prefer veins closer to core (do NOT weight by vein size)
                        double score = -distNorm;
                    if (score > bestScore){ bestScore = score; targetVeinIndex = vi; }
                }
                if (targetVeinIndex == -1){
                    Log.warn("Heatmap: failed to pick a target vein");
                    return;
                }
                // anchor on a tile from the chosen vein so we keep focusing it
                selectedVeinAnchor = veins.get(targetVeinIndex).tiles.get(0);
                selectedVeinOreType = veins.get(targetVeinIndex).oreType;
            }

            Vein target = veins.get(targetVeinIndex);

            // Step 3.1: generate all valid 2x2 placements that cover at least one vein tile
            int veinSize = target.tiles.size();
            int[] veinPosToIndex = new int[total]; for (int i=0;i<total;i++) veinPosToIndex[i] = -1;
            for (int i = 0; i < veinSize; i++) veinPosToIndex[target.tiles.get(i)] = i;

            List<Placement> candidates = new ArrayList<>();
            for (int ty = 0; ty < height - 1; ty++){
                for (int tx = 0; tx < width - 1; tx++){
                    int p00 = ty * width + tx;
                    int p10 = ty * width + (tx + 1);
                    int p01 = (ty + 1) * width + tx;
                    int p11 = (ty + 1) * width + (tx + 1);
                    // skip if any built
                    if (((built[p00] & 0xFF) == 1) || ((built[p10] & 0xFF) == 1) || ((built[p01] & 0xFF) == 1) || ((built[p11] & 0xFF) == 1)) continue;
                    BitSet cov = new BitSet(veinSize);
                    int idx;
                    idx = veinPosToIndex[p00]; if (idx >= 0) cov.set(idx);
                    idx = veinPosToIndex[p10]; if (idx >= 0) cov.set(idx);
                    idx = veinPosToIndex[p01]; if (idx >= 0) cov.set(idx);
                    idx = veinPosToIndex[p11]; if (idx >= 0) cov.set(idx);
                    if (cov.isEmpty()) continue; // must cover at least one vein tile
                    candidates.add(new Placement(tx, ty, cov, new int[]{p00,p10,p01,p11}));
                }
            }

            if (candidates.isEmpty()){
                Log.info("Heatmap: no valid 2x2 placements for target vein (oreType=" + target.oreType + ")");
                // keep anchor so we keep trying on future scans
                hasResult = false; return;
            }

            // Step 3.2: greedy coverage to minimize number of placements
            BitSet fullUncovered = new BitSet(veinSize);
            fullUncovered.set(0, veinSize);
            BitSet uncovered = (BitSet) fullUncovered.clone();
            List<Placement> solution = new ArrayList<>();
            List<Placement> avail = new ArrayList<>(candidates);
            // track used physical tiles to prevent overlapping placements
            BitSet usedTiles = new BitSet(total);
            while (uncovered.cardinality() > 0){
                int bestIdx = -1; int bestCov = 0;
                for (int i = 0; i < avail.size(); i++){
                    Placement pl = avail.get(i);
                    // skip if this placement would overlap already selected physical tiles
                    boolean conflict = false;
                    for (int tpos : pl.tiles){ if (usedTiles.get(tpos)) { conflict = true; break; } }
                    if (conflict) continue;
                    BitSet tmp = (BitSet) pl.covers.clone();
                    tmp.and(uncovered);
                    int cov = tmp.cardinality();
                    if (cov > bestCov){ bestCov = cov; bestIdx = i; }
                }
                if (bestIdx == -1) break; // no non-overlapping candidate can cover remaining tiles
                Placement choice = avail.remove(bestIdx);
                solution.add(choice);
                // mark physical tiles as used
                for (int tpos : choice.tiles) usedTiles.set(tpos);
                uncovered.andNot(choice.covers);
            }

            int remaining = uncovered.cardinality();
            if (remaining > 0){
                if (target.oreType == 4) {
                    // For sand veins, do NOT run the exact/backtracking simulation - fall back to overlapping greedy
                    Log.info("Heatmap: skipping exact non-overlapping search for sand vein; using overlapping greedy");
                    uncovered = (BitSet) fullUncovered.clone();
                    solution.clear();
                    avail = new ArrayList<>(candidates);
                    while (uncovered.cardinality() > 0){
                        int bestI = -1; int bestC = 0;
                        for (int i = 0; i < avail.size(); i++){
                            BitSet tmp = (BitSet) avail.get(i).covers.clone();
                            tmp.and(uncovered);
                            int cov = tmp.cardinality();
                            if (cov > bestC){ bestC = cov; bestI = i; }
                        }
                        if (bestI == -1) break;
                        Placement ch = avail.remove(bestI);
                        solution.add(ch);
                        uncovered.andNot(ch.covers);
                    }
                    remaining = uncovered.cardinality();
                    if (remaining == 0) selectedVeinAnchor = -1; // fully covered
                } else {
                    // Try an exact search for a non-overlapping cover (backtracking with limit)
                    int maxNodes = 200000; // safety cap
                    List<Integer> exact = findNonOverlappingCover(candidates, veinSize, total, fullUncovered, maxNodes);
                    if (exact != null){
                        // build solution from exact indices
                        solution.clear();
                        for (int ci : exact) solution.add(candidates.get(ci));
                        remaining = 0;
                        Log.info("Heatmap: exact non-overlapping cover found with " + solution.size() + " placements");
                        selectedVeinAnchor = -1; selectedVeinOreType = 0;
                    } else {
                        Log.warn("Heatmap: unable to find non-overlapping cover; falling back to overlapping greedy to guarantee coverage");
                        // fallback to overlapping-greedy to ensure all tiles are covered
                        uncovered = (BitSet) fullUncovered.clone();
                        solution.clear();
                        avail = new ArrayList<>(candidates);
                        while (uncovered.cardinality() > 0){
                            int bestI = -1; int bestC = 0;
                            for (int i = 0; i < avail.size(); i++){
                                BitSet tmp = (BitSet) avail.get(i).covers.clone();
                                tmp.and(uncovered);
                                int cov = tmp.cardinality();
                                if (cov > bestC){ bestC = cov; bestI = i; }
                            }
                            if (bestI == -1) break;
                            Placement ch = avail.remove(bestI);
                            solution.add(ch);
                            uncovered.andNot(ch.covers);
                        }
                        remaining = uncovered.cardinality();
                        if (remaining == 0) selectedVeinAnchor = -1; // fully covered
                    }
                }
            } else {
                // fully covered by non-overlapping greedy
                selectedVeinAnchor = -1; selectedVeinOreType = 0;
                Log.info("Heatmap: fully covered vein with " + solution.size() + " placements");
            }

            

            // publish placements (top-left coordinates) in a thread-safe manner
            synchronized (placements){
                placements.clear();
                for (Placement s : solution){ placements.add(new int[]{s.x, s.y}); }
                hasResult = !placements.isEmpty();
            }

        } catch (IOException ioe){
            Log.err("Heatmap: I/O error reading TileData.npy", ioe);
        }
    }

    // Attempt to find a non-overlapping cover of all vein tiles using available 2x2 placements.
    // Returns a list of candidate indices (indices into `candidates`) that form a disjoint cover,
    // or null if no cover is found within `maxNodes` search nodes.
    private static List<Integer> findNonOverlappingCover(List<Placement> candidates, int veinSize, int total, BitSet initialUncovered, int maxNodes){
        if (candidates == null || candidates.isEmpty()) return null;
        // build tile -> candidate index lists
        List<List<Integer>> tileToCandidates = new ArrayList<>(veinSize);
        for (int i=0;i<veinSize;i++) tileToCandidates.add(new ArrayList<>());
        for (int ci = 0; ci < candidates.size(); ci++){
            BitSet cov = candidates.get(ci).covers;
            for (int b = cov.nextSetBit(0); b >= 0; b = cov.nextSetBit(b+1)){
                tileToCandidates.get(b).add(ci);
            }
        }

        final int[] nodes = new int[]{0};

        class Solver {
            boolean dfs(BitSet uncovered, BitSet usedPhysical, List<Integer> sol){
                if (++nodes[0] > maxNodes) return false;
                if (uncovered.cardinality() == 0) return true;

                // pick uncovered tile with fewest non-conflicting candidates
                int bestTile = -1; int bestOptions = Integer.MAX_VALUE;
                for (int t = uncovered.nextSetBit(0); t >= 0; t = uncovered.nextSetBit(t+1)){
                    List<Integer> candList = tileToCandidates.get(t);
                    int opts = 0;
                    for (int ci : candList){
                        // check candidate physical conflict
                        boolean conflict = false;
                        for (int p : candidates.get(ci).tiles){ if (usedPhysical.get(p)) { conflict = true; break; } }
                        if (!conflict) opts++;
                    }
                    if (opts == 0) return false; // this tile cannot be covered now
                    if (opts < bestOptions){ bestOptions = opts; bestTile = t; }
                }

                // build ordered candidate list for bestTile, sorted by how many uncovered tiles they cover (desc)
                List<Integer> options = new ArrayList<>();
                for (int ci : tileToCandidates.get(bestTile)){
                    boolean conflict = false;
                    for (int p : candidates.get(ci).tiles){ if (usedPhysical.get(p)) { conflict = true; break; } }
                    if (!conflict) options.add(ci);
                }
                Collections.sort(options, (a,b) -> {
                    BitSet ba = (BitSet) candidates.get(a).covers.clone(); ba.and(uncovered); int ca = ba.cardinality();
                    BitSet bb = (BitSet) candidates.get(b).covers.clone(); bb.and(uncovered); int cb = bb.cardinality();
                    return Integer.compare(cb, ca);
                });

                for (int ci : options){
                    // try candidate ci
                    BitSet usedNext = (BitSet) usedPhysical.clone();
                    for (int p : candidates.get(ci).tiles) usedNext.set(p);
                    BitSet uncoveredNext = (BitSet) uncovered.clone();
                    uncoveredNext.andNot(candidates.get(ci).covers);
                    sol.add(ci);
                    if (dfs(uncoveredNext, usedNext, sol)) return true;
                    sol.remove(sol.size()-1);
                }

                return false;
            }
        }

        List<Integer> solution = new ArrayList<>();
        boolean ok = new Solver().dfs((BitSet) initialUncovered.clone(), new BitSet(total), solution);
        if (ok) return solution; else return null;
    }
}
