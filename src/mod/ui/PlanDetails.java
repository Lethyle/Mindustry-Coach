/*
 * Format plan costs, remaining construction and flow rates for the HUD.
 *
 * Referenced by GameGUI.
 * Uses MiningLayout, FlowLabels, HeatmapGenerator.
 */
package mod.ui;

import mindustry.Vars;
import mindustry.world.blocks.production.Drill;
import static mod.HeatmapGenerator.catalog;

final class PlanDetails {
    static String increase(mod.mining.MiningLayout layout) {
        var g = layout.input;
        if (g == null || g.unitRate <= 0)
            return "";
        int supplied = 0;
        for (int[] d : layout.drills) {
            int p = (d[1] + g.offset - g.bottom) * g.width + d[0] + g.offset - g.left;
            if (g.connected[p])
                supplied += g.score[p];
        }
        if (Float.isFinite(layout.baseline) && !layout.simulated())
            return "[lightgray]Existing network";
        float rate = Math.max(0,
                outputRate(layout) - (Float.isFinite(layout.baseline) ? layout.baseline : supplied * g.unitRate));
        return (layout.simulated() ? "[lightgray]Sim. " : "[lightgray]Est. ") + "[green]+" + FlowLabels.number(rate)
                + "[]/s[]";
    }

    private static float outputRate(mod.mining.MiningLayout layout) {
        if (!layout.reserved.isEmpty() && layout.connectedCount() == 0)
            return 0;
        if (layout.evaluation == null || layout.evaluation.displayed == null || !layout.editable())
            return Math.max(0, layout.coverage * layout.input.unitRate - layout.overload);
        if (Double.isFinite(layout.evaluation.received))
            return Math.min((float) layout.evaluation.received, layout.coverage * layout.input.unitRate);
        float total = 0;
        if ((layout.handEdited || !layout.terminals.isEmpty()) && layout.evaluation.values != null
                && layout.links.stream().anyMatch(a -> a[4] != 0)) {
            // Branches can leave before the handoff and drill pickups can join
            // after it. Use the actual discharge meters for the operation total.
            var ends = new java.util.HashSet<Integer>();
            for (var a : layout.links)
                if (a[4] != 0)
                    ends.add(arc.math.geom.Point2.pack(a[0], a[1]));
            for (var group : java.util.Arrays.asList(layout.graph().collection, layout.graph().delivery))
                for (var e : group)
                    if (ends.contains(arc.math.geom.Point2.pack(e.x, e.y)))
                        total += layout.evaluation.values.getOrDefault(e, 0f);
            return Math.min(total, layout.coverage * layout.input.unitRate);
        }
        for (var output : layout.graph().outputs)
            if (layout.connected(output.exit))
                total += flow(layout, output.exit);
        return total;
    }

    static String details(mod.mining.MiningLayout layout, String anchor,
            java.util.Map<mindustry.type.Item, Integer> costs) {
        int drills = 0, belts = 0, bridges = 0, crossings = 0;
        for (var step : layout.plan.steps) {
            if (step.check(Vars.player.team()) != mod.planning.PlanStep.State.OPEN)
                continue;
            if (step.block instanceof Drill)
                drills++;
            else if (step.block == mindustry.content.Blocks.itemBridge)
                bridges++;
            else if (step.block == mindustry.content.Blocks.junction)
                crossings++;
            else if (step.block instanceof mindustry.world.blocks.distribution.Conveyor)
                belts++;
        }
        costs.putAll(layout.plan.materials());
        StringBuilder text = new StringBuilder();
        for (var entry : catalog.entries())
            if (entry.key.equals(layout.key()))
                text.append("[accent]").append(entry.name).append("[]    ").append(
                        anchor == null ? layout.coverage + "/" + layout.total + " ore" : layout.drill.localizedName)
                        .append("\n");
        if (anchor == null && !layout.transport)
            text.append(drills).append(" drills  ");
        text.append(belts).append(" belts");
        if (bridges > 0)
            text.append("  ").append(bridges).append(" bridges");
        if (crossings > 0)
            text.append("  ").append(crossings).append(" junctions");
        if (!layout.deliveryOnly)
            for (var block : new java.util.LinkedHashSet<>(layout.devices.values()))
                text.append("\n[accent]").append(java.util.Collections.frequency(layout.devices.values(), block))
                        .append(" ").append(block.localizedName).append("[]");
        if (!costs.isEmpty()) {
            text.append("\n[lightgray]Total[]  ");
            costs.forEach((name, amount) -> text.append(amount).append(" ").append(name.localizedName).append("   "));
        }
        if (layout.editable()) {
            var graph = layout.graph();
            if (layout.handEdited) {
                int missing = graph.missingPickups(false);
                if (missing > 0)
                    text.append("\n[orange]").append(missing)
                            .append(missing == 1 ? " drill has no outlet[]" : " drills have no outlet[]");
            }
            float potential = layout.coverage * layout.input.unitRate;
            float output = outputRate(layout);
            float unused = (Math.round(potential * 100) - Math.round(output * 100)) / 100f;
            text.append("\n[lightgray]Potential[] ").append(rate(potential))
                    .append(layout.simulated() ? "\n[lightgray]Simulated out[] " : "\n[lightgray]Estimated out[] ")
                    .append(rate(output));
            if (!layout.reserved.isEmpty())
                text.append("\n[lightgray]Active target[] ").append(rate(layout.activeTarget()));
            if (unused > 0 && (!layout.simulated() || potential - output > 2f / 120f + .00001f
                    || !layout.reserved.isEmpty())) {
                boolean limited = layout.connectedCount() < layout.minimumExports();
                text.append(limited ? "\n[lightgray]Remaining " : "\n[orange]Flow restricted ").append(rate(unused))
                        .append("[]");
            }
            text.append("\n[#68e6bc]Collection[] ").append(graph.collection.size()).append("   [#64bfff]Delivery[] ")
                    .append(graph.delivery.size());
            if (layout.destination != null || !layout.assignments.isEmpty() || !layout.terminals.isEmpty())
                text.append("\n[lightgray]Destination supply assumes demand[]");
        }

        return text.toString().trim();
    }

    static float flow(mod.mining.MiningLayout layout, mod.planning.layout.ProductionGraph.Link e) {
        var estimate = layout.evaluation;
        return estimate == null || estimate.displayed == null ? e.flow : estimate.displayed.getOrDefault(e, e.flow);
    }

    static String rate(float value) {
        return FlowLabels.number(value) + "/s";
    }

}
