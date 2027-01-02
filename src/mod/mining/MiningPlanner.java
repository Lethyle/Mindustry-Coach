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

import mod.planning.PlanRecovery;
import arc.util.Log;
import java.util.*;
import java.util.concurrent.*;
import mod.world.WorldSnapshot;

public final class MiningPlanner {
    public volatile String stage = "Reading map...";

    enum Protection {
        FULL, IGNORE, RESOURCE, LOCAL
    }

    private final java.util.function.IntFunction<Protection> protection;

    public static void clearTerrain() {
        MiningTerrain.clear();
    }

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
            // An empty delivery draft keeps the queued collectors available for extension.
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
                if (query.explore && result.candidateReport.isEmpty()) {
                    PlanRecovery.onGameThread(() -> {
                        for (var option : choices)
                            if (option.plan != null)
                                option.cost = option.plan.remainingCost();
                        return null;
                    });
                    CandidateRanking.select(choices, true);
                }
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

    private MiningLayout search(WorldSnapshot map, boolean live, MiningLayout prior, Drill drill,
            PlanCatalog.Query query) throws Exception {
        return new MiningSearch(map, live, query).run(prior, drill, protection);
    }

    static MiningLayout solve(MiningSite site, OreVein vein, Drill type, WorldSnapshot snapshot, byte[] blocked,
            boolean live, PlanCatalog.Query query) {
        if (query != null && !query.bridges)
            MiningVariants.noBridges(site);
        site.requireBridge = query != null && query.explore && query.bridges;
        List<LayoutResult> alternatives = live && query != null && query.explore ? new ArrayList<>() : null;
        MiningLayout primary = describe(site, site, vein, type, snapshot, blocked, live, alternatives);
        if (primary.drills.isEmpty()) {
            primary.plan = null;
            if (primary.status.isEmpty())
                primary.status = "No feasible route";
        }
        if (alternatives != null && !primary.drills.isEmpty())
            MiningVariants.collect(primary, site, alternatives, (grid, seed) -> {
                if (seed == null)
                    return describe(site, grid, vein, type, snapshot, blocked, true);
                var search = new LayoutSearch(grid);
                var route = RouteCoordination.resolve(grid, site.discover, () -> search.finish(seed),
                        search::coordinateRoute);
                return compact(site, grid, vein, type, snapshot, blocked, true, route);
            });
        site.discover = null; // Do not retain the per-request world index in a published layout.
        return primary.options.get(0);
    }

    static MiningLayout describe(MiningSite site, mod.planning.layout.LayoutGrid grid, OreVein vein, Drill type,
            WorldSnapshot snapshot, byte[] blocked, boolean live) {
        return describe(site, grid, vein, type, snapshot, blocked, live, null);
    }

    private static MiningLayout describe(MiningSite site, LayoutGrid grid, OreVein vein, Drill type,
            WorldSnapshot snapshot, byte[] blocked, boolean live, List<LayoutResult> alternatives) {
        var search = new LayoutSearch(grid);
        var route = RouteCoordination.resolve(grid, site.discover, () -> search.solve(vein.tiles.size(), alternatives),
                search::coordinateRoute);
        return compact(site, grid, vein, type, snapshot, blocked, live, route);
    }

    private static MiningLayout compact(MiningSite site, LayoutGrid grid, OreVein vein, Drill type,
            WorldSnapshot snapshot, byte[] blocked, boolean live, LayoutResult route) {
        int before = route.links.size();
        CollectorNetworkSearch.compact(grid, route);
        var plan = publishRoute(site, grid, vein, type, snapshot, blocked, live, route);
        plan.beforeCompaction = before;
        return plan;
    }

    static void measureRoute(MiningLayout result, LayoutGrid grid) {
        result.blockedPorts = 0;
        result.sacrificed = 0;
        for (var a : result.links) {
            int p = (a[1] - grid.bottom) * grid.width + a[0] - grid.left;
            if (grid.target[p] && !grid.installedPath[p])
                result.sacrificed++;
            if (!grid.installedPath[p] && grid.throughPort(p, (a[3] - grid.bottom) * grid.width + a[2] - grid.left))
                result.blockedPorts++;
        }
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
            measureRoute(result, grid);
            result.snapshot = snapshot;
            result.total = vein.tiles.size();
        }
        if (result.drills.isEmpty())
            result.status = grid.candidates.isEmpty() && grid.fixed.isEmpty() ? "No valid drill placement"
                    : "Could not connect the drills to a destination";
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

}
