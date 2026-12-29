/*
 * Coordinate site selection, candidate generation, evaluation and publication.
 *
 * Referenced by HeatmapGenerator, PlanPreparation, RouteNeighbors.
 * Uses MiningSite, MiningReplan, CandidateRanking.
 */
package mod.mining;

import mod.planning.PlanCatalog;
import mindustry.world.blocks.production.Drill;
import mod.planning.layout.*;
import mod.planning.layout.DestinationField;
import mod.planning.PlanRecovery;
import arc.util.Log;
import java.util.*;
import java.util.concurrent.*;
import mod.world.WorldSnapshot;
import static mod.world.TileChannels.*;

public final class MiningPlanner {
    public volatile String stage = "Reading map...";

    enum Protection {
        FULL, IGNORE, RESOURCE, LOCAL
    }

    private final java.util.function.IntFunction<Protection> protection;

    public MiningPlanner() {
        this(null);
    }

    MiningPlanner(java.util.function.IntFunction<Protection> protection) {
        this.protection = protection;
    }

    private mod.planning.PlanResolver<MiningLayout> resolver = new mod.planning.PlanResolver<>(layout -> layout.plan);

    public MiningLayout plan(WorldSnapshot map, boolean live) throws Exception {
        return plan(map, live, null);
    }

    public MiningLayout plan(WorldSnapshot map, boolean live, MiningLayout prior) throws Exception {
        if (!live)
            return search(map, false, null, null, null);
        return plan(() -> map, prior, (Drill) mindustry.content.Blocks.mechanicalDrill);
    }

    public MiningLayout plan(Callable<WorldSnapshot> snapshot, MiningLayout prior, Drill drill) throws Exception {
        return plan(snapshot, prior, drill, null);
    }

    public MiningLayout plan(Callable<WorldSnapshot> snapshot, MiningLayout prior, Drill drill, PlanCatalog.Query query)
            throws Exception {
        if (prior == null)
            resolver = new mod.planning.PlanResolver<>(layout -> layout.plan);
        boolean reusable = prior != null && (drill == null || prior.drill == drill || !prior.supports(drill));
        mod.planning.PlanTiming.begin();
        MiningLayout answer = null;
        try {
            // An empty delivery draft is intentional after queuing collection alone.
            // Keep its sockets available while the native queue builds the collectors.
            if (reusable && prior.deliveryOnly && prior.plan.steps.isEmpty()
                    && PlanRecovery.onGameThread(() -> new mod.planning.PlanProgress().fits(prior.plan)))
                return prior;
            answer = resolver.resolve(reusable ? prior : null, () -> {
                stage = "Reading map...";
                var world = snapshot.call();
                stage = "Planning drills and routes...";
                var result = search(world, true, prior, drill, query);
                if (result != prior && query != null) {
                    for (var m : result.options) {
                        if (m.snapshot == null)
                            m.snapshot = world;
                        m.diagnostics = "Request " + query.target + " tile=" + query.click + " belt=" + query.belt
                                + " bridges=" + query.bridges + " drill=" + drill + " direction=" + query.direction
                                + " destination="
                                + (query.delivery == null ? "auto" : query.delivery.x + "," + query.delivery.y) + "\n"
                                + m.diagnostics;
                    }
                }
                if (query == null || result.plan == null || result == prior || result == query.queued
                        || result.options.size() < 2 && Float.isFinite(result.measuredDelivery))
                    return result;
                stage = "Checking output rates...";
                var choices = new ArrayList<>(result.options);
                if (choices.stream().anyMatch(m -> !Float.isFinite(m.measuredDelivery)))
                    CandidateRanking.rank(choices);
                else
                    CandidateRanking.uniquePlans(choices);
                if (query.explore && result.candidateReport.isEmpty())
                    CandidateRanking.select(choices, true);
                for (var option : choices)
                    option.options = Collections.unmodifiableList(choices);
                return choices.get(0);
            });
            return answer;
        } finally {
            String timing = mod.planning.PlanTiming.finish();
            if (answer != null && answer != prior)
                for (var option : answer.options)
                    option.timing = timing;
        }
    }

    // Request rules and producer positions share one game-thread snapshot.
    private static final class Inputs {
        final MiningDemand demand = new MiningDemand();
        final boolean beltAvailable;
        final Map<Integer, mindustry.world.Block> producers;

        Inputs(int width, PlanCatalog.Query q) {
            beltAvailable = q == null || MiningDemand.available(q.belt);
            producers = PlanRecovery.captureFootprints(width, block -> block instanceof Drill);
        }
    }

    private MiningLayout search(WorldSnapshot map, boolean live, MiningLayout prior, Drill drill,
            PlanCatalog.Query query) throws Exception {
        int w = map.width, h = map.height;
        byte[] ore = new byte[w * h], worldBlocked = new byte[w * h];
        boolean[] worldCores = new boolean[w * h];
        boolean hasCore = false;
        for (int y = 0; y < h; y++) {
            // Snapshot rows start at the top. World y increases from the bottom.
            int b = map.offset + (h - 1 - y) * w * map.channels;
            for (int x = 0; x < w; x++, b += map.channels) {
                int p = y * w + x;
                if (map.bytes[b + FRIENDLY_CORE] != 0) {
                    hasCore = true;
                    worldCores[p] = true;
                }
                if (map.bytes[b + BUILT] != 0 || map.bytes[b + PLAYABLE] == 0)
                    worldBlocked[p] = 1;
                ore[p] = map.bytes[b + ORE];
            }
        }
        // Custom targets rewrite both masks. Keep the original core map for other
        // queries.
        boolean custom = query != null && query.delivery != null;
        boolean[] cores = custom ? worldCores.clone() : worldCores;
        byte[] blocked = custom ? worldBlocked.clone() : worldBlocked;
        boolean coreAvailable = hasCore;
        if (custom) {
            query.delivery.mark(cores, blocked, w);
            hasCore = true;
        }
        if (!hasCore)
            return new MiningLayout("No friendly core");
        DestinationField destinations = new DestinationField(w, cores, blocked);
        List<OreVein> veins = OreVeinDetector.detect(w, h, ore);
        // After vein detection, the private ore array serves only as a routing mask.
        for (OreVein vein : veins)
            if (!vein.protectsRoutingSpace())
                for (int tile : vein.tiles)
                    ore[tile] = 0;
        // Locked deposits also reserve space in the route index.
        List<OreVein> deposits = new ArrayList<>(veins);
        deposits.removeIf(OreVein::extensive);
        Inputs inputs = live ? PlanRecovery.onGameThread(() -> new Inputs(w, query)) : null;
        MiningDemand demand = live ? inputs.demand : null;
        if (live) {
            if (veins.isEmpty())
                return new MiningLayout("No ore detected");
            veins.removeIf(v -> demand.priority(v) == 3);
            if (veins.isEmpty())
                return new MiningLayout("No compatible drill available");
        }
        Map<OreVein, Integer> approach = new HashMap<>();
        for (OreVein v : veins)
            approach.put(v, destinations.closest(v.tiles));
        veins.sort(Comparator.comparingInt(v -> destinations.distance(approach.get(v))));
        // Pair nearby independent resources before filtering for the visible entry.
        List<OreVein> nearby = new ArrayList<>(veins);
        boolean explicit = query != null && query.target != null;
        if (query != null) {
            veins.sort(Comparator.comparingInt(demand::priority));
            for (OreVein v : veins) {
                var item = MiningDemand.item(v.oreType);
                query.found.add(new PlanCatalog.Entry(v.key(), item.localizedName, (int) v.centroidX, (int) v.centroidY,
                        demand.priority(v), v.tiles));
                query.found.get(query.found.size() - 1).ore = v.oreType;
            }
            Set<String> eligible = new HashSet<>();
            for (var entry : query.found)
                if (query.includes(entry.key))
                    eligible.add(entry.key);
            veins.removeIf(v -> !eligible.contains(v.key()));
            if (veins.isEmpty())
                return new MiningLayout(explicit ? "Site unavailable" : "No more recommendations");
        }
        if (explicit)
            drill = demand.choose(veins.get(0).oreType, drill);
        if (query != null && (!inputs.beltAvailable || query.delivery != null && !PlanRecovery
                .onGameThread(() -> query.delivery.valid(MiningDemand.item(veins.get(0).oreType), query.belt))))
            return new MiningLayout("Destination or conveyor unavailable");
        // Speculative production only. Existing buildings and network capacity
        // always come from the unmodified snapshot.
        Set<OreVein> underlying = explicit && protection == null
                ? OreVeinDetector.underlyingSand(veins.get(0), deposits, w, h, map.floorDrops)
                : Collections.emptySet();
        java.util.function.Function<OreVein, Protection> policy = protection != null ? v -> protection.apply(v.oreType)
                : v -> underlying.contains(v) ? Protection.IGNORE : Protection.FULL;
        nearby.removeIf(v -> v.extensive() || policy.apply(v) != Protection.FULL);
        for (var v : deposits)
            if (policy.apply(v) == Protection.IGNORE)
                for (int tile : v.tiles)
                    ore[tile] = 0;
        deposits.removeIf(v -> policy.apply(v) == Protection.IGNORE);
        RouteNeighbors routes = live && coreAvailable
                ? new RouteNeighbors(map, deposits,
                        cores == worldCores ? destinations : new DestinationField(w, worldCores, worldBlocked),
                        worldBlocked, worldCores, ore, demand, query == null ? null : query.forNeighbor(), policy)
                : null;
        if (explicit && query.draft != null && query.draft.key().equals(veins.get(0).key()))
            try {
                return MiningReplan.edit(query, map, blocked, cores, ore, destinations, routes, demand);
            } catch (IllegalArgumentException ex) {
                return new MiningLayout("Collection unavailable. Check the selected exits");
            }
        if (explicit && query.queued != null && query.queued.lanes > 0 && query.queued.input.belt == query.belt
                && Objects.equals(query.queued.destination, query.delivery) && (query.bridges || !query.queued.bridges)
                && PlanRecovery.onGameThread(() -> new mod.planning.PlanProgress().fits(query.queued.plan))) {
            query.modular = true;
            return query.queued.transportPreview();
        }
        if (explicit && veins.get(0).extensive()) {
            query.modular = true;
            MiningLayout module = MiningModules.plan(map, veins.get(0), query,
                    query.queued == null ? drill : query.queued.drill, destinations, blocked, cores, ore, demand,
                    routes);
            // Preserve explicit lane counts and previously queued paired rows.
            if (module.plan != null || query.lanes > 1 || query.queued != null && query.queued.lanes > 0
                    || veins.get(0).tiles.size() > 2 * LayoutSearch.ordinaryLimit)
                return MiningReplan.expand(module, query, map, blocked, cores, ore, destinations, routes, demand);
            query.modular = false;
        }
        if (!explicit)
            veins.removeIf(OreVein::extensive);
        if (query != null && query.queued != null) {
            var chosen = query.queued;
            var vein = veins.get(0);
            var type = chosen.drill;
            if (demand.choose(vein.oreType, type) != type)
                return new MiningLayout("Selected drill unavailable");
            var site = MiningSite.create(w, h, vein, destinations, blocked, cores, ore, type, type.size,
                    type.sizeOffset);
            boolean valid = PlanRecovery.onGameThread(() -> {
                site.configure(query, demand.network);
                for (var step : chosen.plan.drillsOnly().steps)
                    if (step.check(mindustry.Vars.player.team()) == mod.planning.PlanStep.State.CONFLICT)
                        return false;
                return true;
            });
            if (!valid)
                return new MiningLayout("Drill site blocked. Select the vein again.");
            site.candidates.clear();
            for (int[] d : chosen.drills)
                site.retain(d[0], d[1]);
            if (!query.bridges)
                MiningVariants.noBridges(site);
            site.requireBridge = query.bridges;
            MiningLayout seed = Objects.equals(query.delivery, chosen.destination) && chosen.input != null
                    && chosen.input.belt == query.belt && (query.bridges || !chosen.bridges)
                    && PlanRecovery.onGameThread(() -> new mod.planning.PlanProgress().fits(chosen.plan))
                            ? chosen.transportPreview()
                            : null;
            if (routes != null)
                site.discover = routes.forSite(vein, type);
            MiningLayout transport = MiningVariants.routes(chosen, seed, site,
                    grid -> describe(site, grid, vein, type, map, blocked, true));
            site.discover = null;
            return transport;
        }
        boolean sameVein = false;
        if (prior != null && prior.vein != null && prior.plan != null && !prior.plan.steps.isEmpty()
                && !PlanRecovery.onGameThread(() -> PlanRecovery.complete(prior.plan))) {
            // Repair prioritizes the affected deposit over core proximity.
            int seed = prior.vein.tiles.get(0);
            for (int i = 0; i < veins.size(); i++) {
                OreVein v = veins.get(i);
                if (v.oreType == prior.vein.oreType && v.tiles.contains(seed)) {
                    veins.add(0, veins.remove(i));
                    sameVein = true;
                    break;
                }
            }
        }
        // Recover compatible existing producers before considering empty sites.
        Map<OreVein, List<Drill>> started = live && !sameVein
                ? PlanRecovery.started(inputs.producers, veins, v -> v.tiles, Drill.class, drill)
                : Collections.emptyMap();
        // Only targeted requests include the lowest-priority repair candidates.
        int lastPhase = !live ? 0 : (sameVein || explicit) ? 2 : 1;
        for (int phase = 0; phase <= lastPhase; phase++) {
            for (Map.Entry<OreVein, List<Drill>> entry : started.entrySet()) {
                OreVein vein = entry.getKey();
                if (demand.priority(vein) != phase)
                    continue;
                for (Drill type : entry.getValue()) {
                    if (demand.choose(vein.oreType, type) != type)
                        continue;
                    MiningSite site = MiningSite.create(w, h, vein, destinations, blocked, cores, ore, type, type.size,
                            type.sizeOffset);
                    PlanRecovery.onGameThread(() -> {
                        site.configure(query, demand.network);
                        return null;
                    });
                    if (explicit && !site.fixed.isEmpty() && site.fullyServed() && site.delivery == null
                            && site.fixed.stream().mapToInt(p -> site.score[p]).sum() >= vein.tiles.size()) {
                        var done = new MiningLayout("Already mined. All drills have delivery routes");
                        done.diagnostics = site.diagnostics;
                        done.vein = vein;
                        done.input = site;
                        done.total = vein.tiles.size();
                        return done;
                    }
                    if (site.fixed.isEmpty() || (!explicit && site.fullyServed()))
                        continue;
                    if (routes != null)
                        site.discover = routes.forSite(vein, type);
                    MiningLayout recovered = solve(site, vein, type, map, blocked, true, query);
                    if (explicit || !recovered.drills.isEmpty())
                        return recovered;
                }
            }
            int inspected = 0;
            for (OreVein vein : veins) {
                if (live && demand.priority(vein) != phase)
                    continue;
                if (sameVein && vein != veins.get(0))
                    continue;
                if (started.containsKey(vein))
                    continue;
                // Offline NPY replay has no game content or unlock state.
                if (!live && vein.oreType > 5)
                    continue;
                Drill type = live ? demand.choose(vein.oreType, sameVein ? prior.drill : drill) : null;
                if (query == null && ++inspected > 8)
                    break;
                MiningSite site = MiningSite.create(w, h, vein, destinations, blocked, cores, ore, type,
                        live ? type.size : 2, live ? type.sizeOffset : 0);
                if (site.candidates.isEmpty() && !sameVein)
                    continue;
                Map<MiningSite, OreVein> peers = new LinkedHashMap<>();
                if (live && (query == null || query.delivery == null)) {
                    OreVein paired = partner(vein, nearby, destinations, approach, type);
                    List<OreVein> neighbors = new ArrayList<>();
                    for (OreVein v : nearby)
                        if (v != vein && MiningDemand.compatible(type, v.oreType) && (v == paired || distance(vein,
                                v) <= Math.sqrt(vein.tiles.size()) + Math.sqrt(v.tiles.size()) + 2 * type.size))
                            neighbors.add(v);
                    neighbors.sort(Comparator.comparingDouble((OreVein v) -> distance(vein, v))
                            .thenComparingInt(v -> v.tiles.get(0)));
                    for (OreVein other : neighbors) {
                        var peer = MiningSite.create(w, h, other, destinations, blocked, cores, ore, type, type.size,
                                type.sizeOffset);
                        peers.put(peer, other);
                    }
                }
                if (live)
                    PlanRecovery.onGameThread(() -> {
                        site.configure(query, demand.network);
                        if (site.fixed.isEmpty() && !site.candidates.isEmpty())
                            for (MiningSite peer : peers.keySet())
                                peer.captureRules(demand.network);
                        return null;
                    });
                if (site.fixed.isEmpty() && !site.candidates.isEmpty())
                    peers.forEach((peer, other) -> {
                        if (peer.fixed.isEmpty() && !peer.candidates.isEmpty()) {
                            var fixture = new LayoutFixture(peer, other.tiles.size());
                            if (site.neighbor == null)
                                site.neighbor = fixture;
                            else
                                site.additionalNeighbors.add(fixture);
                        }
                    });
                if (routes != null)
                    site.discover = routes.forSite(vein, type);
                MiningLayout result = solve(site, vein, type, map, blocked, live, query);
                if (sameVein || explicit || !result.drills.isEmpty())
                    return MiningReplan.expand(result, query, map, blocked, cores, ore, destinations, routes, demand);
            }
        }
        return new MiningLayout(explicit ? "No valid drill site or delivery route"
                : live && veins.stream().allMatch(v -> demand.priority(v) == 2) ? "Core supply routes detected"
                        : "No suitable mining plan");
    }

    static MiningLayout solve(MiningSite site, OreVein vein, Drill type, WorldSnapshot snapshot, byte[] blocked,
            boolean live, PlanCatalog.Query query) {
        if (query != null && !query.bridges)
            MiningVariants.noBridges(site);
        site.requireBridge = query != null && query.explore && query.bridges;
        MiningLayout primary = describe(site, site, vein, type, snapshot, blocked, live);
        if (primary.drills.isEmpty()) {
            primary.plan = null;
            if (primary.status.isEmpty())
                primary.status = "No feasible route";
        }
        if (live && query != null && query.explore && !primary.drills.isEmpty())
            MiningVariants.collect(primary, site, grid -> describe(site, grid, vein, type, snapshot, blocked, true));
        site.discover = null; // Do not retain the per-request world index in a published layout.
        return primary.options.get(0);
    }

    private static MiningLayout describe(MiningSite site, mod.planning.layout.LayoutGrid grid, OreVein vein, Drill type,
            WorldSnapshot snapshot, byte[] blocked, boolean live) {
        var search = new LayoutSearch(grid);
        var route = mod.planning.layout.RouteCoordination.resolve(grid, site.discover,
                () -> search.solve(vein.tiles.size()), search::coordinateRoute);
        int before = route.links.size();
        CollectorNetworkSearch.compact(grid, route);
        var plan = publishRoute(site, grid, vein, type, snapshot, blocked, live, route);
        plan.beforeCompaction = before;
        return plan;
    }

    static MiningLayout publishRoute(MiningSite site, LayoutGrid grid, OreVein vein, Drill type, WorldSnapshot snapshot,
            byte[] blocked, boolean live, LayoutResult route) {
        MiningLayout result = new MiningLayout(route, type);
        if (!site.fixed.isEmpty())
            result.baseline = site.baseline;
        result.diagnostics = site.diagnostics + "Placements=" + grid.candidates.size() + " fixed=" + grid.fixed.size()
                + " coverage=" + route.coverage + " links=" + route.links.size() + " neighbors=" + grid.interactions;
        result.destination = site.delivery;
        result.vein = vein;
        int width = snapshot.width;
        if (live) {
            result.input = grid;
            for (var a : result.links) {
                int p = (a[1] - grid.bottom) * grid.width + a[0] - grid.left;
                if (!grid.installedPath[p] && grid.throughPort(p, (a[3] - grid.bottom) * grid.width + a[2] - grid.left))
                    result.blockedPorts++;
            }
            result.snapshot = snapshot;
            result.total = vein.tiles.size();
        }
        if (result.drills.isEmpty())
            result.status = grid.candidates.isEmpty() && grid.fixed.isEmpty() ? "No valid drill placement"
                    : "No connected drill layout found";
        if (site.delivery != null && (!site.delivery.finish(result.links) || site.delivery.rotation >= 0
                && result.coverage * grid.unitRate - result.overload > grid.beltRate + .00001f)) {
            result.drills.clear();
            result.links.clear();
            result.status = "No feasible route to destination";
            return result;
        }
        if (live)
            result.plan = MiningPlanAdapter.describe(result, width, blocked, site);
        Log.info("Coach: coverage @/@, installed @, transport @, bridges @", result.coverage, vein.tiles.size(),
                site.fixed.size(), result.links.size(), result.bridgeCount);
        return result;
    }

    // Pair deposits consistently even when the player opens the second entry first.
    private static double distance(OreVein a, OreVein b) {
        return Math.hypot(a.centroidX - b.centroidX, a.centroidY - b.centroidY);
    }

    private static OreVein partner(OreVein requested, List<OreVein> sites, DestinationField field,
            Map<OreVein, Integer> approach, Drill drill) {
        Set<OreVein> paired = new HashSet<>();
        for (OreVein a : sites) {
            if (paired.contains(a) || !MiningDemand.compatible(drill, a.oreType))
                continue;
            for (OreVein b : sites) {
                if (a == b || paired.contains(b) || !MiningDemand.compatible(drill, b.oreType))
                    continue;
                int x = approach.get(a), y = approach.get(b);
                if (!field.interacts(x, y) && !field.interacts(y, x))
                    continue;
                if (a == requested)
                    return b;
                if (b == requested)
                    return a;
                paired.add(a);
                paired.add(b);
                break;
            }
        }
        return null;
    }
}
