package mod.planning;

import java.util.*;
import java.util.function.BooleanSupplier;

/**
 * A planner supplies its ordered steps and any conditions outside their
 * footprints.
 */
public final class BuildPlan {
    public final String summary;
    public final List<PlanStep> steps;
    final BooleanSupplier validContext;

    public BuildPlan(List<PlanStep> steps) {
        this(steps, () -> true);
    }

    public BuildPlan(List<PlanStep> steps, BooleanSupplier validContext) {
        this(steps, validContext, steps.size() + " blocks");
    }

    public BuildPlan(List<PlanStep> steps, BooleanSupplier validContext, String summary) {
        this.summary = summary;
        this.steps = Collections.unmodifiableList(new ArrayList<>(steps));
        this.validContext = Objects.requireNonNull(validContext);
    }
}
