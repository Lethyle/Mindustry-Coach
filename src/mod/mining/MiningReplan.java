/*
 * Regenerate collection and delivery choices while keeping the selected drill footprint.
 *
 * Referenced by MiningPlanner.
 * Uses DeliveryEdit, CandidateRanking, MiningSite.
 */
package mod.mining;

import mod.planning.PlanCatalog;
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
                drill.sizeOffset, current.input instanceof MiningSite original ? original.extraPadding : 0, demand);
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
        boolean all = !locked && q.direction < 0;
        List<MiningLayout> options = new ArrayList<>();
        if (all && base.exports() == count && Objects.equals(base.destination, q.delivery))
            options.add(current.transport && !base.transport ? base.transportPreview()
                    : q.target == null ? base : base.copy());
        if (all && q.target == null) {
            for (var other : current.options)
                if (other != current && Objects.equals(other.destination, q.delivery) && other.editable())
                    options.add(other);
            // An edit needs its own starting geometry, never the discarded trial pool.
            for (var option : options)
                option.options = Collections.singletonList(option);
        }
        var discover = neighbors == null ? null : neighbors.forSite(vein, drill);
        var arrangements = new ArrayList<>(options);
        directions(options, current, base, q, site, site, map, blocked, discover, count, all);
        if (all && q.target == null && !q.modular) {
            // Different drill footprints can expose different exits. Carry the
            // connected route forward even when a new collection trial fails.
            int extra = (int) Math.sqrt(base.drills.size()) - 1;
            // Each additional output requires another partition and a separate
            // delivery route on every face.
            extra /= Math.max(1, base.exports());
            for (var option : arrangements) {
                if (extra <= 0)
                    break;
                if (option == base || (base.coverage - option.coverage) * site.unitRate > base.overload + .00001f
                        || MiningVariants.sameDrills(base, option))
                    continue;
                var grid = site.copyForSearch();
                grid.belt = site.belt;
                grid.cancelled = site.cancelled;
                grid.fixed.clear();
                for (var anchor : option.drills)
                    grid.retain(anchor[0], anchor[1]);
                if (grid.fixed.size() != option.drills.size())
                    continue;
                Collections.sort(grid.fixed);
                extra--;
                directions(options, option, option, q, site, grid, map, blocked, discover, option.exports(), true);
            }
        }
        return finish(options, current, q, all);
    }

    private static void directions(List<MiningLayout> options, MiningLayout current, MiningLayout base,
            PlanCatalog.Query q, MiningSite site, LayoutGrid grid, WorldSnapshot map, byte[] blocked,
            java.util.function.BiConsumer<LayoutGrid, LayoutResult> discover, int count, boolean all) {
        var vein = current.vein;
        var drill = current.drill;
        boolean locked = current.deliveryOnly;
        LayoutGrid baseline = locked || q.modular ? null : grid.copyForSearch();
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
            if (baseline != null) {
                var local = baseline.copyForSearch();
                local.belt = site.belt;
                local.cancelled = grid.cancelled;
                var independent = new LayoutSearch(local).collect(vein.tiles.size(), face);
                if (independent.placements.size() == grid.fixed.size() && !independent.links.isEmpty())
                    seeds.add(ProductionGraph.analyze(local, independent, vein.oreType));
            }

            for (int i = 0; i < seeds.size(); i++) {
                var seed = seeds.get(i);
                // Face, requested output count and grid are fixed within this loop.
                if (seeds.subList(0, i).stream().anyMatch(previous -> CollectorRouting.sameInputs(previous, seed)))
                    continue;
                if (grid.cancelled.getAsBoolean())
                    throw new CancellationException();
                java.util.function.Supplier<LayoutResult> build = () -> CollectorRouting.route(grid, seed, count, face,
                        locked);
                LayoutResult result = RouteCoordination.resolve(grid, discover, build, ignored -> build.get());
                if (result == null)
                    continue;
                int before = result.links.size();
                if (all && !q.modular)
                    CollectorNetworkSearch.compact(grid, result);
                var layout = MiningPlanner.publishRoute(site, grid, vein, drill, map, blocked, true, result);
                if (layout.plan == null)
                    continue;
                layout.edit = new MiningLayout.Edit(seed, count, face, locked, all && !q.modular, grid);
                layout.original = base;
                layout.lanes = current.lanes;
                layout.direction = all ? -1 : face;
                layout.strategy = "Collection "
                        + (face < 0 ? "auto" : new String[] { "east", "north", "west", "south" }[face]);
                layout.beforeCompaction = all && !q.modular ? before : -1;
                if (layout.exports() != count)
                    continue;
                options.add(current.deliveryOnly ? layout.deliveryPreview()
                        : current.transport ? layout.transportPreview() : layout);
            }
        }
    }

    // Crossfeeds can move spare sockets. Output slots remain stable.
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
        var generated = new ArrayList<>(options);
        validate(options);
        var rejected = new IdentityHashMap<MiningLayout, String>();
        for (var option : generated)
            if (!options.contains(option))
                rejected.put(option, "placement conflict");
        if (options.isEmpty())
            return new MiningLayout("No legal route for those exits");
        options.sort(Comparator.comparingLong((MiningLayout m) -> Math.round(m.overload * 100000d))
                .thenComparingInt(m -> m.blockedPorts).thenComparingInt(m -> m.cost)
                .thenComparingInt(m -> CollectorRouting.spread(m.graph()))
                .thenComparingLong(m -> -Math
                        .round(m.graph().outputs.stream().mapToDouble(o -> o.exit.flow * o.exit.flow).sum() * 100000d))
                .thenComparingInt(m -> m.links.size()));
        if (all && q.target == null)
            CandidateRanking.rank(options, generated, rejected);
        else
            CandidateRanking.rank(options);
        for (var option : generated)
            if (!options.contains(option) && !rejected.containsKey(option))
                rejected.put(option, "duplicate of " + (generated.indexOf(option.duplicateOf) + 1));
        // Only spend extra blocks on a reproducible gain over the same parked layout.
        var plain = new HashMap<BitSet, Float>();
        for (var m : options)
            if (m.devices.isEmpty())
                plain.merge(disconnected(m), m.measuredDelivery, Math::max);
        options.removeIf(m -> !current.deliveryOnly && !m.devices.isEmpty() && !m.devices.equals(current.devices)
                && !(Math.min(m.measuredDelivery, m.activeTarget()) > plain.getOrDefault(disconnected(m), Float.NaN)
                        + .05f));
        if (options.isEmpty())
            return new MiningLayout("No legal route for those exits");
        CandidateRanking.select(options, generated, all, rejected);
        for (var option : options)
            option.options = Collections.unmodifiableList(options);
        return options.get(0);
    }
}
