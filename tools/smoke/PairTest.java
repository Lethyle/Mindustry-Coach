package mod.planning.layout;

import java.io.*;
import java.util.*;
import java.util.zip.*;

public class PairTest {
    static LayoutFixture open(String name) throws IOException {
        try (ZipFile z = new ZipFile(name)) {
            return LayoutFixture.read(z.getInputStream(z.getEntry("grid.bin")));
        }
    }

    public static void main(String[] args) throws Exception {
        LayoutResult[] plans = new LayoutResult[2];
        for (int i = 0; i < 2; i++) {
            var a = open(args[i]);
            var b = open(args[1 - i]);
            var base = a.replay(null);
            a.grid.neighbor = b;
            var trace = new LayoutTrace();
            long start = System.nanoTime();
            var r = a.replay(trace);
            System.out.println(
                    "coverage " + r.coverage + " links " + base.links.size() + " -> " + r.links.size() + " penalty "
                            + r.penalty + " overload " + r.overload + " ms " + (System.nanoTime() - start) / 1000000);
            for (var e : r.links)
                if (e[4] == 1)
                    System.out.println(Arrays.toString(e));
            System.out.println(trace.candidates.stream().filter(c -> c.decision.contains("no outlet")).count()
                    + " missing outlets");
            for (String group : new String[] { "Shared collection", "Bridge alternative",
                    "Coordinated core approach" }) {
                int count = 0, accepted = 0;
                for (var c : trace.candidates)
                    if (c.stages.stream().anyMatch(f -> f.name.startsWith(group))) {
                        count++;
                        if (!c.decision.startsWith("Rejected"))
                            accepted++;
                    }
                if (count > 0)
                    System.out.println(group + " valid " + accepted + "/" + count);
            }
            if (args.length > 2 + i) {
                LayoutResult placed = LayoutFixture.read(new FileInputStream(args[2 + i])).replay(null);
                if (!LayoutTrace.same(placed, r.placements, r.links))
                    throw new AssertionError("order dependent");
            }
            plans[i] = r;
            long[] times = new long[7];
            for (int k = 0; k < times.length; k++) {
                long t = System.nanoTime();
                var replay = LayoutFixture.read(new ByteArrayInputStream(a.encode())).replay(null);
                times[k] = (System.nanoTime() - t) / 1000;
                if (!LayoutTrace.same(replay, r.placements, r.links))
                    throw new AssertionError("unstable");
            }
            Arrays.sort(times);
            System.out.println("median paired replay us " + times[3] + " bridges " + r.bridgeCount);
            if (r.links.stream().anyMatch(a1 -> a1[5] == 2))
                throw new AssertionError("avoidable crossing");
            if (r.overload > .00001f || base.coverage != r.coverage
                    || !LayoutTrace.same(base, r.placements, base.links))
                throw new AssertionError("changed production");
        }
        for (int i = 0; i < 2; i++)
            if (new PlanCoordinator(open(args[i]).grid, plans[i], open(args[1 - i]).grid, plans[1 - i]).conflict())
                throw new AssertionError("conflict");
    }
}