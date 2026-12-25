package mod.planning.layout;

import java.util.*;
import java.util.zip.ZipFile;

/** Unbounded upper-bound search for a clean deposit. A matching routed
 * witness closes the gap. A failed routing heuristic proves nothing. */
public class ExactMine {
    static LayoutFixture load(ZipFile z, boolean bridges) throws Exception {
        var f = LayoutFixture.read(z.getInputStream(z.getEntry("grid.bin")));
        var g = f.grid;
        if (!g.fixed.isEmpty()) throw new IllegalArgumentException("Expected unbuilt vein");
        if (!bridges) {
            g.bridgeRange = 0;
            g.hasSpans = g.localBridges = false;
            Arrays.fill(g.spans, 0);
            Arrays.fill(g.bridgeFree, false);
        }
        return f;
    }

    static int upper(LayoutFixture f) {
        LayoutGrid g = f.grid;
        // Allow even blocked footprints. All rim tiles and lanes are usable.
        // Preserve core destinations as sinks inside the bounding rectangle.
        Arrays.fill(g.free, true);
        Arrays.fill(g.axis, 0);
        g.candidates.clear();
        int total = 0;
        for (int p = 0; p < g.size; p++) {
            if (g.target[p]) {
                total++;
                for (int d : g.cells)
                    if (!g.fits(p-d)) throw new IllegalArgumentException("Clipped deposit");
            }
            if (!g.fits(p)) continue;
            g.score[p] = 0;
            for (int d : g.cells) if (g.target[p+d]) g.score[p]++;
            if (g.score[p] > 0) g.candidates.add(p);
        }
        if (total != f.total) throw new IllegalArgumentException("Incomplete target mask");
        new LayoutSearch(g);
        var search = new CoverageSearch(g);
        while (!search.finished) {
            if (search.advance(65536)) {
                System.out.println("Upper bound "+(total-search.misses)+" nodes "+search.nodes);
                return total-search.misses;
            }
        }
        return 0;
    }

    public static void main(String[] args) throws Exception {
        try (ZipFile z = new ZipFile(args[0])) {
            for (boolean bridges : new boolean[]{true,false}) {
                System.out.println("Bridges allowed " + bridges);
                int bound = upper(load(z,bridges));
                var f = load(z,bridges);
                var r = f.replay(null);
                if (!new RouteQuality(f.grid).assess(r) || r.overload > .00001f)
                    throw new AssertionError("Invalid routed witness");
                if (!bridges && r.links.stream().anyMatch(a -> a[5]==1 || a[5]==3))
                    throw new AssertionError("Unexpected bridge");
                BitSet occupied = new BitSet();
                int covered=0;
                for (var a : r.placements) {
                    var g = f.grid;
                    int p = (a[1]+g.offset-g.bottom)*g.width+a[0]+g.offset-g.left;
                    if (!g.candidates.contains(p)) throw new AssertionError("Illegal drill");
                    for (int d:g.cells) {
                        if (occupied.get(p+d)) throw new AssertionError("Overlap");
                        occupied.set(p+d);
                        if(g.target[p+d]) covered++;
                    }
                }
                System.out.println("Routed "+covered+"/"+f.total+" links "+r.links.size()+" drills "+r.placements.size());
                if (covered!=r.coverage || covered!=bound) throw new AssertionError("Gap remains");
            }
        }
    }
}
