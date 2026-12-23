package mod.mining;

import mindustry.Vars;
import mindustry.type.Item;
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

    public MiningDemand() {
        for (int id = 1; id < priority.length; id++) {
            Item item = item(id);
            if (item != null && item.buildable && item.unlockedNow())
                priority[id] = network.supplied(item) ? 2 : network.produced(item) ? 1 : 0;
            else
                priority[id] = 3;
        }
    }

    int priority(OreVein vein) {
        return priority[vein.oreType];
    }
}
