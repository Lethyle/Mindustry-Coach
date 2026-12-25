package mod.planning.layout;

import java.util.*;
import java.util.zip.*;
import java.io.*;

public class ReplayCases {
    public static void main(String[] args) throws Exception {
        for (String path : args)
            try (ZipFile zip = new ZipFile(path)) {
                var bytes = zip.getInputStream(zip.getEntry("grid.bin")).readAllBytes();
                LayoutResult last = null;
                long[] times = new long[5];
                for (int i = 0; i < 5; i++) {
                    var fixture = LayoutFixture.read(new ByteArrayInputStream(bytes));
                    LayoutGrid g = fixture.grid;
                    long start = System.nanoTime();
                    LayoutResult r = fixture.replay(i == 0 ? new LayoutTrace() : null);
                    times[i] = (System.nanoTime() - start) / 1000;
                    if (last != null && !LayoutTrace.same(last, r.placements, r.links))
                        throw new AssertionError("unstable " + path);
                    last = r;
                    if (i == 4) {
                        int ore = 0, j = 0, ports = 0;
                        for (var a : r.links) {
                            int p = (a[1] - g.bottom) * g.width + a[0] - g.left;
                            if (g.protectedTiles[p] && !g.target[p])
                                ore++;
                            if (a[5] == 2)
                                j++;
                            ports += a[4];
                        }
                        Arrays.sort(times);
                        System.out.printf(
                                "%s %d/%d links %d j %d bridge %d ports %d other %d overload %.3f median %.1f ms%n",
                                new File(path).getName(), r.coverage, fixture.total, r.links.size(), j, r.bridgeCount,
                                ports, ore, r.overload, times[2] / 1000.);
                    }
                }
            }
    }
}
