/*
 * Group ordered construction steps and calculate remaining material needs.
 *
 * Referenced by PlacementRules, MiningLayout, MiningPlanAdapter.
 * Uses PlanStep, ProductionGraph, PlanProgress.
 */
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

    public Map<mindustry.type.Item, Integer> materials() {
        Map<mindustry.type.Item, Integer> costs = new LinkedHashMap<>();
        for (var step : steps)
            if (step.check(mindustry.Vars.player.team()) == PlanStep.State.OPEN)
                for (var item : step.block.requirements)
                    costs.merge(item.item, Math.round(item.amount * mindustry.Vars.state.rules.buildCostMultiplier),
                            Integer::sum);
        return costs;
    }

    public int remainingCost() {
        return materials().values().stream().mapToInt(Integer::intValue).sum();
    }

    public BuildPlan transportOnly() {
        List<PlanStep> routes = new ArrayList<>();
        for (var step : steps)
            if (!(step.block instanceof mindustry.world.blocks.production.Drill))
                routes.add(step);
        // The native queue owns the drills. Never resubmit a cancelled drill,
        // but reject a route if another building has taken its footprint.
        var producers = drillsOnly();
        return new BuildPlan(routes, () -> {
            for (var drill : producers.steps)
                if (drill.check(mindustry.Vars.player.team()) == PlanStep.State.CONFLICT)
                    return false;
            return validContext.getAsBoolean();
        });
    }

    /** Keep native ordering, bridge configuration and snapshot validation. */
    public BuildPlan collectionOnly(mod.planning.layout.ProductionGraph graph) {
        Set<Long> local = new HashSet<>();
        for (var link : graph.collection)
            local.add(((long) link.x << 32) | (link.y & 0xffffffffL));
        List<PlanStep> selected = new ArrayList<>();
        for (var step : steps)
            if (step.role == PlanStep.Role.PRIMARY || local.contains(((long) step.x << 32) | (step.y & 0xffffffffL)))
                selected.add(step);
        return new BuildPlan(selected, validContext);
    }

    public BuildPlan deliveryOnly(mod.planning.layout.ProductionGraph graph) {
        var local = collectionOnly(graph);
        Set<PlanStep> fixed = new HashSet<>(local.steps);
        List<PlanStep> remaining = new ArrayList<>(steps);
        remaining.removeIf(fixed::contains);
        return new BuildPlan(remaining, () -> new PlanProgress().fits(local));
    }

    public BuildPlan drillsOnly() {
        List<PlanStep> drills = new ArrayList<>();
        for (var s : steps)
            if (s.block instanceof mindustry.world.blocks.production.Drill)
                drills.add(s);
        return new BuildPlan(drills, validContext);
    }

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
