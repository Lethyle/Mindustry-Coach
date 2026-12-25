package mod.mining;

import java.util.*;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.world.blocks.production.Drill;
import mod.planning.*;
import mod.world.WorldSnapshot;

/** Run from an isolated game worker with a paused SandTester snapshot. */
public final class SandPolicyBenchmark {
    public static void run(WorldSnapshot map, List<OreVein> sites) throws Exception {
        OreVein copper = site(sites, 7441), sand = site(sites, 6935);
        var seen = new EnumMap<MiningPlanner.Protection, String>(MiningPlanner.Protection.class);
        int w = map.width;
        int click = Collections.min(copper.tiles,
                Comparator.comparingDouble(t -> Math.hypot(t % w - copper.centroidX, t / w - copper.centroidY)));
        for (String name : "IGNORE RESOURCE LOCAL FULL FULL LOCAL RESOURCE IGNORE RESOURCE IGNORE FULL LOCAL"
                .split(" ")) {
            var mode = MiningPlanner.Protection.valueOf(name);
            var cat = new PlanCatalog();
            cat.selectAt(copper.key(), click);
            var planner = new MiningPlanner(id -> id == sand.oreType ? mode : MiningPlanner.Protection.FULL);
            long start = System.nanoTime();
            var layout = planner.plan(() -> map, null, (Drill) Blocks.mechanicalDrill, cat.query());
            var graph = layout.network();
            var partial = layout.plan.collectionOnly(graph);
            long ms = (System.nanoTime() - start) / 1000000;
            if (graph.collection.size() + graph.delivery.size() != layout.links.size() || graph.outputs.isEmpty()
                    || partial.steps.size() != layout.drills.size() + graph.collection.size())
                throw new AssertionError("Invalid collection boundary");
            for (var s : partial.steps)
                if (s.output != null && s.output.span && partial.steps.stream()
                        .noneMatch(a -> a.x == s.output.x && a.y == s.output.y))
                    throw new AssertionError("Broken bridge");
            String geometry = Arrays.deepToString(layout.drills.toArray())
                    + Arrays.deepToString(layout.links.toArray());
            if (!geometry.equals(seen.computeIfAbsent(mode, ignored -> geometry)))
                throw new AssertionError("Geometry changed for " + name);
            boolean valid = PlanRecovery.onGameThread(() -> layout.plan.steps.stream().allMatch(
                    a -> mindustry.world.Build.validPlace(a.block, Vars.player.team(), a.x, a.y, a.rotation)));
            if (!valid)
                throw new AssertionError("Illegal placement");
            var free = new HashSet<>(sand.tiles);
            for (var a : layout.drills)
                for (int x = 0; x < 2; x++)
                    for (int y = 0; y < 2; y++)
                        free.remove(a[0] + x + w * (a[1] + y));
            for (var a : layout.links)
                free.remove(a[0] + w * a[1]);
            long squares = free.stream().filter(t -> t % w + 1 < w && free.contains(t + 1)
                    && free.contains(t + w) && free.contains(t + w + 1)).count();
            System.out.printf("%s %dms coverage %d collection %d delivery %d bridges %d flow %.3f open squares %d%n",
                    name, ms, layout.coverage, graph.collection.size(), graph.delivery.size(), layout.bridgeCount,
                    graph.outputs.stream().mapToDouble(o -> o.exit.flow).sum(), squares);
        }
    }

    private static OreVein site(List<OreVein> sites, int tile) {
        return sites.stream().filter(s -> s.tiles.get(0) == tile).findFirst().orElseThrow();
    }
}
