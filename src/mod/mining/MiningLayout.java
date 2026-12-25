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

    public boolean supports(mindustry.world.blocks.production.Drill type) {
        return vein == null || MiningDemand.compatible(type, vein.oreType);
    }

    public String key() {
        return vein == null ? null : vein.key();
    }

    public List<MiningLayout> options = java.util.Collections.singletonList(this);
    public String strategy = "Recommended";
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
        overload = result.overload;
        sacrificed = result.sacrificed;
        bridgeCount = result.bridgeCount;
        bridgesOnOre = result.bridgesOnOre;
        bridges = bridgeCount > 0;
    }

    /** Analyze only published options requested by the editor. Pinned exits
     * append a physical belt on the virtual destination after validation. */
    public mod.planning.layout.ProductionGraph network() {
        var route = new mod.planning.layout.LayoutResult();
        route.placements.addAll(drills);
        for (var link : links) {
            int p = (link[1] - input.bottom) * input.width + link[0] - input.left;
            if (!input.destination[p]) route.links.add(link);
        }
        return mod.planning.layout.ProductionGraph.analyze(input, route, vein.oreType);
    }

    public int lanes;
    public boolean transport;

    public MiningLayout transportPreview() {
        MiningLayout route = new MiningLayout();
        route.transport = true;
        route.lanes = lanes;
        route.strategy = "Transport";
        route.vein = vein;
        route.drill = drill;
        route.drills.addAll(drills);
        route.links.addAll(links);
        route.coverage = coverage;
        route.total = total;
        route.overload = overload;
        route.bridgeCount = bridgeCount;
        route.bridges = bridges;
        route.bridgesOnOre = bridgesOnOre;
        route.sacrificed = sacrificed;
        route.input = input;
        route.snapshot = snapshot;
        route.plan = plan.transportOnly();
        return route;
    }

    public mod.planning.BuildPlan plan;
    public mod.planning.layout.LayoutGrid input;
    public mod.world.WorldSnapshot snapshot;
    public int total;
    public float overload;
    public int coverage, sacrificed, bridgeCount, bridgesOnOre;
    public boolean bridges;
}
