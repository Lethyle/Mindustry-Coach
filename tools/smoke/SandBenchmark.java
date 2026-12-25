package mod.planning.layout;

/** Solid sand square, clear border, 3x3 core, one mechanical drill type. */
public class SandBenchmark {
    public static void main(String[] args) {
        int n = Integer.parseInt(args[0]), w = n + 14;
        boolean irregular = args.length > 2 && args[2].equals("irregular");
        int tiles = 0;
        var g = new LayoutGrid(0, 0, w, w, 2, 0);
        g.bridgeRange = Integer.parseInt(args[1]);
        g.unitRate = 60f / 600;
        g.beltRate = 5f;
        g.localBridges = g.bridgeRange > 0;
        for (int y = 1; y < w - 1; y++)
            for (int x = 1; x < w - 1; x++) {
                int p = x + w * y;
                g.target[p] = g.protectedTiles[p] = x >= 5 && x < 5+n && y >= 5 && y < 5+n
                        && !(irregular && x == 5 && y < 13);
                if (g.target[p]) tiles++;
                g.destination[p] = x >= n+8 && x < n+11 && Math.abs(y-w/2)<=1;
                g.free[p] = !g.destination[p];
                g.bridgeFree[p] = g.localBridges && g.free[p];
            }
        for (int y = 4; y < n+5; y++)
            for (int x = 4; x < n+5; x++) {
                int p = x+y*w;
                for (int cell : g.cells)
                    if (g.target[p+cell]) g.score[p]++;
                g.candidates.add(p);
            }
        long start = System.nanoTime();
        g.cancelled = () -> System.nanoTime()-start > 4_000_000_000L;
        try {
            var r = new LayoutSearch(g).solve(tiles);
            if (irregular && r.coverage == 0) throw new AssertionError("Missing irregular coverage");
            System.out.printf("%d range %d %d candidates %d covered %d drills %d ms%n",
                    n,g.bridgeRange,g.candidates.size(),r.coverage,r.placements.size(),(System.nanoTime()-start)/1000000);
        } catch (java.util.concurrent.CancellationException e) {
            if (irregular) throw e;
            System.out.println(n+" range "+g.bridgeRange+" "+g.candidates.size()+" candidates >4s");
        }
    }
}
