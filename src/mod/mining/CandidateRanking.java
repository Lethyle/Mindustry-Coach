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
    static void select(List<MiningLayout> choices, boolean automatic) {
        select(choices, new ArrayList<>(choices), automatic, new IdentityHashMap<>());
    }

    private static boolean dominates(MiningLayout a, MiningLayout b) {
        return a != b && a.measuredDelivery >= b.measuredDelivery && a.exports() == b.exports()
                && a.reserved.equals(b.reserved) && Objects.equals(a.destination, b.destination)
                && a.coverage >= b.coverage && a.sacrificed <= b.sacrificed && a.blockedPorts <= b.blockedPorts
                && a.stalled <= b.stalled && a.bridgeCount <= b.bridgeCount && a.cost <= b.cost
                && a.links.size() <= b.links.size() && (a.cost < b.cost || a.links.size() < b.links.size());
    }

    // Diversity is evaluated only among measured, competitive layouts.
    static void select(List<MiningLayout> choices, List<MiningLayout> generated, boolean automatic,
            Map<MiningLayout, String> reasons) {
        var kept = new ArrayList<MiningLayout>();
        boolean delivered = automatic && choices.stream().anyMatch(m -> m.measuredDelivery > 0);

        for (var candidate : choices) {
            if (delivered && candidate.zeroDelivery()) {
                reasons.put(candidate, "zero delivery");
                continue;
            }
            var better = automatic ? choices.stream().filter(a -> dominates(a, candidate)).findFirst().orElse(null)
                    : null;
            if (better != null) {
                reasons.put(candidate, "dominated by " + (generated.indexOf(better) + 1));
                continue;
            }
            var similar = kept.stream()
                    .filter(a -> a.reserved.equals(candidate.reserved) && MiningVariants.similar(a, candidate)
                            && a.cost <= candidate.cost && a.measuredDelivery >= candidate.measuredDelivery - .025f)
                    .findFirst().orElse(null);
            if (similar != null)
                reasons.put(candidate, "similar to " + (generated.indexOf(similar) + 1));
            else if (kept.size() >= MiningVariants.LIMIT)
                reasons.put(candidate, "display limit");
            else {
                kept.add(candidate);
                reasons.put(candidate, "shown " + kept.size());
            }
        }
        var report = new StringBuilder(
                "id,strategy,beforeCompaction,links,coverage,cost,delivery,stalled,blockedPorts,decision\n");
        int id = 0;
        for (var m : generated)
            report.append(++id).append(',').append(m.strategy.replace(',', ' ')).append(',').append(m.beforeCompaction)
                    .append(',').append(m.links.size()).append(',').append(m.coverage).append(',').append(m.cost)
                    .append(',').append(m.measuredDelivery).append(',').append(m.stalled).append(',')
                    .append(m.blockedPorts).append(',').append(reasons.getOrDefault(m, "no device delivery gain"))
                    .append('\n');
        String csv = report.toString();
        var history = new CandidateHistory(generated);
        for (var m : kept) {
            m.candidateReport = csv;
            m.history = history;
        }
        choices.clear();
        choices.addAll(kept);
    }

    static void uniquePlans(List<MiningLayout> choices) {
        var seen = new Placements();
        choices.removeIf(m -> !seen.accept(m));
    }

    static final class Placements {
        private final Map<Map<Integer, List<Object>>, MiningLayout> seen = new HashMap<>();

        boolean accept(MiningLayout m) {
            if (m.plan == null || m.plan.steps.isEmpty())
                return true;
            var blocks = new HashMap<Integer, List<Object>>();
            for (var step : m.plan.steps) {
                int pos = arc.math.geom.Point2.pack(step.x, step.y);
                if (blocks.put(pos, Arrays.asList(step.block, step.rotation, step.config, m.filters.get(pos))) != null)
                    return true;
            }
            m.duplicateOf = seen.putIfAbsent(blocks, m);
            if (m.duplicateOf == null)
                return true;
            mod.planning.layout.SearchAudit.count("duplicatePlan");
            return false;
        }
    }

    static void rank(List<MiningLayout> choices) throws Exception {
        if (choices.isEmpty())
            return;
        long start = System.nanoTime();
        uniquePlans(choices);
        mod.planning.layout.SearchAudit.count("ranking", choices.size());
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
        // Input order tiebreaker.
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
        // Stop obsolete trials during long measurement windows, including parallel
        // candidates.
        entry.getValue().cancelled = m.input.cancelled;
        var result = FlowEstimate.completed(graph,
                entry.getValue().measure(graph, ((mindustry.world.blocks.distribution.Conveyor) belt).speed),
                entry.getValue().delivered);
        result.audit = entry.getValue().report;
        return result;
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
