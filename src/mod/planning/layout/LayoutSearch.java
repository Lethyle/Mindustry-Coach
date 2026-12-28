/*
 * Compare transport alternatives for deterministic drill placement candidates.
 *
 * Referenced by MiningPlanner, PlanPreparation, LayoutFixture.
 * Uses LayoutResult, PlanCoordinator, DrillCoverageSearch.
 */
package mod.planning.layout;

import java.util.*;

/** Coordinate deterministic placement enumeration and transport evaluation. */
public final class LayoutSearch {
    public static final int ordinaryLimit = 160;
    private final LayoutGrid site;

    public LayoutSearch(LayoutGrid site) {
        this.site = site;
        for (int p : site.candidates)
            if (!site.fits(p))
                throw new IllegalArgumentException("Invalid candidate");
        for (int p : site.fixed)
            if (!site.fits(p))
                throw new IllegalArgumentException("Invalid fixed footprint");
        site.candidates.sort(Comparator.comparingInt((Integer p) -> -site.score[p]).thenComparingInt(p -> p));
        Collections.sort(site.fixed);
    }

    /**
     * Use a private, disposable grid. Leave room for one collecting belt
     * outside every candidate footprint, then discharge to open ground.
     * Virtual outlets are planning boundaries and never construction steps.
     */
    public LayoutResult collect(int total) {
        return collect(total, -1);
    }

    public LayoutResult collect(int total, int direction) {
        if (site.candidates.isEmpty() && site.fixed.isEmpty())
            return new LayoutResult();
        int left = site.width, bottom = site.height, right = 0, top = 0;
        var origins = new ArrayList<>(site.candidates);
        origins.addAll(site.fixed);
        for (int p : origins) {
            int x = p % site.width, y = p / site.width;
            left = Math.min(left, x - 2);
            bottom = Math.min(bottom, y - 2);
            right = Math.max(right, x + site.side + 1);
            top = Math.max(top, y + site.side + 1);
        }
        for (int p = 0; p < site.size; p++) {
            int x = p % site.width, y = p / site.width;
            if (x < left || x > right || y < bottom || y > top) {
                site.free[p] = site.bridgeFree[p] = site.destination[p] = false;
            } else if (x == left || x == right || y == bottom || y == top) {
                boolean face = direction < 0 || direction == 0 && x == right || direction == 1 && y == top
                        || direction == 2 && x == left || direction == 3 && y == bottom;
                if (face && site.free[p] && !site.installedPath[p]) {
                    site.destination[p] = true;
                    site.free[p] = site.bridgeFree[p] = false;
                }
            }
        }
        return solve(total);
    }

    /** Weighted grids without target masks (including offline replay). */
    private LayoutResult weighted() {
        var result = new LayoutResult();
        var taken = new boolean[site.size];
        var order = new ArrayList<>(site.fixed);
        order.addAll(site.candidates);
        CollectionRoutes paths = new CollectionRoutes(site);
        outer: for (int p : order) {
            for (int d : site.cells)
                if (taken[p + d])
                    continue outer;
            for (int d : site.cells)
                taken[p + d] = true;
            if (site.requireRoute && !site.connected[p]) {
                paths.connect(taken, null, 1, true);
                if (!paths.attach(p, false)) {
                    for (int d : site.cells)
                        taken[p + d] = false;
                    continue;
                }
            }
            result.placements.add(new int[] { site.anchorX(p), site.anchorY(p) });
            result.coverage += site.score[p];
        }
        if (site.requireRoute) {
            paths.connect(taken, null, 1, true);
            for (int[] a : result.placements) {
                int p = (a[1] + site.offset - site.bottom) * site.width + a[0] + site.offset - site.left;
                if (!site.connected[p] && !paths.attach(p, true))
                    return new LayoutResult();
            }
            paths.record(result);
        }
        return result;
    }

    // Optimistic flood: ignore direction, capacity, drill footprints and
    // bridge obstacles. Failure proves that even one producer cannot connect.
    private boolean possibleOutlet() {
        if (site.hasResidual || !site.fixed.isEmpty())
            return true;
        boolean[] seen = new boolean[site.size];
        int[] queue = new int[site.size];
        int tail = 0;
        for (int origin : site.candidates) {
            if (site.connected[origin])
                return true;
            for (int offset : site.rim) {
                int p = origin + offset;
                if (!seen[p]) {
                    seen[p] = true;
                    queue[tail++] = p;
                }
            }
        }
        int[] dirs = { 1, -1, site.width, -site.width };
        for (int head = 0; head < tail; head++) {
            int p = queue[head];
            if (site.destination[p] || site.installedPath[p])
                return true;
            for (int d : dirs) {
                int range = site.bridgeFree[p] ? Math.max(1, site.bridgeRange) : 1;
                for (int k = 1; k <= range; k++) {
                    int q = p + d * k;
                    if (q < 0 || q >= site.size || (Math.abs(d) == 1 && q / site.width != p / site.width))
                        break;
                    if (seen[q] || k > 1 && !site.bridgeFree[q])
                        continue;
                    if (site.destination[q] || site.installedPath[q])
                        return true;
                    if (site.free[q] || site.bridgeFree[q]) {
                        seen[q] = true;
                        queue[tail++] = q;
                    }
                }
            }
        }
        return false;
    }

    // A nearby handoff can bias every route seed toward the same bottleneck.
    // Keep occupied cells and directional constraints, suppress only handoffs.
    private LayoutResult independent(int total, LayoutResult current) {
        LayoutGrid copy;
        try {
            copy = LayoutFixture.read(new java.io.ByteArrayInputStream(new LayoutFixture(site, total).encode())).grid;
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        copy.production.clear();
        copy.corridor.clear();
        copy.neighbor = null;
        copy.additionalNeighbors.clear();
        copy.cancelled = site.cancelled;
        for (int p = 0; p < copy.size; p++)
            if (copy.residual[p] > 0) {
                copy.free[p] = false;
                copy.bridgeFree[p] = false;
            }
        Arrays.fill(copy.residual, 0);
        copy.hasResidual = false;
        LayoutResult alt = new LayoutSearch(copy).solve(total);
        if (alt.links.isEmpty())
            return current;
        var quality = new RouteQuality(site);
        if (site.trace != null)
            site.trace.begin(alt, "Independent core route");
        boolean valid = quality.assess(alt);
        boolean wins = valid && alt.overload <= .00001f && (alt.coverage > current.coverage
                || alt.coverage == current.coverage && alt.penalty < current.penalty);
        if (site.trace != null)
            site.trace.assessed(alt, valid, wins, quality, "Independent core route");
        return wins ? alt : current;
    }

    // A reroute can leave a complete but unfed branch at the old merge.
    private LayoutResult trimUnused(LayoutResult plan) {
        var quality = new RouteQuality(site);
        if (!quality.assess(plan))
            return plan;
        LayoutResult alt = new LayoutResult();
        alt.coverage = plan.coverage;
        alt.placements.addAll(plan.placements);
        alt.sacrificed = plan.sacrificed;
        alt.bridgesOnOre = plan.bridgesOnOre;
        alt.bridgeCount = plan.bridgeCount;
        for (int[] a : plan.links) {
            int p = (a[1] - site.bottom) * site.width + a[0] - site.left;
            if (quality.demand(a[0], a[1]) == 0 && !site.installedPath[p] && a[5] != 2 && site.repair[p] == 0) {
                if (a[5] == 1 || a[5] == 3) {
                    alt.bridgeCount--;
                    if (site.target[p])
                        alt.bridgesOnOre--;
                }
            } else {
                alt.links.add(a.clone());
            }
        }
        if (alt.links.size() == plan.links.size() || alt.links.isEmpty() || !quality.assess(alt)
                || alt.overload > plan.overload)
            return plan;
        if (site.trace != null)
            site.trace.winner(alt, "Remove unfed branches");
        return alt;
    }

    public LayoutResult solve(int total) {
        long started = System.nanoTime();
        try {
            if (!site.requireRoute || site.beltRate <= 0 || site.unitRate <= 0 || total <= 0
                    || java.util.stream.IntStream.range(0, site.size).filter(i -> site.target[i]).count() != total)
                return weighted();
            for (float rate : site.residual)
                if (rate > 0) {
                    site.hasResidual = true;
                    break;
                }
            if (!possibleOutlet())
                return new LayoutResult();
            DrillCoverageSearch search = new DrillCoverageSearch(site);
            CoverageMemo memo = new CoverageMemo(site);
            TransportOptimizer optimizer = new TransportOptimizer(site);
            int leaves = 0;
            while (!search.finished) {
                if (memo.next(search)) {
                    if (optimizer.best != null && optimizer.best.coverage > total - search.misses)
                        break;
                    optimizer.evaluate(search, total - search.misses);
                    leaves++;
                }
                if (optimizer.best != null
                        && (optimizer.attempts >= 48 || search.misses > total - optimizer.best.coverage))
                    break;
                // A route finder cannot prove global infeasibility. Bound failed
                // route attempts separately from the geometric search.
                if (total > ordinaryLimit && (leaves >= 6 || search.nodes >= 8192) || leaves >= 400
                        || site.bridgeRange == 0 && search.nodes >= 150000)
                    break;
                if (site.cancelled.getAsBoolean())
                    throw new java.util.concurrent.CancellationException();
            }
            SearchAudit.search(search.nodes, leaves);
            if (site.bridgeRange == 0 && search.nodes >= 150000)
                SearchAudit.count("nodeLimit");
            memo.save();
            if ((site.bridgeRange == 0 || total > ordinaryLimit)
                    && (optimizer.best == null || optimizer.best.coverage < total) && site.fixed.isEmpty()) {
                long fallback = System.nanoTime();
                DrillCoverageSearch lanes = new DrillCoverageSearch(site);
                for (int axis = 0; axis < 2; axis++)
                    for (int phase = 0; phase < (site.side * 2 + 1) * (total > ordinaryLimit ? 1 : 9); phase++) {
                        if (site.cancelled.getAsBoolean())
                            throw new java.util.concurrent.CancellationException();
                        lanes.laneSeed(axis, phase, optimizer);
                    }
                mod.planning.PlanTiming.record("lanes", System.nanoTime() - fallback);
            }
            if (optimizer.best != null) {
                var shortlist = optimizer.challengers();
                var result = refine(optimizer.best);
                for (var challenger : shortlist)
                    result = compareRefined(optimizer, result, challenger);
                if (site.hasResidual
                        && result.streams > Math.ceil((result.coverage * site.unitRate - .00001f) / site.beltRate))
                    result = independent(total, result);
                result = trimUnused(result);
                SideFeedIsolation.includeRepairs(site, result);
                if (site.trace != null)
                    site.trace.winner(result, "Final repairs");
                if (site.neighbor != null) {
                    List<LayoutFixture> peers = new ArrayList<>();
                    peers.add(site.neighbor);
                    peers.addAll(site.additionalNeighbors);
                    List<LayoutResult> plans = new ArrayList<>();
                    for (LayoutFixture peer : peers) {
                        LayoutResult other = peer.independent(site.cancelled);
                        LayoutResult proposal = PlanCoordinator.coordinate(site, result, peer.grid, other);
                        // A later reroute must preserve previously compatible corridors.
                        for (int i = 0; proposal != result && i < plans.size(); i++) {
                            var previous = peers.get(i).grid;
                            var prior = plans.get(i);
                            if (new PlanCoordinator(site, proposal, previous, prior).conflict()
                                    && !new PlanCoordinator(site, result, previous, prior).conflict())
                                proposal = result;
                        }
                        if (site.trace != null)
                            site.trace.winner(proposal, "After neighbor comparison");
                        result = proposal;
                        plans.add(other);
                    }
                }
                return coordinateRoute(result);
            }
            return new LayoutResult();
        } finally {
            long elapsed = System.nanoTime() - started;
            mod.planning.PlanTiming.record("solve", elapsed);
            mod.planning.PlanTiming.record("ore" + total + (site.fixed.isEmpty() ? "-search" : "-fixed")
                    + (site.hasResidual ? "-reuse" : "-direct"), elapsed);
        }
    }

    private LayoutResult compareRefined(TransportOptimizer optimizer, LayoutResult leader, LayoutResult seed) {
        if (site.cancelled.getAsBoolean())
            throw new java.util.concurrent.CancellationException();
        // Keep trial stages separate so a rejected alternative cannot replace the
        // original trace. Neighbor coordination only runs on the final winner.
        var trace = site.trace;
        var original = trace == null ? null : trace.selected;
        if (trace != null) {
            trace.selected = null;
            trace.winner(seed, "Alternative footprint");
        }
        SearchAudit.count("extraRefinement");
        var trial = refine(seed);
        boolean wins = optimizer.better(trial, leader);
        if (trace != null) {
            var loser = wins ? original : trace.selected;
            if (loser != null)
                loser.decision = "Lost after refinement";
            if (!wins)
                trace.selected = original;
            trace.winner(wins ? trial : leader, "Refined footprint comparison");
        }
        return wins ? trial : leader;
    }

    private LayoutResult refine(LayoutResult seed) {
        var result = new TrunkMerge(site).reduce(seed);
        if (site.trace != null)
            site.trace.winner(result, "Branch merging");
        result = new CollectorNetworkSearch(site).improve(result);
        result = CollectorFold.reduce(site, result);
        // Use the same approach search after a neighbor becomes real infrastructure.
        if (result.ports == 1 && !result.links.isEmpty()) {
            LayoutResult direct = new PlanCoordinator(site, result, site, new LayoutResult()).reroute();
            if (direct != null && direct.penalty < result.penalty && direct.links.size() <= result.links.size()) {
                result = direct;
                if (site.trace != null)
                    site.trace.winner(result, "Simpler core approach");
            }
        }

        return result;
    }

    public LayoutResult coordinateRoute(LayoutResult result) {
        if (site.production.isEmpty() || result.links.isEmpty())
            return result;
        var coordinator = new PlanCoordinator(site, result, site, new LayoutResult());
        LayoutResult next = coordinator.protectProduction();
        if (site.trace != null) {
            site.trace.routeNeighbors = site.interactions;
            if (next != result) {
                RouteQuality assessment = new RouteQuality(site);
                site.trace.begin(next, "Independent production");
                site.trace.assessed(next, assessment.assess(next), true, assessment, "Preserve neighboring layout");
            }
            site.trace.winner(next, next != result ? "Rerouted around production"
                    : coordinator.conflict() ? "Unresolved route conflict" : "Compatible route");
        }
        return next;
    }
}
