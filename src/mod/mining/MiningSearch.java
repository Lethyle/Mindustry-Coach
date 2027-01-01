/*
 * Scope world masks, deposit selection and candidate searches to one planning request.
 *
 * Referenced by MiningPlanner.
 * Uses MiningSite, MiningPlanner, MiningModules, MiningReplan.
 */
package mod.mining;

import mod.planning.PlanCatalog;
import mindustry.world.blocks.production.Drill;
import mod.planning.layout.*;
import mod.planning.layout.DestinationField;
import mod.planning.PlanRecovery;
import java.util.*;
import mod.world.WorldSnapshot;
import static mod.world.TileChannels.*;
import static mod.mining.MiningPlanner.*;

final class MiningSearch {
    private final WorldSnapshot map;
    private final PlanCatalog.Query query;
    private final int w, h;
    private final boolean live, explicit, coreAvailable;
    private final byte[] ore, worldBlocked, blocked;
    private final boolean[] worldCores, cores;
    private final DestinationField destinations;
    private final List<OreVein> veins, deposits;
    private final Map<OreVein, Integer> approach = new HashMap<>();
    private List<OreVein> nearby;
    private Inputs inputs;
    private MiningDemand demand;
    private RouteNeighbors routes;

    private static final class Inputs {
        final MiningDemand demand = new MiningDemand();
        final boolean beltAvailable;
        final Map<Integer, mindustry.world.Block> producers;

        Inputs(int width, PlanCatalog.Query q) {
            beltAvailable = q == null || MiningDemand.available(q.belt);
            producers = PlanRecovery.captureFootprints(width, block -> block instanceof Drill);
        }
    }

    MiningSearch(WorldSnapshot map, boolean live, PlanCatalog.Query query) {
        this.map = map;
        this.live = live;
        this.query = query;
        explicit = query != null && query.target != null;
        w = map.width;
        h = map.height;
        ore = new byte[w * h];
        worldBlocked = new byte[w * h];
        worldCores = new boolean[w * h];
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
        cores = custom ? worldCores.clone() : worldCores;
        blocked = custom ? worldBlocked.clone() : worldBlocked;
        coreAvailable = hasCore;
        if (custom) {
            query.delivery.mark(cores, blocked, w);
            hasCore = true;
        }
        if (!hasCore) {
            destinations = null;
            veins = deposits = Collections.emptyList();
            return;
        }
        destinations = new DestinationField(w, cores, blocked);
        veins = OreVeinDetector.detect(w, h, ore);
        // After vein detection, the private ore array serves only as a routing mask.
        for (OreVein vein : veins)
            if (!vein.protectsRoutingSpace())
                for (int tile : vein.tiles)
                    ore[tile] = 0;
        // Locked deposits also reserve space in the route index.
        deposits = new ArrayList<>(veins);
        deposits.removeIf(OreVein::extensive);
    }

    MiningLayout run(MiningLayout prior, Drill drill, java.util.function.IntFunction<Protection> protection)
            throws Exception {
        if (destinations == null)
            return new MiningLayout("No friendly core");
        inputs = live ? PlanRecovery.onGameThread(() -> new Inputs(w, query)) : null;
        demand = live ? inputs.demand : null;
        if (live) {
            if (veins.isEmpty())
                return new MiningLayout("No ore detected");
            veins.removeIf(v -> demand.priority(v) == 3);
            if (veins.isEmpty())
                return new MiningLayout("No compatible drill available");
        }

        for (OreVein v : veins)
            approach.put(v, destinations.closest(v.tiles));
        veins.sort(Comparator.comparingInt(v -> destinations.distance(approach.get(v))));
        nearby = new ArrayList<>(veins);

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
        // Only production is speculative. Capacity comes from the original snapshot.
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
        routes = live && coreAvailable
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
            if (module.plan != null || query.lanes > 1 || query.queued != null && query.queued.lanes > 0
                    || veins.get(0).tiles.size() > 2 * LayoutSearch.ordinaryLimit)
                return MiningReplan.expand(module, query, map, blocked, cores, ore, destinations, routes, demand);
            query.modular = false;
        }
        if (!explicit)
            veins.removeIf(OreVein::extensive);
        if (query != null && query.queued != null)
            return transport();
        return candidates(prior, drill);
    }

    private MiningLayout transport() throws Exception {
        var chosen = query.queued;
        var vein = veins.get(0);
        var type = chosen.drill;
        if (demand.choose(vein.oreType, type) != type)
            return new MiningLayout("Selected drill unavailable");
        var site = MiningSite.create(w, h, vein, destinations, blocked, cores, ore, type, type.size, type.sizeOffset);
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

    private boolean prioritize(MiningLayout prior) throws Exception {
        if (prior != null && prior.vein != null && prior.plan != null && !prior.plan.steps.isEmpty()
                && !PlanRecovery.onGameThread(() -> PlanRecovery.complete(prior.plan))) {
            // Repair prioritizes the affected deposit over core proximity.
            int seed = prior.vein.tiles.get(0);
            for (int i = 0; i < veins.size(); i++) {
                OreVein v = veins.get(i);
                if (v.oreType == prior.vein.oreType && v.tiles.contains(seed)) {
                    veins.add(0, veins.remove(i));
                    return true;
                }
            }
        }
        return false;
    }

    private MiningLayout candidates(MiningLayout prior, Drill drill) throws Exception {
        boolean sameVein = prioritize(prior);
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
                if (live && (query == null || query.delivery == null)) {
                    int padding = demand.network.repairPadding(site);
                    if (padding > 0)
                        site = MiningSite.create(w, h, vein, destinations, blocked, cores, ore, type, type.size,
                                type.sizeOffset, padding);
                }
                if (site.candidates.isEmpty() && !sameVein)
                    continue;
                preparePeers(site, vein, type);
                if (routes != null)
                    site.discover = routes.forSite(vein, type);
                MiningLayout result = solve(site, vein, type, map, blocked, live, query);
                // Only widen a failed targeted search. Keep the work proportional to the
                // original window.
                if (live && explicit && result.drills.isEmpty() && !site.candidates.isEmpty() && site.fixed.isEmpty()) {
                    int extra = Math.min(site.width, site.height) / 2;
                    var wider = MiningSite.create(w, h, vein, destinations, blocked, cores, ore, type, type.size,
                            type.sizeOffset, extra);
                    if (wider.size > site.size) {
                        preparePeers(wider, vein, type);
                        if (routes != null)
                            wider.discover = routes.forSite(vein, type);
                        result = solve(wider, vein, type, map, blocked, true, query);
                        result.diagnostics += "\nExpanded search from " + site.width + "x" + site.height + " to "
                                + wider.width + "x" + wider.height;
                    }
                }
                if (sameVein || explicit || !result.drills.isEmpty())
                    return MiningReplan.expand(result, query, map, blocked, cores, ore, destinations, routes, demand);
            }
        }
        return new MiningLayout(explicit ? "No valid drill site or delivery route"
                : live && veins.stream().allMatch(v -> demand.priority(v) == 2) ? "Core supply routes detected"
                        : "No suitable mining plan");
    }

    private void preparePeers(MiningSite site, OreVein vein, Drill type) throws Exception {
        Map<MiningSite, OreVein> peers = new LinkedHashMap<>();
        if (live && (query == null || query.delivery == null)) {
            OreVein paired = partner(vein, nearby, destinations, approach, type);
            List<OreVein> neighbors = new ArrayList<>();
            for (OreVein v : nearby)
                if (v != vein && MiningDemand.compatible(type, v.oreType) && (v == paired || distance(vein,
                        v) <= Math.sqrt(vein.tiles.size()) + Math.sqrt(v.tiles.size()) + 2 * type.size))
                    neighbors.add(v);
            neighbors.sort(
                    Comparator.comparingDouble((OreVein v) -> distance(vein, v)).thenComparingInt(v -> v.tiles.get(0)));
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
