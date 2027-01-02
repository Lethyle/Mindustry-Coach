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

    // Compare every measurement with the same target. Pairwise fuzzy comparisons
    // are not transitive and rounding to buckets can split nearly identical rates.
    private static final float precision = .025f;

    private static float delivered(MiningLayout m) {
        return Float.isFinite(m.measuredDelivery) ? Math.min(m.measuredDelivery, m.activeTarget()) : 0;
    }

    private static boolean supplied(MiningLayout m) {
        return m.overload <= .00001f && delivered(m) > 0 && delivered(m) + precision >= m.activeTarget();
    }

    private static int bends(MiningLayout m) {
        var outgoing = new HashMap<Integer, int[]>();
        for (var link : m.links)
            if (link[5] == 0)
                outgoing.put(arc.math.geom.Point2.pack(link[0], link[1]), link);
        int bends = 0;
        for (var link : outgoing.values()) {
            var next = outgoing.get(arc.math.geom.Point2.pack(link[2], link[3]));
            if (next != null && (link[2] - link[0] != next[2] - next[0] || link[3] - link[1] != next[3] - next[1]))
                bends++;
        }
        return bends;
    }

    private static void shortlist(List<MiningLayout> choices, Map<MiningLayout, String> reasons) {
        boolean complete = choices.stream().anyMatch(CandidateRanking::supplied);
        float peak = (float) choices.stream().mapToDouble(CandidateRanking::delivered).max().orElse(0);
        // Where no trial sustains its target, preserve the best measured throughput.
        choices.removeIf(m -> {
            String reason = null;
            if (peak > 0 && !Float.isFinite(m.measuredDelivery))
                reason = "unmeasured delivery";
            else if (peak > 0 && delivered(m) <= 0)
                reason = "zero delivery";
            else if (complete ? !supplied(m) : delivered(m) + precision < peak)
                reason = "insufficient delivery";
            if (reason == null)
                return false;
            reasons.put(m, reason);
            return true;
        });
        int coverage = choices.stream().mapToInt(m -> m.coverage).max().orElse(0);
        choices.removeIf(m -> {
            if (m.coverage == coverage)
                return false;
            reasons.put(m, "lower feasible coverage");
            return true;
        });
        choices.sort(Comparator.comparingInt((MiningLayout m) -> m.stalled).thenComparing(construction(choices)));
    }

    private static Comparator<MiningLayout> construction(List<MiningLayout> choices) {
        var effort = new IdentityHashMap<MiningLayout, Integer>();
        // Price one turn as one belt. Ore already missed by the drills can
        // distinguish two routes, but is not worth an unlimited detour.
        for (var m : choices)
            effort.put(m, m.cost + bends(m) + m.sacrificed);
        return Comparator.comparingInt((MiningLayout m) -> m.blockedPorts).thenComparingInt(effort::get)
                .thenComparingInt(m -> m.links.size()).thenComparingInt(m -> m.bridgeCount)
                .thenComparingInt(m -> m.cost);
    }

    // Give a different exit room to clear the drill bank. Beyond that,
    // a longer path needs a real advantage in cost, bends, ports or reuse.
    private static boolean detour(MiningLayout a, MiningLayout b) {
        if (a.stalled > b.stalled || a.blockedPorts > b.blockedPorts || a.bridgeCount > b.bridgeCount
                || a.cost >= b.cost || a.links.size() >= b.links.size() || a.handoffs.size() < b.handoffs.size()
                || !Objects.equals(a.destination, b.destination) || !a.reserved.equals(b.reserved))
            return false;
        if (a.input == null || b.input == null || a.vein == null || b.vein == null)
            return false;
        int allowance = a.input.side;
        for (var output : b.graph().outputs) {
            int distance = Integer.MAX_VALUE;
            for (var prior : a.graph().outputs)
                distance = Math.min(distance,
                        Math.abs(output.exit.x - prior.exit.x) + Math.abs(output.exit.y - prior.exit.y));
            if (distance != Integer.MAX_VALUE)
                allowance = Math.max(allowance, distance);
        }
        int saving = Math.max(0, bends(a) - bends(b));
        return b.links.size() - a.links.size() > allowance + saving && b.cost - a.cost > allowance + saving;
    }

    // Before measurement an unseen route can at best have no stalls and
    // deliver its full target. A proven winner can eliminate an inferior
    // version of the same route even under that optimistic assumption.
    private static String excluded(MiningLayout candidate, List<MiningLayout> winners, List<MiningLayout> generated) {
        if (winners.isEmpty())
            return null;
        if (candidate.coverage < winners.get(0).coverage)
            return "lower feasible coverage";
        for (var winner : winners) {
            if (detour(winner, candidate))
                return "detour versus " + (generated.indexOf(winner) + 1);
            if (MiningVariants.similar(winner, candidate)) {
                // Pruned, unmeasured variants have no proven delivery disadvantage.
                boolean dominated = winner.measuredDelivery >= candidate.measuredDelivery
                        && winner.cost < candidate.cost && winner.links.size() <= candidate.links.size()
                        && winner.blockedPorts <= candidate.blockedPorts && winner.bridgeCount <= candidate.bridgeCount
                        && winner.sacrificed <= candidate.sacrificed && winner.stalled <= candidate.stalled;
                return (dominated ? "dominated by " : "similar to ") + (generated.indexOf(winner) + 1);
            }
        }
        return winners.size() >= MiningVariants.LIMIT ? "display limit" : null;
    }

    // Diversity is evaluated only among measured, competitive layouts.
    static void select(List<MiningLayout> choices, List<MiningLayout> generated, boolean automatic,
            Map<MiningLayout, String> reasons) {
        var kept = new ArrayList<MiningLayout>();
        if (automatic)
            shortlist(choices, reasons);

        for (var candidate : choices) {
            if (automatic) {
                String reason = excluded(candidate, kept, generated);
                if (reason != null) {
                    reasons.put(candidate, reason);
                    continue;
                }
            }
            var similar = automatic ? null
                    : kept.stream()
                            .filter(a -> MiningVariants.similar(a, candidate) && a.cost <= candidate.cost
                                    && a.measuredDelivery >= candidate.measuredDelivery - precision)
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
        // The first generated layout is not necessarily the recommendation.
        for (var candidate : generated)
            if (!kept.isEmpty() && candidate != kept.get(0) && candidate.strategy.equals("Recommended"))
                candidate.strategy = "Original layout";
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
        rank(choices, null, null);
    }

    static void rank(List<MiningLayout> choices, List<MiningLayout> generated, Map<MiningLayout, String> reasons)
            throws Exception {
        if (choices.isEmpty())
            return;
        long start = System.nanoTime();
        uniquePlans(choices);
        boolean ordered = reasons != null
                && choices.stream().allMatch(m -> m.devices.isEmpty() && !Float.isFinite(m.measuredDelivery));
        if (ordered)
            choices.sort(Comparator.comparingInt((MiningLayout m) -> -m.coverage).thenComparing(construction(choices)));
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
        var winners = new ArrayList<MiningLayout>();
        // Select pairs in input order even on one worker. This also keeps
        // exported trial decisions identical across processor counts.
        for (int i = 0; i < jobs.size(); i += 2) {
            var first = jobs.get(i);
            var second = i + 1 < jobs.size() ? jobs.get(i + 1) : null;
            String skip = ordered ? excluded(first.getKey(), winners, generated) : null;
            String skipOther = ordered && second != null ? excluded(second.getKey(), winners, generated) : null;
            if (skip != null)
                reasons.put(first.getKey(), skip);
            if (skipOther != null)
                reasons.put(second.getKey(), skipOther);
            var other = second == null || !parallel || skipOther != null || skip != null ? null
                    : FlowEstimate.background(() -> simulate(second));
            try {
                if (skip == null)
                    apply(first, simulate(first));
                if (second != null && skipOther == null)
                    apply(second, other == null ? simulate(second) : other.get());
                if (ordered)
                    for (int j = i; j < Math.min(i + 2, jobs.size()); j++) {
                        var candidate = jobs.get(j).getKey();
                        if (candidate.stalled == 0 && supplied(candidate)
                                && excluded(candidate, winners, generated) == null)
                            winners.add(candidate);
                    }
            } finally {
                if (other != null && !other.isDone())
                    other.cancel(true);
            }
        }
        if (ordered)
            choices.removeIf(reasons::containsKey);
        else if (choices.stream().allMatch(m -> Float.isFinite(m.measuredDelivery)))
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
