/*
 * List supported splitters and explain research or rules that prevent branching.
 *
 * Referenced by ConveyorEdit, EditFeedback.
 * Uses MiningDemand.
 */
package mod.mining;

import mindustry.content.Blocks;
import mindustry.world.Block;

final class BranchDevices {
    static Block[] splitters() {
        return new Block[] { Blocks.router, Blocks.overflowGate, Blocks.underflowGate, Blocks.sorter,
                Blocks.invertedSorter };
    }

    static String branchHint() {
        boolean locked = false;
        for (Block b : splitters()) {
            if (MiningDemand.available(b))
                return null;
            if (!b.unlockedNowHost() && !b.isBanned() && b.environmentBuildable())
                locked = true;
        }
        return locked ? "Research a router, gate or sorter to branch" : "No branch blocks allowed here";
    }

}
