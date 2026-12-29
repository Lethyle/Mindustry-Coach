/*
 * Format plan costs, remaining construction and flow rates for the HUD.
 *
 * Referenced by MiningPanel and PlanToolbar.
 * Uses MiningLayout, FlowLabels, DestinationFlow.
 */
package mod.ui;

import mindustry.Vars;

final class PlanDetails {
    final java.util.Map<mindustry.world.Block, Integer> blocks = new java.util.LinkedHashMap<>();
    final java.util.Map<mindustry.type.Item, Integer> costs;
    final float potential, output;
    final mod.mining.MiningLayout layout;

    PlanDetails(mod.mining.MiningLayout layout, java.util.Map<mindustry.type.Item, Integer> costs) {
        this.layout = layout;
        this.costs = costs;
        costs.putAll(layout.plan.materials());
        for (var step : layout.plan.steps)
            if (step.check(Vars.player.team()) == mod.planning.PlanStep.State.OPEN)
                blocks.merge(step.block, 1, Integer::sum);
        potential = layout.input == null ? 0 : layout.coverage * layout.input.unitRate;
        output = layout.input == null ? 0 : outputRate(layout);
    }

    private static float outputRate(mod.mining.MiningLayout layout) {
        if (layout.editable() && (layout.connectedCount() == 0
                || layout.links.stream().noneMatch(a -> a[4] != 0 && layout.receiver(a[2], a[3]) != null)))
            return 0;
        if (layout.evaluation == null || layout.evaluation.displayed == null || !layout.editable())
            return Math.max(0, layout.coverage * layout.input.unitRate - layout.overload);
        if (Double.isFinite(layout.evaluation.received))
            return Math.min((float) layout.evaluation.received, layout.coverage * layout.input.unitRate);
        float total = 0;
        for (var group : DestinationFlow.groups(layout))
            for (var e : group.meters)
                total += group.rate(e);
        return Math.min(total, layout.coverage * layout.input.unitRate);
    }

    static float flow(mod.mining.MiningLayout layout, mod.planning.layout.ProductionGraph.Link e) {
        var estimate = layout.evaluation;
        return estimate == null || estimate.displayed == null ? e.flow : estimate.displayed.getOrDefault(e, e.flow);
    }

    static String rate(float value) {
        return FlowLabels.number(value) + "/s";
    }

}
