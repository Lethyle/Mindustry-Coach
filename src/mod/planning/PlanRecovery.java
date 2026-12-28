/*
 * Recognize completed or partial objectives from friendly buildings.
 *
 * Referenced by MiningPlanner, CandidateRanking, HeatmapGenerator.
 * Uses PlanProgress, PlanTiming, BuildPlan.
 */
package mod.planning;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Predicate;
import java.util.function.Function;
import arc.Core;
import mindustry.Vars;
import mindustry.world.Block;

/**
 * Discover existing objectives from friendly footprints. No save metadata or
 * mod history required.
 */
public final class PlanRecovery {
    private PlanRecovery() {
    }

    public static <T> T onGameThread(Callable<T> read) throws Exception {
        long start = System.nanoTime();
        long[] duration = { 0 };
        FutureTask<T> task = new FutureTask<>(() -> {
            long entered = System.nanoTime();
            try {
                return read.call();
            } finally {
                duration[0] = System.nanoTime() - entered;
            }
        });
        Core.app.post(task);
        try {
            T result = task.get(2, TimeUnit.SECONDS);
            PlanTiming.record("game", duration[0]);
            PlanTiming.record("wait", System.nanoTime() - start - duration[0]);
            return result;
        } finally {
            task.cancel(false);
        }
    }

    /** Snapshot only the requested building types, keyed by occupied world tile. */
    public static Map<Integer, Block> captureFootprints(int width, Predicate<Block> include) {
        Map<Integer, Block> result = new HashMap<>();
        for (mindustry.gen.Building building : Vars.player.team().data().buildings) {
            Block block = PlanStep.blockOf(building);
            if (block == null || !include.test(block))
                continue;
            int first = (building.tileY() + block.sizeOffset) * width + building.tileX() + block.sizeOffset;
            for (int y = 0; y < block.size; y++)
                for (int x = 0; x < block.size; x++)
                    result.put(first + y * width + x, block);
        }
        return result;
    }

    /**
     * Join candidate areas to installed blocks in the caller's deterministic
     * priority order.
     */
    public static <A, B extends Block> Map<A, List<B>> started(Map<Integer, Block> existing, List<A> areas,
            Function<A, List<Integer>> tiles, Class<B> family, B selected) {
        Map<A, List<B>> matches = new LinkedHashMap<>();
        if (existing.isEmpty())
            return matches;
        for (A area : areas)
            for (int p : tiles.apply(area)) {
                Block block = existing.get(p);
                if (block == null || !family.isInstance(block) || selected != null && selected != block)
                    continue;
                List<B> types = matches.computeIfAbsent(area, k -> new ArrayList<>());
                if (!types.contains(block))
                    types.add(family.cast(block));
            }
        return matches;
    }

    /**
     * A refresh may advance only when every required step, including configuration,
     * is done.
     */
    public static boolean complete(BuildPlan plan) {
        if (plan == null || plan.steps.isEmpty())
            return false;
        PlanProgress state = new PlanProgress();
        return state.fits(plan) && state.finished == plan.steps.size();
    }
}
