package mod.mining;

import java.util.ArrayList;
import java.util.List;

/** A suggestion, never a request to modify the player's queue. */
public final class MiningLayout {
    public final List<int[]> drills = new ArrayList<>();
    // x, y, next x, next y, terminal flag, bridge flag. Terminals discharge into
    // the core.
    public final List<int[]> links = new ArrayList<>();
    public mindustry.world.blocks.production.Drill drill;
    OreVein vein;

    public String key() {
        return vein == null ? null : vein.key();
    }

    public String status = "";

    public MiningLayout() {
    }

    MiningLayout(String status) {
        this.status = status;
    }

    MiningLayout(mod.planning.layout.LayoutResult result, mindustry.world.blocks.production.Drill drill) {
        this.drill = drill;
        drills.addAll(result.placements);
        links.addAll(result.links);
        coverage = result.coverage;
        sacrificed = result.sacrificed;
        bridgeCount = result.bridgeCount;
        bridgesOnOre = result.bridgesOnOre;
        bridges = bridgeCount > 0;
    }

    public mod.planning.BuildPlan plan;
    public int coverage, sacrificed, bridgeCount, bridgesOnOre;
    public boolean bridges;
}
