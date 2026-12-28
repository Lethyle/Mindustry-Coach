/*
 * Determine available equipment and structural demand from the current game rules.
 *
 * Referenced by MiningPlanner, ConveyorEdit, GameGUI.
 * Uses BlockRegistry, TransportNetwork, OreVein.
 */
package mod.mining;

import mindustry.Vars;
import mindustry.type.Item;
import mindustry.world.blocks.production.Drill;
import mod.world.BlockRegistry;
import mod.planning.layout.TransportNetwork;

/**
 * Separate structural supply from stored inventory. No inventory-based
 * expansion.
 */
public final class MiningDemand {
    public final TransportNetwork network = new TransportNetwork();
    private final int[] priority = new int[BlockRegistry.canonicalOreList.length + 1];

    public static Item item(int id) {
        return Vars.content.item(BlockRegistry.canonicalOreList[id - 1]);
    }

    private final java.util.List<Drill> tools = new java.util.ArrayList<>();

    public static boolean available(mindustry.world.Block d) {
        return d.unlockedNowHost() && !d.isBanned() && d.isPlaceable() && d.placeablePlayer && d.environmentBuildable();
    }

    public static boolean compatible(Drill drill, int id) {
        return compatible(drill, item(id));
    }

    public static boolean compatible(Drill drill, Item ore) {
        return drill != null && ore != null && ore.hardness <= drill.tier
                && (drill.blockedItems == null || !drill.blockedItems.contains(ore));
    }

    Drill choose(int id, Drill preferred) {
        if (tools.contains(preferred) && compatible(preferred, id))
            return preferred;
        for (Drill tool : tools)
            if (compatible(tool, id))
                return tool;
        return null;
    }

    public MiningDemand() {
        for (var b : Vars.content.blocks())
            if (b instanceof Drill d && available(d))
                tools.add(d);
        tools.sort(java.util.Comparator.comparingInt((Drill d) -> d.tier).thenComparingInt(d -> d.size)
                .thenComparingInt(d -> d.id));
        for (int id = 1; id < priority.length; id++) {
            Item item = item(id);
            if (item != null && choose(id, null) != null)
                priority[id] = network.supplied(item) ? 2 : network.produced(item) ? 1 : 0;
            else
                priority[id] = 3;
        }
    }

    int priority(OreVein vein) {
        return priority[vein.oreType];
    }
}
