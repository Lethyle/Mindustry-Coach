import mod.planning.layout.*;
import java.util.Arrays;

/** Standalone regression cases with no game, ore, or core dependency. */
public final class LayoutTest {
    private static String key(LayoutResult r) {
        return Arrays.deepToString(r.placements.toArray()) + Arrays.deepToString(r.links.toArray());
    }

    public static void main(String[] args) {
        for (int side = 1; side <= 6; side++) {
            int offset = -(side - 1) / 2;
            LayoutGrid g = new LayoutGrid(-1, -1, 16, 16, side, offset);
            for (int y = 1; y < 15; y++)
                for (int x = 1; x < 15; x++)
                    g.free[y * 16 + x] = true;
            int dest = 13 * 16 + 12;
            g.destination[dest] = true;
            g.free[dest] = false;
            int origin = 17;
            g.candidates.add(origin);
            g.score[origin] = 100;
            g.candidates.add(origin + 1);
            g.score[origin + 1] = 1;
            if (g.fits(origin - 1) || !g.clear(origin))
                throw new AssertionError("border");
            LayoutSearch search = new LayoutSearch(g);
            LayoutResult result = search.solve(100);
            if (result.links.isEmpty() || result.placements.get(0)[0] != -offset
                    || result.placements.get(0)[1] != -offset || !key(result).equals(key(search.solve(100))))
                throw new AssertionError("anchor or determinism " + side);
            for (int[] link : result.links)
                if (link[0] < side && link[1] < side)
                    throw new AssertionError("overlap");
            g.retain(-offset, -offset);
            if (CollectionRoutes.allServed(g))
                throw new AssertionError("unbuilt route");
            for (int[] link : result.links) {
                int pos = (link[1] + 1) * 16 + link[0] + 1;
                g.installedPath[pos] = true;
                g.requiredTarget[pos] = (link[3] + 1) * 16 + link[2] + 1;
            }
            if (!CollectionRoutes.allServed(g))
                throw new AssertionError("installed path");
            for (int[] link : result.links)
                if (link[4] == 1)
                    g.installedPath[(link[1] + 1) * 16 + link[0] + 1] = false;
            if (CollectionRoutes.allServed(g))
                throw new AssertionError("broken destination");
            g.requireRoute = false;
            if (!new LayoutSearch(g).solve(100).links.isEmpty())
                throw new AssertionError("packing only");
        }
        System.out.println("PASS sizes 1..6, boundary, anchors, routes, packing only and repeatability");
    }
}
