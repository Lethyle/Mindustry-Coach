package mod.planning;

import arc.util.Log;
import java.util.*;
import java.util.concurrent.*;
import mindustry.world.blocks.production.Drill;
import mod.HeatmapGenerator;
import mod.mining.*;
import mod.world.WorldSnapshot;

/** Run from an isolated game probe on a stable world, off the game thread. */
public final class PreparationTest {
    private static void equivalent(MiningLayout a, MiningLayout b) {
        if (b == null || a.options.size() != b.options.size())
            throw new AssertionError("Missing or incomplete prepared recommendation");
        for (int i = 0; i < a.options.size(); i++) {
            var left = a.options.get(i);
            var right = b.options.get(i);
            if (!Arrays.deepEquals(left.links.toArray(), right.links.toArray())
                    || !Arrays.deepEquals(left.drills.toArray(), right.drills.toArray())
                    || left.coverage != right.coverage || left.overload != right.overload)
                throw new AssertionError("Prepared geometry or order changed");
        }
    }

    public static void verify(WorldSnapshot map, PlanCatalog cat, PlanCatalog.Query request, Drill drill,
            MiningLayout plan) throws Exception {
        var worker = Executors.newSingleThreadExecutor();
        var cache = new PlanPreparation();
        long epoch = HeatmapGenerator.changeVersion();
        try {
            cat.publish(request);
            PlanRecovery.onGameThread(() -> {
                cache.schedule(worker, () -> map, epoch, cat, plan, plan.key(), drill);
                return null;
            });
            worker.submit(() -> {
            }).get(15, TimeUnit.SECONDS);
            var q = cat.query();
            q.draft = plan;
            q.exports = plan.exports() - 1;
            q.direction = -1;
            if (cache.take(q, drill, epoch + 1) != null)
                throw new AssertionError("Stale generation");
            q.exports++;
            if (cache.take(q, drill, epoch) != null)
                throw new AssertionError("Wrong output count");
            q.exports--;
            long time = System.nanoTime();
            var hit = cache.take(q, drill, epoch);
            long warm = System.nanoTime() - time;
            time = System.nanoTime();
            var fresh = new MiningPlanner().plan(() -> map, null, drill, q);
            long cold = System.nanoTime() - time;
            equivalent(fresh, hit);
            Log.info("SCHED @ warm_us @ cold_us @", request.target, warm / 1000, cold / 1000);
            PlanRecovery.onGameThread(() -> {
                var all = plan.subset(false, false);
                var collection = plan.subset(false, true);
                var drills = plan.subset(true, false);
                var rest = plan.deliveryPreview().plan;
                var union = new HashSet<>(collection.steps);
                union.addAll(rest.steps);
                if (!collection.steps.containsAll(drills.steps) || !union.containsAll(all.steps)
                        || collection.steps.size() + rest.steps.size() != all.steps.size()
                        || collection.remainingCost() + rest.remainingCost() != all.remainingCost())
                    throw new AssertionError("Partial construction mismatch");
                cache.schedule(worker, () -> map, epoch, cat, plan, plan.key(), drill);
                cache.clear();
                return null;
            });
            worker.submit(() -> {
            }).get(15, TimeUnit.SECONDS);
            q.found.clear();
            if (cache.take(q, drill, epoch) != null)
                throw new AssertionError("Cancelled request republished");
        } finally {
            worker.shutdownNow();
        }
    }
}
