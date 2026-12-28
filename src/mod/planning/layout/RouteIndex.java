/*
 * Index disjoint deposit footprints to find neighbours along a route.
 *
 * Referenced by RouteNeighbors.
 * Uses LayoutGrid, LayoutResult.
 */
package mod.planning.layout;

import java.util.*;
import java.util.function.BiConsumer;

/**
 * Index disjoint site footprints in world coordinates. The provider owns
 * site eligibility, independent planning and the resulting contact geometry.
 */
public final class RouteIndex<T> {
    private final int width, height;
    private final List<T> sites;

    public RouteIndex(int width, int height) {
        this.width = width;
        this.height = height;
        sites = new ArrayList<>(Collections.nCopies(width * height, null));
    }

    public void add(T site, Iterable<Integer> footprint) {
        for (int tile : footprint)
            sites.set(tile, site);
    }

    public BiConsumer<LayoutGrid, LayoutResult> discover(T source, int reach, Comparator<T> order,
            BiConsumer<LayoutGrid, T> visit) {
        return (g, route) -> {
            // Many links can touch one neighbor. Visit it once in the caller's tie order.
            Set<T> encountered = new TreeSet<>(order);
            for (int[] link : route.links)
                for (int y = Math.max(0, link[1] - reach); y <= Math.min(height - 1, link[1] + reach); y++)
                    for (int x = Math.max(0, link[0] - reach); x <= Math.min(width - 1, link[0] + reach); x++) {
                        T other = sites.get(y * width + x);
                        if (other != null && !Objects.equals(other, source))
                            encountered.add(other);
                    }
            for (T other : encountered) {
                if (g.cancelled.getAsBoolean())
                    throw new java.util.concurrent.CancellationException();
                visit.accept(g, other);
            }
        };
    }
}
