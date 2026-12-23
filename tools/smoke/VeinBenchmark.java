package mod.planning.layout;

import java.nio.file.*;
import java.util.*;
import java.util.function.Supplier;

public class VeinBenchmark {
    static LayoutGrid load() throws Exception {
        List<String> lines = Files.readAllLines(Paths.get("tools/smoke/lead.case.txt"));
        LayoutGrid g = new LayoutGrid(102, 33, 33, 28, 2, 0);
        for (String line : lines.subList(1, lines.size())) {
            String[] a = line.replaceAll("[^a-zA-Z0-9. :-]", "").split(" +");
            Object field = LayoutGrid.class.getField(a[0].equals("ore") ? "target" : a[0]).get(g);
            for (int i = 1; i < a.length; i++) {
                String[] pair = a[i].split(":");
                if (field instanceof boolean[] b)
                    b[Integer.parseInt(pair[0])] = true;
                if (field instanceof int[] b)
                    b[Integer.parseInt(pair[0])] = Integer.parseInt(pair[1]);
                if (a[0].equals("candidates"))
                    g.candidates.add(Integer.valueOf(a[i]));
            }
            if (a[0].equals("beltRate"))
                g.beltRate = Float.parseFloat(a[1]);
            if (a[0].equals("unitRate"))
                g.unitRate = Float.parseFloat(a[1]);
            if (a[0].equals("bridgeRange"))
                g.bridgeRange = Integer.parseInt(a[1]);
        }
        return g;
    }

    static void run(String name, Supplier<LayoutResult> solve) {
        long[] times = new long[21];
        LayoutResult r = null;
        String key = null;
        for (int i = -5; i < times.length; i++) {
            long start = System.nanoTime();
            r = solve.get();
            if (i >= 0)
                times[i] = System.nanoTime() - start;
            String value = Arrays.deepToString(r.placements.toArray()) + Arrays.deepToString(r.links.toArray());
            if (key != null && !key.equals(value))
                throw new AssertionError("unstable " + name);
            key = value;
        }
        if (name.equals("new")) {
            if (r.coverage != 45 || r.placements.size() != 14 || r.sacrificed != 0 || r.bridgeCount != 0
                    || r.links.stream().filter(a -> a[4] == 1).count() != 1)
                throw new AssertionError("lead regression");
            System.out.println("Anchors " + Arrays.deepToString(r.placements.toArray()));
        }
        Arrays.sort(times);
        System.out.printf("%s coverage %d drills %d links %d ports %d median %.3f p95 %.3f ms%n", name, r.coverage,
                r.placements.size(), r.links.size(), r.links.stream().filter(a -> a[4] == 1).count(), times[10] / 1e6,
                times[19] / 1e6);
    }

    public static void main(String[] args) throws Exception {
        var g = load();
        run("greedy", () -> new LegacyBenchmark(g).fallback(45, true));
        run("legacy", () -> new LegacyBenchmark(g).fallback(45, false));
        run("new", () -> new LayoutSearch(g).solve(45));
    }
}

/**
 * Keep the best connected packing. Mutations displace conflicting drills, then
 * refill gaps.
 */
final class LegacyBenchmark {
    private final LayoutGrid site;
    private final CollectionRoutes routes, belts;
    private final boolean[] needsBridge;
    private final boolean[] occupied;
    private final int[] initial, order, trial, connected;
    private final Random random = new Random(170);

    LegacyBenchmark(LayoutGrid site) {
        this.site = site;
        for (int p : site.candidates)
            if (!site.fits(p))
                throw new IllegalArgumentException("Candidate outside grid");
        for (int p : site.fixed)
            if (!site.fits(p))
                throw new IllegalArgumentException("Fixed block outside grid");
        routes = new CollectionRoutes(site);
        belts = new CollectionRoutes(site);
        needsBridge = new boolean[site.size];
        occupied = new boolean[site.size];
        site.candidates.sort(Comparator.comparingInt((Integer p) -> site.score[p]).reversed().thenComparingInt(p -> p));
        Collections.sort(site.fixed);
        order = site.candidates.stream().mapToInt(Integer::intValue).toArray();
        initial = order.clone();
        trial = new int[order.length + site.fixed.size()];
        connected = new int[trial.length];
    }

    // Large, obstructed or partially mineable sites may have no complete packing.
    LayoutResult fallback(int total, boolean singlePass) {
        // A fixed exploration sequence, independent of call order or elapsed time.
        random.setSeed(170);
        System.arraycopy(initial, 0, order, 0, initial.length);
        LayoutResult best = new LayoutResult();
        // A bridge may occupy a protected tile only for a strict gain in score.
        for (int phase = 0; phase < 4; phase++) {
            boolean mixed = phase >= 2;
            if (mixed && site.bridgeRange <= 1)
                break;
            belts.jumpOccupied = mixed && site.localBridges;
            LayoutResult option = search(mixed && !site.localBridges, phase == 0 || phase == 2, phase != 3, singlePass);
            if (option.coverage > best.coverage || (option.coverage == best.coverage
                    && option.bridgesOnOre == best.bridgesOnOre && option.bridgeCount < best.bridgeCount))
                best = option;
            if (!site.requireRoute || best.coverage == total)
                break;
        }
        CapacityRouter.refine(site, best);
        return best;
    }

    private LayoutResult search(boolean mixed, boolean protectBelts, boolean protectBridges, boolean singlePass) {
        LayoutResult best = new LayoutResult();
        int[] incumbent = new int[order.length];
        int kept = 0;
        int attempts = Math.min(1200, Math.max(4, 800000 / site.size));
        // Also evaluate the installed layout alone. Adding a producer can obstruct an
        // existing outlet.
        int rounds = order.length == 0 || singlePass ? 1 : attempts;
        for (int round = site.fixed.isEmpty() || order.length == 0 ? 0 : -1; round < rounds; round++) {
            if (Thread.currentThread().isInterrupted())
                return new LayoutResult();
            Arrays.fill(occupied, false);
            int n = 0;
            for (int p : site.fixed)
                n = add(p, n);
            // Explore aligned rows in both axes before the general mutation pass.
            int period = 2 * site.side + 1;
            boolean striped = round > 0 && round <= 2 * period * site.side && site.localBridges;
            if (striped) {
                int index = round - 1;
                for (int p : initial) {
                    int row = p / site.width, col = p % site.width;
                    if (index >= period * site.side) {
                        int tmp = row;
                        row = col;
                        col = tmp;
                    }
                    int line = (row + index % period) % period;
                    if ((line == 0 || line == site.side) && col % site.side == index / period % site.side)
                        n = add(p, n);
                }
            } else if (round > 0) {
                int changes = 1 + random.nextInt(5);
                for (int i = 0; i < changes; i++)
                    n = add(order[random.nextInt(order.length)], n);
                if (round % 9 != 0)
                    for (int i = 0; i < kept; i++)
                        n = add(incumbent[i], n);
                for (int i = order.length - 1; i > 0; i--) {
                    int j = random.nextInt(i + 1);
                    int tmp = order[i];
                    order[i] = order[j];
                    order[j] = tmp;
                }
            }
            if (round >= 0 && !striped)
                for (int p : order)
                    n = add(p, n);
            if (site.requireRoute)
                belts.connect(occupied, null, 1, protectBelts);
            int bridgeCount = 0, loss = 0;
            if (mixed) {
                for (int i = 0; i < n; i++)
                    needsBridge[trial[i]] = !site.connected[trial[i]] && !belts.attach(trial[i], false);
                routes.connect(occupied, null, site.bridgeRange, protectBridges);
                for (int i = 0; i < n; i++) {
                    int p = trial[i];
                    needsBridge[p] = needsBridge[p] && routes.attach(p, true);
                }
                bridgeCount = routes.linkCount;
                loss = routes.sacrificed;
                if (bridgeCount > 0)
                    belts.connect(occupied, routes.used, 1, protectBelts);
            }
            int coverage = 0, count = 0, served = 0;
            for (int i = 0; i < n; i++) {
                int p = trial[i];
                if (site.connected[p] || !site.requireRoute || (mixed && needsBridge[p]) || belts.attach(p, true)) {
                    if (i < site.fixed.size())
                        served++;
                    connected[count++] = p;
                    coverage += site.score[p];
                }
            }
            // A replacement plan must serve every fixed placement.
            if (served != site.fixed.size())
                continue;
            if (coverage < best.coverage)
                continue;
            if (coverage == best.coverage) {
                if (loss != best.bridgesOnOre) {
                    if (loss > best.bridgesOnOre)
                        continue;
                } else if (bridgeCount != best.bridgeCount) {
                    if (bridgeCount > best.bridgeCount)
                        continue;
                } else if (belts.sacrificed + loss != best.sacrificed) {
                    if (belts.sacrificed + loss > best.sacrificed)
                        continue;
                } else if (count + bridgeCount + belts.linkCount >= best.placements.size() + best.links.size())
                    continue;
            }
            kept = count - site.fixed.size();
            System.arraycopy(connected, site.fixed.size(), incumbent, 0, kept);
            best = new LayoutResult();
            best.coverage = coverage;
            best.sacrificed = loss + belts.sacrificed;
            for (int i = 0; i < count; i++)
                best.placements.add(new int[] { site.anchorX(connected[i]), site.anchorY(connected[i]) });
            if (site.requireRoute)
                belts.record(best);
            if (bridgeCount > 0) {
                routes.record(best);
            }
        }
        return best;
    }

    private int add(int p, int n) {
        for (int cell : site.cells)
            if (occupied[p + cell])
                return n;
        for (int cell : site.cells)
            occupied[p + cell] = true;
        trial[n] = p;
        return n + 1;
    }
}
