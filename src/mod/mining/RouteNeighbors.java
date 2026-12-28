/*
 * Resolve and cache nearby deposits encountered during a planning request.
 *
 * Referenced by MiningPlanner, MiningModules.
 * Uses OreVein, MiningLayout, LayoutGrid.
 */
package mod.mining;

import java.util.*;
import java.util.function.BiConsumer;
import mindustry.world.blocks.production.Drill;
import mod.planning.*;
import mod.planning.layout.*;
import mod.world.WorldSnapshot;
import mod.mining.MiningPlanner.Protection;

/**
 * One spatial index and one independent solve per encountered deposit per
 * request.
 */
final class RouteNeighbors {
    private final java.util.function.Function<OreVein, Protection> protection;
    private final WorldSnapshot map;
    private final RouteIndex<OreVein> index;
    private final Map<String, OreVein> sitesByKey = new HashMap<>();
    private final Map<Drill, Map<OreVein, MiningLayout>> independentPlans = new HashMap<>();
    private final DestinationField destinations;
    private final byte[] blocked, ore;
    private final boolean[] cores;
    private final MiningDemand demand;
    private final PlanCatalog.Query query;

    RouteNeighbors(WorldSnapshot map, List<OreVein> sites, DestinationField destinations, byte[] blocked,
            boolean[] cores, byte[] ore, MiningDemand demand, PlanCatalog.Query query,
            java.util.function.Function<OreVein, Protection> protection) {
        this.protection = protection;
        this.map = map;
        this.destinations = destinations;
        this.blocked = blocked;
        this.cores = cores;
        this.ore = ore;
        this.demand = demand;
        this.query = query;
        index = new RouteIndex<>(map.width, map.height);
        for (var site : sites) {
            index.add(site, site.tiles);
            sitesByKey.put(site.key(), site);
        }
    }

    private MiningLayout independent(OreVein vein, Drill drill) {
        var peer = MiningSite.create(map.width, map.height, vein, destinations, blocked, cores, ore, drill, drill.size,
                drill.sizeOffset);
        try {
            PlanRecovery.onGameThread(() -> {
                peer.configure(query, demand.network);
                return null;
            });
        } catch (Exception e) {
            throw new java.util.concurrent.CompletionException(e);
        }
        // No speculative reservations or recursive neighbor discovery in this solve.
        if (!peer.fixed.isEmpty() || peer.candidates.isEmpty())
            return new MiningLayout();
        if (protection.apply(vein) == Protection.LOCAL) {
            if (query != null && !query.bridges)
                MiningVariants.noBridges(peer);
            var local = new MiningLayout(new LayoutSearch(peer).collect(vein.tiles.size()), drill);
            local.input = peer;
            local.vein = vein;
            return local;
        }
        return MiningPlanner.solve(peer, vein, drill, map, blocked, true, query);
    }

    BiConsumer<LayoutGrid, LayoutResult> forSite(OreVein source, Drill preferred) {
        // Editor drafts refer to the previous snapshot. Resolve identity
        // before neighbor discovery, otherwise a deposit can reserve itself.
        OreVein canonical = sitesByKey.getOrDefault(source.key(), source);
        var plans = independentPlans.computeIfAbsent(preferred, ignored -> new HashMap<>());
        int reach = preferred.size;
        for (int id = 1; id <= mod.world.BlockRegistry.canonicalOreList.length; id++) {
            var tool = demand.choose(id, preferred);
            if (tool != null)
                reach = Math.max(reach, tool.size);
        }
        // Discovery radius only. A drill can extend size-1 tiles beyond its ore and
        // feed one more.
        return index.discover(canonical, reach, Comparator.comparingInt(v -> v.tiles.get(0)), (g, other) -> {
            reserveDeposit(g, other, map.width);
            if (protection.apply(other) == Protection.RESOURCE)
                return;
            var tool = demand.choose(other.oreType, preferred);
            if (tool == null)
                return;
            SearchAudit.count("neighborRequest");
            var peer = plans.computeIfAbsent(other, v -> {
                SearchAudit.count("neighborSolve");
                return independent(v, tool);
            });
            if (peer.links.isEmpty() || peer.plan == null && protection.apply(other) != Protection.LOCAL)
                return;
            String key = other.key() + " " + peer.coverage + "/" + peer.total;
            if (!g.interactions.contains(key))
                g.interactions += key + " ";
            for (int[] d : peer.drills) {
                int left = d[0] + tool.sizeOffset, bottom = d[1] + tool.sizeOffset;
                for (int i = 0; i < tool.size; i++) {
                    for (int j = -1; j <= tool.size; j++) {
                        mark(g, left + i, bottom + j, false);
                        mark(g, left + j, bottom + i, false);
                    }
                }
            }
            // The upstream network can be essential even outside the drill rim.
            // Delivery beyond the handoff remains free to move.
            for (var link : peer.graph().collection)
                mark(g, link.x, link.y, false);
            for (int[] a : peer.links) {
                mark(g, a[0], a[1], a[5] == 0);
                if (a[5] == 3) {
                    mark(g, a[0] + 1, a[1], false);
                    mark(g, a[0] - 1, a[1], false);
                    mark(g, a[0], a[1] + 1, false);
                    mark(g, a[0], a[1] - 1, false);
                }
            }
        });
    }

    static void reserveDeposit(LayoutGrid g, OreVein other, int width) {
        for (int tile : other.tiles)
            mark(g, tile % width, tile / width, false);
    }

    private static void mark(LayoutGrid g, int x, int y, boolean belt) {
        x -= g.left;
        y -= g.bottom;
        if (x <= 0 || x >= g.width - 1 || y <= 0 || y >= g.height - 1)
            return;
        int p = y * g.width + x;
        // A belt can be moved. It cannot downgrade a producer or its collection
        // contact.
        if (!belt)
            g.corridor.clear(p);
        else if (!g.production.get(p))
            g.corridor.set(p);
        g.production.set(p);
    }
}
