package mod.planning.layout;

import java.util.*;

/** Coordinate deterministic placement enumeration and transport evaluation. */
public final class LayoutSearch {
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

    public LayoutResult solve(int total) {
        if (!site.requireRoute || site.beltRate <= 0 || site.unitRate <= 0 || total <= 0
                || java.util.stream.IntStream.range(0, site.size).filter(i -> site.target[i]).count() != total)
            return weighted();
        for (float rate : site.residual)
            if (rate > 0) {
                site.hasResidual = true;
                break;
            }
        CoverageSearch search = new CoverageSearch(site);
        TransportOptimizer optimizer = new TransportOptimizer(site);
        int leaves = 0;
        while (!search.finished) {
            if (search.advance(2048)) {
                if (optimizer.best != null && optimizer.best.coverage > total - search.misses)
                    break;
                optimizer.evaluate(search, total - search.misses);
                leaves++;
            }
            if (optimizer.best != null && (optimizer.attempts >= 48 || search.misses > total - optimizer.best.coverage))
                break;
            // A route finder cannot prove global infeasibility. Bound failed
            // route attempts separately from the geometric search.
            if (leaves >= 400)
                break;
            if (site.cancelled.getAsBoolean())
                throw new java.util.concurrent.CancellationException();
        }
        if (optimizer.best != null)
            return SideFeedIsolation.includeRepairs(site, optimizer.best);
        return new LayoutResult();
    }

}
