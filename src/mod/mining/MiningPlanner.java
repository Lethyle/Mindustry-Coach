package mod.mining;

import mod.planning.PlanCatalog;
import mindustry.world.blocks.production.Drill;
import mod.planning.layout.LayoutSearch;
import mod.planning.layout.DestinationField;
import mod.planning.PlanRecovery;
import arc.util.Log;
import java.util.*;
import java.util.concurrent.*;
import mod.world.WorldSnapshot;
import static mod.world.TileChannels.*;

public final class MiningPlanner {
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
        return resolver.resolve(reusable ? prior : null,
                () -> search(snapshot.call(), true, prior, drill, query));
    }

    private MiningLayout search(WorldSnapshot map, boolean live, MiningLayout prior, Drill drill,
            PlanCatalog.Query query) throws Exception {
        int w = map.width, h = map.height;
        byte[] ore = new byte[w * h], worldBlocked = new byte[w * h];
        boolean[] worldCores = new boolean[w * h];
        boolean hasCore = false;
        for (int y = 0; y < h; y++) {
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
        // This is a private copy of tile.drop(). Once detection is complete
        // only routing reads it. Overlay ore never belongs to the sand deposit.
        for (OreVein vein : veins)
            if (!vein.protectsRoutingSpace())
                for (int tile : vein.tiles)
                    ore[tile] = 0;
        // Keep even currently locked deposits available to the route index.
        List<OreVein> deposits = new ArrayList<>(veins);
        deposits.removeIf(OreVein::extensive);
        MiningDemand demand = live ? PlanRecovery.onGameThread(MiningDemand::new) : null;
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
        if (query != null && !PlanRecovery.onGameThread(() -> MiningDemand.available(query.belt)
                && (query.delivery == null
                        || query.delivery.valid(MiningDemand.item(veins.get(0).oreType), query.belt))))
            return new MiningLayout("Destination or conveyor unavailable");
        // Speculative production only. Existing buildings and network capacity
        // always come from the unmodified snapshot.
        Set<OreVein> underlying = explicit && protection == null
                ? OreVeinDetector.underlyingSand(veins.get(0), deposits, w, h, map.floorDrops)
                : Collections.emptySet();
        java.util.function.Function<OreVein, Protection> policy = protection != null
                ? v -> protection.apply(v.oreType)
                : v -> underlying.contains(v) ? Protection.IGNORE : Protection.FULL;
        nearby.removeIf(v -> v.extensive() || policy.apply(v) != Protection.FULL);
        for (var v : deposits)
            if (policy.apply(v) == Protection.IGNORE)
                for (int tile : v.tiles)
                    ore[tile] = 0;
        deposits.removeIf(v -> policy.apply(v) == Protection.IGNORE);
        RouteNeighbors routes = live && coreAvailable
                ? new RouteNeighbors(map, deposits, cores == worldCores ? destinations
                        : new DestinationField(w, worldCores, worldBlocked), worldBlocked, worldCores, ore, demand,
                        query == null ? null : query.forNeighbor(), policy)
                : null;
        if (explicit && veins.get(0).extensive()) {
            query.modular = true;
            MiningLayout module = MiningModules.plan(map, veins.get(0), query,
                    query.queued == null ? drill : query.queued.drill,
                    destinations, blocked, cores, ore, demand, routes);
            // Preserve explicit lane counts and previously queued paired rows.
            if (module.plan != null || query.lanes > 1 || query.queued != null && query.queued.lanes > 0
                    || veins.get(0).tiles.size() > 2 * LayoutSearch.ordinaryLimit)
                return module;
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
            MiningLayout seed = query.delivery == null && chosen.input != null && chosen.input.belt == query.belt
                    && query.bridges == chosen.bridges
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
            // Keep the affected deposit first even if another core is now closer.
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
                ? PlanRecovery.started(w, veins, v -> v.tiles, Drill.class, drill)
                : Collections.emptyMap();
        // An existing supply is not an invitation to repair every remote outpost.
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
                if (live)
                    PlanRecovery.onGameThread(() -> {
                        site.configure(query, demand.network);
                        return null;
                    });
                if (live && (query == null || query.delivery == null) && site.fixed.isEmpty()
                        && !site.candidates.isEmpty()) {

                    OreVein paired = partner(vein, nearby, destinations, approach, type);
                    List<OreVein> neighbors = new ArrayList<>();
                    for (OreVein v : nearby)
                        if (v != vein && MiningDemand.compatible(type, v.oreType)
                                && (v == paired || distance(vein, v) <= Math.sqrt(vein.tiles.size())
                                        + Math.sqrt(v.tiles.size()) + 2 * type.size))
                            neighbors.add(v);
                    neighbors.sort(Comparator.comparingDouble((OreVein v) -> distance(vein, v))
                            .thenComparingInt(v -> v.tiles.get(0)));
                    for (OreVein other : neighbors) {
                        var peer = MiningSite.create(w, h, other, destinations, blocked, cores, ore, type, type.size,
                                type.sizeOffset);
                        PlanRecovery.onGameThread(() -> {
                            peer.captureRules(demand.network);
                            return null;
                        });
                        if (peer.fixed.isEmpty() && !peer.candidates.isEmpty()) {
                            var fixture = new mod.planning.layout.LayoutFixture(peer, other.tiles.size());
                            if (site.neighbor == null)
                                site.neighbor = fixture;
                            else
                                site.additionalNeighbors.add(fixture);
                        }
                    }
                }
                if (routes != null)
                    site.discover = routes.forSite(vein, type);
                MiningLayout result = solve(site, vein, type, map, blocked, live, query);
                if (sameVein || explicit || !result.drills.isEmpty())
                    return result;
            }
        }
        return new MiningLayout(explicit ? "No feasible layout here"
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
        MiningLayout result = new MiningLayout(route, type);
        result.vein = vein;
        int width = snapshot.width;
        if (live) {
            result.input = grid;
            result.snapshot = snapshot;
            result.total = vein.tiles.size();
        }
        if (result.drills.isEmpty())
            result.status = "No suitable mining plan";
        if (site.delivery != null && (!site.delivery.finish(result.links)
                || site.delivery.rotation >= 0 && result.coverage * grid.unitRate > grid.beltRate + .00001f)) {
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
