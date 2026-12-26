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
    int cost;
    public String timing = "";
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

    /**
     * Analyze only published options requested by the editor. Pinned exits
     * append a physical belt on the virtual destination after validation.
     */
    public mod.planning.layout.ProductionGraph network() {
        var route = new mod.planning.layout.LayoutResult();
        route.placements.addAll(drills);
        for (var link : links) {
            int p = (link[1] - input.bottom) * input.width + link[0] - input.left;
            if (!input.destination[p])
                route.links.add(link);
        }
        return mod.planning.layout.ProductionGraph.analyze(input, route, vein.oreType);
    }

    public MiningLayout original;
    public int direction = -1;
    public mod.planning.Delivery destination;
    private mod.planning.layout.ProductionGraph cached;

    public mod.planning.layout.ProductionGraph graph() {
        if (cached == null)
            cached = network();
        return cached;
    }

    public mod.planning.layout.FlowEstimate evaluation;

    public void evaluateFlow() {
        if (evaluation != null && evaluation.cancelled())
            evaluation = null;
        if (!editable() || evaluation != null)
            return;
        var block = input.belt == null ? mindustry.content.Blocks.conveyor : input.belt;
        if (block instanceof mindustry.world.blocks.distribution.Conveyor) {
            var graph = graph();
            var network = FlowNetwork.capture(this);
            float speed = ((mindustry.world.blocks.distribution.Conveyor) block).speed;
            evaluation = mod.planning.layout.FlowEstimate.request(() -> network == null
                    ? mod.planning.layout.FlowEstimate.simulate(graph, speed)
                    : network.measure(graph, speed));
        }
    }

    public boolean editable() {
        if (plan == null || input == null || vein == null)
            return false;
        try {
            return exports() > 0;
        } catch (IllegalArgumentException unavailable) {
            return false;
        }
    }

    public mod.planning.BuildPlan subset(boolean drillsOnly, boolean collection) {
        return drillsOnly ? plan.drillsOnly() : collection ? plan.collectionOnly(graph()) : plan;
    }

    public int exports() {
        return (int) graph().outputs.stream().filter(o -> o.exit.kind >= 0).count();
    }

    public int minimumExports() {
        if (lanes > 0)
            return lanes;
        double supply = graph().outputs.stream().filter(o -> o.exit.kind >= 0)
                .mapToDouble(o -> o.exit.flow).sum() + overload;
        return input.beltRate <= 0 ? 0 : (int) Math.ceil((supply - .00001) / input.beltRate);
    }

    public int lanes;
    public boolean transport, deliveryOnly;

    public MiningLayout deliveryPreview() {
        var remaining = transportPreview();
        remaining.deliveryOnly = true;
        remaining.strategy = "Delivery";
        remaining.plan = plan.deliveryOnly(graph());
        return remaining;
    }

    public MiningLayout transportPreview() {
        var route = copy();
        route.transport = true;
        // The queue subset changes, but the operation and link identities do not.
        route.evaluation = evaluation;
        route.strategy = "Transport";
        route.plan = plan.transportOnly();
        return route;
    }

    MiningLayout copy() {
        MiningLayout route = new MiningLayout();
        route.original = original;
        route.direction = direction;
        route.destination = destination;
        route.transport = transport;
        route.lanes = lanes;
        route.strategy = strategy;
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
        route.plan = plan;
        route.cached = cached;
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
