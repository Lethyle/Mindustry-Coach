/*
 * Map game blocks to the identifiers used by world scans.
 *
 * Referenced by MiningDemand, TileClassifier, WorldScanner.
 */
package mod.world;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import mindustry.Vars;
import mindustry.world.Block;

public final class BlockRegistry {
    public static final String[] canonicalOreList = { "copper", "lead", "coal", "sand", "scrap", "titanium", "thorium",
            "beryllium", "tungsten" };
    public static final String[] canonicalFactoryList = { "graphite-press", "multi-press", "silicon-smelter",
            "silicon-crucible", "kiln", "plastanium-compressor", "phase-weaver", "surge-smelter", "cryofluid-mixer",
            "pyratite-mixer", "blast-mixer", "melter", "separator", "disassembler", "spore-press", "pulverizer",
            "coal-centrifuge" };

    static final String[] terrainWallsBase = new String[] { "stone-wall", "world-processor", "spore-wall", "dirt-wall",
            "dacite-wall", "ice-wall", "snow-wall", "dune-wall", "regolith-wall", "graphitic-wall", "yellow-stone-wall",
            "rhyolite-wall", "carbon-wall", "ferric-stone-wall", "beryllic-stone-wall", "arkyic-wall",
            "crystalline-stone-wall", "red-ice-wall", "red-stone-wall", "red-diamond-wall", "sand-wall", "salt-wall",
            "shrubs", "shale-wall", "dark-metal", "metal-wall-1", "metal-wall-2", "metal-wall-3", "colored-wall",
            "spore-pine", "snow-pine", "pine", "white-tree", "white-tree-dead", "crystal-cluster",
            "vibrant-crystal-cluster", "large-crystal-cluster", "crystal-blocks", "crystal-orbs" };
    static final Set<String> terrainWalls = new HashSet<>();

    // factory sizes
    static final Map<String, Integer> hardcodedFactorySizes = new HashMap<>();

    // Block lookups
    final Map<Block, Integer> factoryIndexMap = new HashMap<>();
    // core size mapping: block name -> tile area
    static final Map<String, Integer> coreSizeMap = new HashMap<>();
    static {
        for (String s : terrainWallsBase) {
            terrainWalls.add(s);
            terrainWalls.add("large-" + s);
        }

        hardcodedFactorySizes.put("graphite-press", 2);
        hardcodedFactorySizes.put("multi-press", 3);
        hardcodedFactorySizes.put("silicon-smelter", 2);
        hardcodedFactorySizes.put("silicon-crucible", 3);
        hardcodedFactorySizes.put("kiln", 2);
        hardcodedFactorySizes.put("plastanium-compressor", 2);
        hardcodedFactorySizes.put("phase-weaver", 2);
        hardcodedFactorySizes.put("surge-smelter", 3);
        hardcodedFactorySizes.put("cryofluid-mixer", 2);
        hardcodedFactorySizes.put("pyratite-mixer", 2);
        hardcodedFactorySizes.put("blast-mixer", 2);
        hardcodedFactorySizes.put("melter", 1);
        hardcodedFactorySizes.put("separator", 2);
        hardcodedFactorySizes.put("disassembler", 3);
        hardcodedFactorySizes.put("spore-press", 2);
        hardcodedFactorySizes.put("pulverizer", 1);
        hardcodedFactorySizes.put("coal-centrifuge", 2);

        // core sizes (side length). normalization uses size*size to get tile area
        coreSizeMap.put("core-shard", 3);
        coreSizeMap.put("core-foundation", 4);
        coreSizeMap.put("core-nucleus", 5);
        coreSizeMap.put("core-bastion", 3);
        coreSizeMap.put("core-citadel", 4);
        coreSizeMap.put("core-acropolis", 5);
    }

    final Map<mindustry.type.Item, Integer> drops = new HashMap<>();

    BlockRegistry() {
        for (int i = 0; i < canonicalOreList.length; i++) {
            var item = Vars.content.item(canonicalOreList[i]);
            if (item != null)
                drops.put(item, i + 1);
        }
        // Build a mapping from Block -> canonical factory index (0-based)
        // name -> index map for quick lookup
        Map<String, Integer> nameToIndex = new HashMap<>();
        for (int i = 0; i < canonicalFactoryList.length; i++)
            nameToIndex.put(canonicalFactoryList[i], i);

        // iterate all registered blocks and map matching names
        for (Block b : Vars.content.blocks()) {
            if (b == null || b.name == null)
                continue;
            Integer idx = nameToIndex.get(b.name);
            if (idx != null)
                factoryIndexMap.put(b, idx);
        }
    }

    static String getBlockName(Block b) {
        if (b == null)
            return null;
        if (b.name != null)
            return b.name;
        return b.toString();
    }
}
