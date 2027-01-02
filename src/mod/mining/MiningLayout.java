/*
 * Represent a proposed operation and derive editable copies without touching the build queue.
 *
 * Referenced by MiningPlanner, HeatmapGenerator, MiningVariants.
 * Uses ProductionGraph, Delivery, LayoutGrid.
 */
package mod.mining;

import java.util.*;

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
    // Replay the same deterministic enumeration. Negative means a single search,
    // zero the expanded primary and positive values its one-based alternatives.
    public int arrangement = -1;
    public int cost;
    // Intentionally omitted from copy(): only an immediate inverse may restore a
    // drag.
    ReverseDrag reverseDrag;
    MiningLayout duplicateOf;
    public String candidateReport = "";
    CandidateHistory history;

    // Conservative allowances for arrays, boxed positions and per-step callbacks.
    // Charge shared grids, maps and search histories once across alternatives.
    public static final long minimumBytes = 4096L;

    public long preparedBytes(Set<Object> counted) {
        long size = 0;
        for (var option : options) {
            if (!counted.add(option))
                continue;
            size += minimumBytes + 512L * (option.links.size() + option.drills.size())
                    + (option.plan == null ? 0 : 256L * option.plan.steps.size());
            if (option.history != null && counted.add(option.history))
                size += option.history.estimatedBytes;
            if (option.snapshot != null && counted.add(option.snapshot)) {
                size += option.snapshot.bytes.length;
                if (option.snapshot.floorDrops != null)
                    size += option.snapshot.floorDrops.length;
            }
            if (option.original != null)
                size += option.original.preparedBytes(counted);
            if (option.input != null)
                size += gridBytes(option.input, counted);
        }
        return size;
    }

    private static long gridBytes(mod.planning.layout.LayoutGrid grid, Set<Object> counted) {
        if (!counted.add(grid))
            return 0;
        long size = 80L * grid.size + 32L * grid.candidates.size();
        if (grid.neighbor != null)
            size += gridBytes(grid.neighbor.grid, counted);
        for (var peer : grid.additionalNeighbors)
            size += gridBytes(peer.grid, counted);
        if (grid.context != null && counted.add(grid.context))
            size += grid.context.estimatedBytes();
        return size;
    }

    public String candidateDetails() {
        return history == null ? "" : history.export();
    }

    mod.planning.layout.CompactionLog compaction;
    public Map<Integer, mod.planning.layout.TransportNetwork.Path> handoffs = Collections.emptyMap();

    public int pendingTransport() {
        return handoffs.isEmpty() ? 0 : SharedRoute.pending(handoffs.values());
    }

    public boolean discharge(int[] link) {
        return link[4] != 0 || handoffs.containsKey(arc.math.geom.Point2.pack(link[2], link[3]));
    }

    public boolean zeroDelivery() {
        return !handEdited && !deliveryOnly && editable() && simulated() && evaluation.received == 0
                && activeTarget() > 0;
    }

    int beforeCompaction = -1;
    public String timing = "", diagnostics = "";
    public float baseline = Float.NaN;
    // Link identity limits retraction to unchanged connectors created by splitter
    // moves.
    Set<mod.planning.layout.ProductionGraph.Link> connectors = Collections.emptySet();
    public Set<Integer> manual = Collections.emptySet();
    public String status = "";

    public MiningLayout() {
    }

    MiningLayout(String status) {
        this.status = status;
    }

    MiningLayout(mod.planning.layout.LayoutResult result, mindustry.world.blocks.production.Drill drill) {
        this.drill = drill;
        compaction = result.log;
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
     * Analyze only published options requested by the editor. Pinned exits append a
     * physical belt on the virtual destination after validation.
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

    private EditTopology topology;

    EditTopology editTopology() {
        if (topology == null || topology.graph != graph() || topology.forks != forks)
            topology = new EditTopology(this, forks);
        return topology;
    }

    public mod.planning.layout.FlowEstimate evaluation;

    public static final class Edit {
        public final mod.planning.layout.ProductionGraph seed;
        public final int count, face;
        public final boolean locked, compact;
        private final java.util.BitSet production, corridor;

        Edit(mod.planning.layout.ProductionGraph seed, int count, int face, boolean locked, boolean compact,
                mod.planning.layout.LayoutGrid grid) {
            this.seed = seed;
            this.count = count;
            this.face = face;
            this.locked = locked;
            this.compact = compact;
            production = (java.util.BitSet) grid.production.clone();
            corridor = (java.util.BitSet) grid.corridor.clone();
        }

        public void restore(mod.planning.layout.LayoutGrid g) {
            g.production.clear();
            g.production.or(production);
            g.corridor.clear();
            g.corridor.or(corridor);
        }

        public mod.planning.layout.LayoutResult replay(mod.planning.layout.LayoutGrid g) {
            restore(g);
            var r = mod.planning.layout.CollectorRouting.route(g, seed, count, face, locked);
            if (r != null && compact)
                mod.planning.layout.CollectorNetworkSearch.compact(g, r);
            return r;
        }
    }

    // A disconnected exit remains a physical collector, including its pickup belt.
    public java.util.Set<Integer> reserved = java.util.Collections.emptySet();
    public java.util.Map<Integer, mod.planning.Delivery> assignments = java.util.Collections.emptyMap();
    MiningLayout complete;
    public java.util.Map<Integer, mindustry.world.Block> devices = java.util.Collections.emptyMap();
    public Map<Integer, mindustry.type.Item> filters = Collections.emptyMap();
    public Map<Integer, List<Integer>> forks = Collections.emptyMap();
    public Map<Integer, mod.planning.Delivery> terminals = Collections.emptyMap();
    public boolean handEdited;
    java.util.function.Function<MiningLayout, mod.planning.BuildPlan> describe;

    public boolean connected(mod.planning.layout.ProductionGraph.Link e) {
        return !reserved.contains(arc.math.geom.Point2.pack(e.x, e.y));
    }

    /** Stop at a splitter. Its other discharge still feeds the active network. */
    public Set<Integer> parkedLinks() {
        if (reserved.isEmpty())
            return Collections.emptySet();
        Set<Integer> parked = new HashSet<>(reserved);
        parked.removeAll(forks.keySet());

        var upstream = new HashMap<Integer, List<Integer>>();
        for (var e : graph().collection)
            if (!forks.containsKey(arc.math.geom.Point2.pack(e.x, e.y)))
                upstream.computeIfAbsent(arc.math.geom.Point2.pack(e.tx, e.ty), unused -> new ArrayList<>())
                        .add(arc.math.geom.Point2.pack(e.x, e.y));
        var queue = new ArrayDeque<>(parked);
        while (!queue.isEmpty())
            for (int p : upstream.getOrDefault(queue.remove(), Collections.emptyList()))
                if (parked.add(p))
                    queue.add(p);
        return parked;
    }

    public mindustry.gen.Building target(int x, int y) {
        return FlowCapture.target(this, x, y);
    }

    public mindustry.gen.Building receiver(int x, int y) {
        return FlowCapture.receiver(this, x, y);
    }

    boolean assigned(int x, int y) {
        if (destination != null && accepts(destination, x, y))
            return true;
        for (var d : terminals.values())
            if (accepts(d, x, y))
                return true;
        for (var d : assignments.values())
            if (accepts(d, x, y))
                return true;
        return false;
    }

    private static boolean accepts(mod.planning.Delivery d, int x, int y) {
        return d.building == null ? d.tx() == x && d.ty() == y : d.inside(x, y);
    }

    public boolean simulated() {
        var flow = evaluation;
        return flow != null && flow.finished && Double.isFinite(flow.received) && flow.displayed != null;
    }

    public float activeTarget() {
        return Math.min(coverage * input.unitRate, connectedCount() * input.beltRate);
    }

    public int connectedCount() {
        return exports() - reserved.size();
    }

    void replaceGraph(mod.planning.layout.ProductionGraph graph) {
        cached = graph;
        forecast.reset();
        edit = null;
        evaluation = null;
        measuredDelivery = Float.NaN;
        stalled = 0;
    }

    public Edit edit;
    public float measuredDelivery = Float.NaN;
    public int stalled, blockedPorts;

    private List<mindustry.gen.Building> receivers;

    public final FlowForecast.Monitor forecast = new FlowForecast.Monitor();

    public void evaluateFlow() {
        if (handEdited && !terminals.isEmpty()) {
            var live = new ArrayList<mindustry.gen.Building>();
            for (int[] link : links)
                if (link[4] != 0)
                    live.add(target(link[2], link[3]));
            if (!live.equals(receivers)) {
                if (evaluation != null)
                    evaluation.cancel();
                evaluation = null;
                receivers = live;
            }
        }
        if (evaluation != null && evaluation.cancelled())
            evaluation = null;
        if (!editable() || evaluation != null)
            return;
        var block = input.belt == null ? mindustry.content.Blocks.conveyor : input.belt;
        if (block instanceof mindustry.world.blocks.distribution.Conveyor) {
            var graph = graph();
            var network = FlowNetwork.capture(this);
            float speed = ((mindustry.world.blocks.distribution.Conveyor) block).speed;
            evaluation = mod.planning.layout.FlowEstimate.request(graph,
                    () -> network == null ? mod.planning.layout.FlowEstimate.simulate(graph, speed, reserved)
                            : network.measure(graph, speed),
                    () -> network == null ? Double.NaN : network.delivered,
                    () -> network == null ? null : network.report);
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

    public String collectionWarning() {
        if (!handEdited || deliveryOnly)
            return "";
        int dependent = graph().missingPickups(true) - graph().missingPickups(false);
        return dependent == 0 ? ""
                : "[orange]" + dependent
                        + (dependent == 1 ? " drill needs delivery belts[]" : " drills need delivery belts[]");
    }

    public mod.planning.BuildPlan subset(boolean drillsOnly, boolean collection) {
        return drillsOnly ? plan.drillsOnly() : collection ? plan.collectionOnly(graph()) : plan;
    }

    public int exports() {
        return (int) graph().outputs.stream().filter(o -> o.exit.kind >= 0).count();
    }

    public int lanes;
    public boolean transport, deliveryOnly;

    // A hand-drawn route can visit the same tiles in a different insertion order.
    public boolean sameLayout(MiningLayout other) {
        if (plan == null || other.plan == null || transport != other.transport || deliveryOnly != other.deliveryOnly
                || !Objects.equals(key(), other.key()) || drill != other.drill || !reserved.equals(other.reserved)
                || !forks.equals(other.forks) || !devices.equals(other.devices) || !filters.equals(other.filters)
                || plan.steps.size() != other.plan.steps.size())
            return false;
        if (plan == other.plan)
            return true;
        Map<Integer, mod.planning.PlanStep> tiles = new HashMap<>();
        for (var step : plan.steps)
            if (tiles.put(arc.math.geom.Point2.pack(step.x, step.y), step) != null)
                return false;
        for (var step : other.plan.steps) {
            var prior = tiles.remove(arc.math.geom.Point2.pack(step.x, step.y));
            if (prior == null || prior.block != step.block || prior.rotation != step.rotation
                    || !Objects.deepEquals(prior.config, step.config))
                return false;
            var a = prior.output;
            var b = step.output;
            if (a != b && (a == null || b == null || a.x != b.x || a.y != b.y || a.span != b.span
                    || a.terminal != b.terminal))
                return false;
        }
        return true;
    }

    // Recheck old geometry against the latest site without borrowing its
    // recommended route.
    public MiningLayout restoreOn(MiningLayout current) {
        var progress = new mod.planning.PlanProgress();
        if (plan == null || !java.util.Objects.equals(key(), current.key()) || transport != current.transport
                || deliveryOnly != current.deliveryOnly)
            return null;
        if (progress.fits(plan))
            return this;
        if (progress.conflicts != 0 || current.describe == null || drill != current.drill || input == null
                || current.input == null || input.belt != current.input.belt || input.left != current.input.left
                || input.bottom != current.input.bottom || input.width != current.input.width
                || input.height != current.input.height)
            return null;
        for (var step : plan.steps)
            if (step.block == mindustry.content.Blocks.junction && mindustry.Vars.world.build(step.x, step.y) == null)
                return null;
        var restored = copy();
        restored.input = current.input;
        restored.snapshot = current.snapshot;
        restored.describe = current.describe;
        EditCommit.rebuild(restored);
        return progress.fits(restored.plan) ? restored : null;
    }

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
        route.forecast.mode = forecast.mode;
        route.complete = complete;
        route.devices = devices;
        route.forks = forks;
        route.filters = filters;
        route.terminals = terminals;
        route.handoffs = handoffs;
        route.describe = describe;
        route.handEdited = handEdited;
        route.assignments = assignments;
        route.reserved = reserved;
        route.direction = direction;
        route.destination = destination;
        route.transport = transport;
        route.deliveryOnly = deliveryOnly;
        route.lanes = lanes;
        route.strategy = strategy;
        route.arrangement = arrangement;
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
        route.baseline = baseline;
        route.diagnostics = diagnostics;
        route.candidateReport = candidateReport;
        route.history = history;
        route.compaction = compaction;
        route.beforeCompaction = beforeCompaction;
        route.manual = manual;
        route.connectors = connectors;
        route.plan = plan;
        route.cached = cached;
        route.edit = edit;
        route.evaluation = evaluation;
        route.measuredDelivery = measuredDelivery;
        route.stalled = stalled;
        route.blockedPorts = blockedPorts;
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
