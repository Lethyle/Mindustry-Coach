package mod.planning.layout;

import java.io.*;
import java.util.*;

/** Four grid captures in A, B after A, B, A after B order. */
public class RouteOrderTest {
    private static Set<String> geometry(List<int[]> rows) {
        Set<String> unique = new TreeSet<>();
        for (int[] row : rows)
            if (!unique.add(Arrays.toString(row)))
                throw new AssertionError("Duplicate placement or link");
        return unique;
    }

    private static void same(LayoutResult a, LayoutResult b) {
        if (a.coverage != b.coverage || !geometry(a.placements).equals(geometry(b.placements))
                || !geometry(a.links).equals(geometry(b.links)))
            throw new AssertionError("Build order changed geometry");
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 4) throw new IllegalArgumentException("Expected four input grids");
        LayoutResult[] plans = new LayoutResult[4];
        for (int i = 0; i < args.length; i++) {
            LayoutFixture f;
            try (InputStream input = new FileInputStream(args[i])) {
                f = LayoutFixture.read(input);
            }
            if (i == 0 && f.grid.interactions.isEmpty())
                throw new AssertionError("No route neighbor recorded");
            var trace = new LayoutTrace();
            var plan = plans[i] = f.replay(trace);
            if (plan.links.isEmpty() || plan.overload > .00001f || !new RouteQuality(f.grid).assess(plan))
                throw new AssertionError("Invalid delivery");
            var encoded = f.encode();
            for (int j = 0; j < 3; j++) {
                var again = LayoutFixture.read(new ByteArrayInputStream(encoded)).replay(null);
                if (!LayoutTrace.same(again, plan.placements, plan.links))
                    throw new AssertionError("Nondeterministic replay");
            }
            System.out.printf("%s coverage %d/%d, links %d, neighbors %s%n",
                    args[i], plan.coverage, f.total, plan.links.size(), trace.routeNeighbors);
        }
        same(plans[0], plans[3]);
        same(plans[1], plans[2]);
        System.out.println("PASS identical placements and directed links in both orders");
    }
}
