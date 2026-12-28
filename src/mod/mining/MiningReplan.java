/*
 * Regenerate collection and delivery choices while keeping the selected drill footprint.
 *
 * Referenced by MiningPlanner.
 * Uses DeliveryEdit, CandidateRanking, MiningSite.
 */
package mod.mining;

import mod.planning.PlanCatalog;
import mindustry.world.blocks.production.Drill;
import mod.planning.layout.*;
import mod.planning.layout.DestinationField;
import mod.planning.PlanRecovery;
import java.util.*;
import java.util.concurrent.*;
import mod.world.WorldSnapshot;

final class MiningReplan {
    static MiningLayout expand(MiningLayout chosen, PlanCatalog.Query query, WorldSnapshot map, byte[] blocked,
            boolean[] goals, byte[] ore, DestinationField field, RouteNeighbors neighbors, MiningDemand demand)
            throws Exception {
        if (query == null || !query.explore || query.queued != null || !chosen.editable())
            return chosen;
        var q = query.forNeighbor();
        q.draft = chosen;
        q.delivery = query.delivery;
        q.exports = chosen.exports();
        long start = System.nanoTime();
        var expanded = edit(q, map, blocked, goals, ore, field, neighbors, demand);
        mod.planning.PlanTiming.record("directions", System.nanoTime() - start);
        return expanded.plan == null ? chosen : expanded;
    }

    static MiningLayout edit(PlanCatalog.Query q, WorldSnapshot map, byte[] blocked, boolean[] goals, byte[] ore,
            DestinationField field, RouteNeighbors neighbors, MiningDemand demand) throws Exception {
        MiningLayout current = q.draft;
        boolean locked = current.deliveryOnly;
        MiningLayout base = locked || current.original == null ? current : current.original;
        var drill = current.drill;
        var vein = current.vein;
        q.modular = current.lanes > 0;
        MiningSite site = MiningSite.create(map.width, map.height, vein, field, blocked, goals, ore, drill, drill.size,
                drill.sizeOffset);
        PlanRecovery.onGameThread(() -> {
            if (locked) {
                var full = new mod.planning.BuildPlan(MiningPlanAdapter.steps(current, current.input.belt));
                for (var step : full.collectionOnly(current.graph()).steps) {
                    var out = step.output;
                    if (out == null || step.check(mindustry.Vars.player.team()) != mod.planning.PlanStep.State.DONE)
                        continue;
                    int p = (step.y - site.bottom) * site.width + step.x - site.left;
                    int next = (out.y - site.bottom) * site.width + out.x - site.left;
                    site.retained.put(p, next);
                }
            }
            site.configure(q, demand.network);
            return null;
        });
        if (!q.bridges)
            MiningVariants.noBridges(site);
        // A replan may change exits but cannot trade away any of the player's drills.
        site.candidates.clear();
        for (int[] a : current.drills)
            site.retain(a[0], a[1]);
        Collections.sort(site.fixed);
        if (site.fixed.size() != current.drills.size())
            return new MiningLayout("Drill footprint changed");
        int count = q.exports;
        if (q.target != null && (!q.selectedExits.isEmpty() || current.complete != null
                || !current.assignments.isEmpty() || count < current.exports())) {
            if (q.delivery != null && q.delivery.rotation >= 0 && q.selectedExits.size() > 1)
                return new MiningLayout("Select one output for this entrance or choose the building center");
            var edit = new DeliveryEdit(current, site, map.width, blocked);
            var variants = edit.choices(q, neighbors == null ? null : neighbors.forSite(vein, drill));
            return finish(variants, current, q, false);
        }
        if (q.delivery != null && q.delivery.rotation >= 0 && count > 1)
            return new MiningLayout("One entrance accepts one belt. Reduce outputs or select the building center");
        var discover = neighbors == null ? null : neighbors.forSite(vein, drill);
        boolean all = !locked && q.direction < 0;
        List<MiningLayout> options = new ArrayList<>();
        if (all && !current.deliveryOnly && base.exports() == count && Objects.equals(base.destination, q.delivery))
            options.add(current.transport && !base.transport ? base.transportPreview()
                    : q.target == null ? base : base.copy());
        var placements = new CandidateRanking.Placements();
        options.forEach(placements::accept);
        byte[] fixture = locked || q.modular ? null : new LayoutFixture(site, vein.tiles.size()).encodeLocal();
        List<ProductionGraph> retained = new ArrayList<>();
        retained.add(base.graph());
        if (!locked)
            base.graph().reverseRows().ifPresent(retained::add);
        boolean redirect = !Objects.equals(q.delivery, current.destination);
        if (redirect && !locked) {
            for (var option : current.options)
                if (option != base && option.editable() && MiningVariants.sameDrills(current, option))
                    retained.add(option.graph());
        }
        for (int face : all ? (redirect ? new int[] { -1, 0, 1, 2, 3 } : new int[] { 0, 1, 2, 3 })
                : new int[] { q.direction }) {
            List<ProductionGraph> seeds = new ArrayList<>(retained);
            if (!locked && !q.modular) {
                var local = LayoutFixture.read(new java.io.ByteArrayInputStream(fixture)).grid;
                local.cancelled = site.cancelled;
                var independent = new LayoutSearch(local).collect(vein.tiles.size(), face);
                if (independent.placements.size() == site.fixed.size() && !independent.links.isEmpty())
                    seeds.add(ProductionGraph.analyze(local, independent, vein.oreType));
            }

            for (var seed : seeds) {
                if (site.cancelled.getAsBoolean())
                    throw new CancellationException();
                java.util.function.Supplier<LayoutResult> build = () -> CollectorRouting.route(site, seed, count, face,
                        locked);
                LayoutResult result = RouteCoordination.resolve(site, discover, build, ignored -> build.get());
                if (result == null)
                    continue;
                if (all && !q.modular)
                    CollectorNetworkSearch.compact(site, result);
                var layout = MiningPlanner.publishRoute(site, site, vein, drill, map, blocked, true, result);
                if (layout.plan == null)
                    continue;
                layout.edit = new MiningLayout.Edit(seed, count, face, locked, all && !q.modular, site);
                layout.original = base;
                layout.lanes = current.lanes;
                layout.direction = all ? -1 : face;
                layout.strategy = "Collection";
                if (layout.exports() != count)
                    continue;
                if (options.stream().noneMatch(o -> Arrays.deepEquals(o.links.toArray(), layout.links.toArray()))) {
                    var candidate = current.deliveryOnly ? layout.deliveryPreview()
                            : current.transport ? layout.transportPreview() : layout;
                    if (placements.accept(candidate))
                        options.add(candidate);
                }
            }
        }
        return finish(options, current, q, all);
    }

    // A crossfeed can relocate the unused socket. Compare the same
    // output slots, independent of their final placement.
    private static BitSet disconnected(MiningLayout layout) {
        var result = new BitSet();
        var outputs = layout.graph().outputs;
        for (int i = 0; i < outputs.size(); i++)
            if (!layout.connected(outputs.get(i).exit))
                result.set(i);
        return result;
    }

    private static void validate(List<MiningLayout> options) throws Exception {
        PlanRecovery.onGameThread(() -> {
            options.removeIf(m -> !new mod.planning.PlanProgress().fits(m.plan));
            for (var m : options)
                m.cost = m.plan.remainingCost();
            return null;
        });
    }

    private static MiningLayout finish(List<MiningLayout> options, MiningLayout current, PlanCatalog.Query q,
            boolean all) throws Exception {
        int count = q.exports;
        validate(options);
        if (options.isEmpty())
            return new MiningLayout("No legal route for those exits");
        options.sort(Comparator.comparingLong((MiningLayout m) -> Math.round(m.overload * 100000d))
                .thenComparingInt(m -> m.blockedPorts).thenComparingInt(m -> m.cost)
                .thenComparingInt(m -> CollectorRouting.spread(m.graph()))
                .thenComparingLong(m -> -Math
                        .round(m.graph().outputs.stream().mapToDouble(o -> o.exit.flow * o.exit.flow).sum() * 100000d))
                .thenComparingInt(m -> m.links.size()));
        CandidateRanking.rank(options);
        // Only spend extra blocks on a reproducible gain over the same parked layout.
        var plain = new HashMap<BitSet, Float>();
        for (var m : options)
            if (m.devices.isEmpty())
                plain.put(disconnected(m), m.measuredDelivery);
        options.removeIf(m -> !current.deliveryOnly && !m.devices.isEmpty() && !m.devices.equals(current.devices)
                && !(Math.min(m.measuredDelivery, m.activeTarget()) > plain.getOrDefault(disconnected(m), Float.NaN)
                        + .05f));
        if (options.isEmpty())
            return new MiningLayout("No legal route for those exits");
        List<MiningLayout> distinct = new ArrayList<>();
        for (var option : options)
            if (distinct.stream()
                    .noneMatch(o -> o.reserved.equals(option.reserved) && MiningVariants.similar(o, option)))
                distinct.add(option);
        options.retainAll(distinct);
        if (all && q.target == null) {
            for (var other : current.options)
                if (options.size() < MiningVariants.LIMIT && other != current
                        && Objects.equals(other.destination, q.delivery) && other.editable() && other.exports() == count
                        && options.stream().noneMatch(o -> MiningVariants.similar(o, other)))
                    options.add(other);
        }
        CandidateRanking.uniquePlans(options);
        // Keep useful alternatives. Reject expensive detours to the same target
        // when they provide no measurable delivery or coverage benefit.
        if (all && options.size() > 1) {
            var best = options.get(0);
            options.removeIf(m -> m != best && m.links.size() > best.links.size() * 3 / 2 && m.cost > best.cost
                    && m.coverage <= best.coverage && m.blockedPorts >= best.blockedPorts
                    && m.sacrificed >= best.sacrificed && m.stalled >= best.stalled && m.exports() == best.exports()
                    && m.measuredDelivery <= best.measuredDelivery + 2f / 120f && m.reserved.equals(best.reserved)
                    && Objects.equals(m.destination, best.destination));
        }
        if (options.size() > MiningVariants.LIMIT)
            options.subList(MiningVariants.LIMIT, options.size()).clear();
        for (var option : options)
            option.options = Collections.unmodifiableList(options);
        return options.get(0);
    }
}
