/*
 * Resolve a request by reusing suitable work or starting a fresh search.
 *
 * Referenced by MiningPlanner.
 * Uses BuildPlan, PlanProgress, PlanRecovery.
 */
package mod.planning;

import java.util.concurrent.*;
import java.util.function.Function;

/**
 * One instance per planner. Choose reuse or a new search on the scanner worker.
 */
public final class PlanResolver<T> {
    private final Function<T, BuildPlan> describe;
    private final PlanProgress progress = new PlanProgress();

    public PlanResolver(Function<T, BuildPlan> describe) {
        this.describe = describe;
    }

    /**
     * Only the published plan may be continued. A historical detour can still fit
     * after its obstacle disappears without being the best route.
     */
    public T resolve(T active, Callable<T> search) throws Exception {
        BuildPlan plan = active == null ? null : describe.apply(active);
        if (plan != null && !plan.steps.isEmpty()
                && PlanRecovery.onGameThread(() -> progress.fits(plan) && progress.finished < plan.steps.size()))
            return active;
        return search.call();
    }
}
