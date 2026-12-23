package mod.planning.layout;

import java.util.Arrays;

/**
 * Exercise the actual production solver against a weakly loaded trunk and
 * changed obstacles.
 */
public class TransportRegression {
    private static LayoutGrid grid() {
        var g = new LayoutGrid(0, 0, 45, 17, 1, 0);
        g.unitRate = .4f;
        g.beltRate = 5;
        for (int y = 1; y < 16; y++)
            for (int x = 1; x < 44; x++)
                g.free[45 * y + x] = true;
        int core = 45 * 8 + 42;
        g.destination[core] = true;
        g.free[core] = false;
        for (int x = 10; x < 42; x++) {
            int p = 45 * 8 + x;
            g.residual[p] = 4.6f;
            g.suffix[p] = core - 1;
            g.installedPath[p] = true;
            g.requiredTarget[p] = p + 1;
        }
        for (int y : new int[] { 7, 10 }) {
            int p = 45 * y + 4;
            g.candidates.add(p);
            g.target[p] = true;
            g.score[p] = 1;
        }
        return g;
    }

    public static void main(String[] args) {
        var g = grid();
        var search = new LayoutSearch(g);
        var a = search.solve(2);
        if (a.coverage != 2 || a.links.size() > 13 || a.links.stream().anyMatch(x -> x[4] != 0))
            throw new AssertionError("parallel trunk");
        var first = a.links.get(0);
        int p = first[0] + 45 * first[1];
        g.free[p] = false;
        var detour = search.solve(2);
        g.free[p] = true;
        var restored = search.solve(2);
        if (Arrays.deepEquals(a.links.toArray(), detour.links.toArray())
                || !Arrays.deepEquals(a.links.toArray(), restored.links.toArray()))
            throw new AssertionError("round trip");
        var slow = new CoverageSearch(g);
        var fast = new CoverageSearch(g);
        while (!slow.finished && !slow.advance(1)) {
        }
        if (slow.finished || !fast.advance(1000) || !Arrays.equals(fast.chosen, slow.chosen))
            throw new AssertionError("resume");
        g.cancelled = () -> true;
        try {
            search.solve(2);
            throw new AssertionError("cancel");
        } catch (java.util.concurrent.CancellationException expected) {
        }
        System.out.println("PASS reuse, build-delete, one-step resume and cancellation");
    }
}
