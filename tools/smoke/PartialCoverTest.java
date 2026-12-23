package mod.planning.layout;

import java.util.Arrays;

/**
 * Exercise loss budgeting, split delivery, and dependencies on repaired belt
 * segments.
 */
public class PartialCoverTest {
    public static void main(String[] args) {
        LayoutGrid g = new LayoutGrid(0, 0, 14, 12, 1, 0);
        for (int y = 1; y < 11; y++)
            for (int x = 1; x < 13; x++)
                g.free[y * 14 + x] = true;
        for (int y : new int[] { 3, 8 }) {
            int p = y * 14 + 2;
            g.candidates.add(p);
            g.target[p] = true;
            g.score[p] = 1;
            g.destination[p + 9] = true;
            g.free[p + 9] = false;
        }
        g.target[20] = true; // no legal placement
        g.unitRate = 1;
        g.beltRate = 1;
        var search = new LayoutSearch(g);
        var r = search.solve(3);
        if (r.coverage != 2 || r.links.stream().filter(a -> a[4] == 1).count() != 2)
            throw new AssertionError("split");
        if (!Arrays.deepEquals(r.links.toArray(), search.solve(3).links.toArray()))
            throw new AssertionError("unstable");
        g.fixed.add(g.candidates.remove(0));
        var continued = new LayoutSearch(g).solve(3);
        if (continued.coverage != 2 || continued.placements.size() != 2
                || continued.links.stream().filter(a -> a[4] == 1).count() != 2)
            throw new AssertionError("fixed partial");
        var repair = new LayoutResult();
        repair.links.add(new int[] { 1, 2, 2, 2, 0, 0 });
        g.repair[30] = 32;
        g.requiredTarget[32] = 33;
        g.requiredTarget[33] = 34;
        g.installedPath[34] = true;
        g.isolation[30] = 34;
        g.requiredTarget[34] = 35;
        SideFeedIsolation.includeRepairs(g, repair);
        SideFeedIsolation.includeRepairs(g, repair);
        if (repair.links.size() != 4 || repair.links.get(1)[0] != 4 || repair.links.get(2)[0] != 5
                || repair.links.get(3)[5] != 2)
            throw new AssertionError("gap");
        System.out.println("PASS partial coverage, split, repeated solve and gap with junction");
    }
}
