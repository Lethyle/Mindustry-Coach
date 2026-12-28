/*
 * Deduplicate equivalent placements and compare measured delivery in stable candidate order.
 *
 * Referenced by MiningPlanner and MiningReplan.
 * Uses MiningLayout, FlowEstimate, FlowNetwork.
 */
package mod.mining;

import java.util.*;
import java.util.concurrent.CancellationException;
import mod.planning.PlanRecovery;
import mod.planning.layout.FlowEstimate;

final class CandidateRanking {
    static void uniquePlans(List<MiningLayout> choices) {
        var seen = new Placements();
        choices.removeIf(m -> !seen.accept(m));
    }

    static final class Placements {
        private final Set<Map<Integer, List<Object>>> seen = new HashSet<>();

        boolean accept(MiningLayout m) {
            if (m.plan == null || m.plan.steps.isEmpty())
                return true;
            var blocks = new HashMap<Integer, List<Object>>();
            for (var step : m.plan.steps) {
                int pos = arc.math.geom.Point2.pack(step.x, step.y);
                if (blocks.put(pos, Arrays.asList(step.block, step.rotation, step.config, m.filters.get(pos))) != null)
                    return true;
            }
            if (seen.add(blocks))
                return true;
            mod.planning.layout.SearchAudit.count("duplicatePlan");
            return false;
        }
    }

    // Capture live dependencies together. Only private networks advance on the
    // worker.
    static void rank(List<MiningLayout> choices) throws Exception {
        if (choices.isEmpty())
            return;
        long start = System.nanoTime();
        uniquePlans(choices);
        for (var candidate : choices)
            mod.planning.layout.SearchAudit.count("ranking");
        var pending = PlanRecovery.onGameThread(() -> {
            var jobs = new LinkedHashMap<MiningLayout, FlowNetwork>();
            for (var m : choices) {
                if (!m.editable() || Float.isFinite(m.measuredDelivery))
                    continue;
                var net = FlowNetwork.capture(m);
                if (net != null)
                    jobs.put(m, net);
            }
            return jobs;
        });
        // Apply paired evaluations in input order so completion timing cannot break
        // ties.
        var jobs = new ArrayList<>(pending.entrySet());
        boolean parallel = !mindustry.Vars.mobile && Runtime.getRuntime().availableProcessors() >= 4;
        for (int i = 0; i < jobs.size(); i++) {
            var first = jobs.get(i);
            var second = parallel && i + 1 < jobs.size() ? jobs.get(++i) : null;
            var other = second == null ? null : FlowEstimate.background(() -> simulate(second));
            try {
                apply(first, simulate(first));
                if (other != null)
                    apply(second, other.get());
            } finally {
                if (other != null && !other.isDone())
                    other.cancel(true);
            }
        }
        // Never compare a simulated delivery with an analytical estimate.
        if (choices.stream().allMatch(m -> Float.isFinite(m.measuredDelivery)))
            choices.sort(Comparator
                    .comparingLong(
                            (MiningLayout m) -> -Math.round(Math.min(m.measuredDelivery, m.activeTarget()) * 20d))
                    .thenComparingInt(m -> m.sacrificed).thenComparingInt(m -> m.blockedPorts).thenComparingInt(
                            m -> m.connectedCount() < m.exports() && m.measuredDelivery >= m.activeTarget() - .025f ? 0
                                    : m.stalled));
        mod.planning.PlanTiming.record("simulation", System.nanoTime() - start);
    }

    private static FlowEstimate simulate(Map.Entry<MiningLayout, FlowNetwork> entry) {
        var m = entry.getKey();
        if (m.input.cancelled.getAsBoolean())
            throw new CancellationException();
        var belt = m.input.belt == null ? mindustry.content.Blocks.conveyor : m.input.belt;
        var graph = m.graph();
        return FlowEstimate.completed(graph,
                entry.getValue().measure(graph, ((mindustry.world.blocks.distribution.Conveyor) belt).speed),
                entry.getValue().delivered);
    }

    private static void apply(Map.Entry<MiningLayout, FlowNetwork> entry, FlowEstimate evaluation) {
        var m = entry.getKey();
        m.evaluation = evaluation;
        m.measuredDelivery = entry.getValue().delivered;
        var parked = m.parkedLinks();
        m.stalled = 0;
        for (var sample : evaluation.values.entrySet()) {
            var e = sample.getKey();
            if (sample.getValue() == 0f && !parked.contains(arc.math.geom.Point2.pack(e.x, e.y)))
                m.stalled++;
        }
    }

}
