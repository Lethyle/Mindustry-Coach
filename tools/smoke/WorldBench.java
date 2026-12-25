package mod.planning.layout;

import java.io.*;
import java.util.*;

public class WorldBench {
    public static void main(String[] args) throws Exception {
        for (int i = 0; i < 3; i++) {
            LayoutFixture f;
            try (var in = new BufferedInputStream(new FileInputStream(args[0] + "/pvp" + i + ".bin"))) {
                f = LayoutFixture.read(in);
            }
            long[] times = new long[5];
            String pattern = null;
            for (int k = -1; k < times.length; k++) {
                long t = System.nanoTime();
                var r = f.replay(null);
                long dt = System.nanoTime() - t;
                if (k >= 0)
                    times[k] = dt / 1000;
                String routes = Arrays.deepToString(r.placements.toArray()) + Arrays.deepToString(r.links.toArray());
                if (pattern != null && !pattern.equals(routes))
                    throw new AssertionError();
                pattern = routes;
                if (k == -1)
                    System.out.println(i + " " + r.coverage + "/" + f.total + " links " + r.links.size() + " overload "
                            + r.overload + " cold " + dt / 1000000);
            }
            Arrays.sort(times);
            System.out.println("us " + Arrays.toString(times));
            var baseline = java.nio.file.Paths.get(args[0], "route" + i + ".txt.baseline");
            if (java.nio.file.Files.exists(baseline) && !java.nio.file.Files.readString(baseline).equals(pattern))
                throw new AssertionError("Changed route " + i);
            java.nio.file.Files.write(java.nio.file.Paths.get(args[0], "route" + i + ".txt"),
                    pattern.getBytes("UTF-8"));
        }
    }
}