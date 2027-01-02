/*
 * Generate repeated drill rows with dedicated collection lanes.
 *
 * Referenced by MiningPlanner.
 * Uses LayoutResult, MiningLayout, LayoutGrid.
 */
package mod.mining;

import java.util.*;
import mindustry.world.blocks.production.Drill;
import mod.planning.*;
import mod.planning.layout.*;
import mod.world.WorldSnapshot;

/**
 * Repeated pairs of drill rows. Each center line owns its entire path to a
 * separate input.
 */
final class MiningModules {
    static MiningLayout plan(WorldSnapshot map, OreVein source, PlanCatalog.Query q, Drill drill,
            DestinationField field, byte[] blocked, boolean[] goals, byte[] ore, MiningDemand demand,
            RouteNeighbors routes) throws Exception {
        if (q.delivery != null && q.delivery.rotation >= 0 && q.lanes > 1)
            return failure(q, "Choose a whole building for multiple belts");
        int w = map.width, s = drill.size;
        int click = q.click >= 0 ? q.click : field.closest(source.tiles);
        int x = click % w, y = click / w;
        float rate = 60f / drill.getDrillTime(MiningDemand.item(source.oreType));
        int pairs = (int) Math.ceil(q.belt.displayedSpeed / (2d * s * s * rate) - 1e-6);
        if (pairs < 1 || pairs > Math.max(w, map.height) / s)
            return failure(q, "No room for a full belt");
        // A center can move one module length. Include the far edge of
        // that module so legal drills near the search boundary score fully.
        int reach = Math.max(pairs * s, q.lanes * (2 * s + 1));
        int radius = reach + (reach + 1) / 2;
        OreVein local = new OreVein();
        local.original = source.key();
        local.oreType = source.oreType;
        for (int p : source.tiles)
            if (Math.abs(p % w - x) <= radius && Math.abs(p / w - y) <= radius)
                local.tiles.add(p);
        if (local.tiles.isEmpty())
            return failure(q, "Select the deposit again");
        var g = MiningSite.create(w, map.height, local, field, blocked, goals, ore, drill, s, drill.sizeOffset, 0,
                demand);
        PlanRecovery.onGameThread(() -> {
            g.configure(q, demand.network);
            return null;
        });
        BitSet legal = new BitSet();
        for (int p : g.candidates)
            if (g.score[p] == s * s)
                legal.set(p);
        BitSet pinned = new BitSet();
        if (q.queued != null) {
            for (int[] d : q.queued.drills) {
                int p = (d[1] + g.offset - g.bottom) * g.width + d[0] + g.offset - g.left;
                if (p < 0 || p >= g.size || !legal.get(p) && !g.fixed.contains(p))
                    return failure(q, "Fixed drill unavailable");
                pinned.set(p);
            }
            legal = pinned;
        }
        var discover = routes == null ? null : routes.forSite(source, drill);
        List<MiningLayout> options = new ArrayList<>();
        int length = pairs * s, breadth = q.lanes * (2 * s + 1);
        for (int dir = 0; dir < 4; dir++) {
            boolean horizontal = dir % 2 == 0;
            int width = horizontal ? length : breadth, height = horizontal ? breadth : length;
            MiningLayout best = null;
            int trials = 0;
            for (int origin : origins(g, legal, x, y, width, height)) {
                if (g.cancelled.getAsBoolean())
                    throw new java.util.concurrent.CancellationException();
                var result = rows(g, legal, origin, dir, pairs, q.lanes);
                if (result == null || !pinned.isEmpty() && result.placements.size() != pinned.cardinality())
                    continue;
                trials++;
                result = coordinated(g, result, dir, length, q.lanes, discover);
                if (result != null && (g.delivery == null || g.delivery.finish(result.links))) {
                    var layout = new MiningLayout(result, drill);
                    layout.vein = local;
                    layout.destination = q.delivery;
                    layout.snapshot = map;
                    layout.input = g.copyWithPeers();
                    layout.input.belt = g.belt;
                    layout.input.cancelled = g.cancelled;
                    layout.total = layout.coverage;
                    MiningPlanner.measureRoute(layout, g);
                    layout.overload = Math.max(layout.overload, layout.coverage * g.unitRate - q.lanes * g.beltRate);
                    layout.lanes = q.lanes;
                    layout.strategy = "Paired rows   " + new String[] { "East", "North", "West", "South" }[dir];
                    layout.plan = MiningPlanAdapter.describe(layout, w, blocked, g);
                    best = q.queued == null ? layout : layout.transportPreview();
                    break;
                }
                if (trials >= 6)
                    break;
            }
            if (best != null)
                options.add(best);
        }
        if (options.isEmpty())
            return failure(q, "No full rows fit. Try another location");
        options.sort(Comparator.comparingInt(a -> a.links.size()));
        for (var option : options)
            option.options = Collections.unmodifiableList(options);
        return options.get(0);
    }

    private static MiningLayout failure(PlanCatalog.Query q, String text) {
        MiningLayout m = new MiningLayout(text);
        m.transport = q.queued != null;
        if (m.transport)
            m.drill = q.queued.drill;
        return m;
    }

    // Visit legal lower-left anchors by distance from the click to the center.
    // A diamond inscribed in the captured rectangle misses valid corner sites.
    static List<Integer> origins(LayoutGrid g, BitSet legal, int x, int y, int width, int height) {
        var starts = new ArrayList<Integer>();
        for (int p = legal.nextSetBit(0); p >= 0; p = legal.nextSetBit(p + 1))
            if (p % g.width + width < g.width && p / g.width + height < g.height)
                starts.add(p);
        starts.sort(Comparator
                .comparingInt((Integer p) -> Math.abs(g.x(p) + width / 2 - x) + Math.abs(g.y(p) + height / 2 - y))
                .thenComparingInt(g::x).thenComparingInt(g::y));
        return starts;
    }

    static LayoutResult rows(LayoutGrid g, BitSet legal, int start, int dir, int pairs, int lanes) {
        int along = dir % 2 == 0 ? 1 : g.width, across = dir % 2 == 0 ? g.width : 1;
        LayoutResult r = new LayoutResult();
        for (int lane = 0; lane < lanes; lane++) {
            int base = start + lane * (2 * g.side + 1) * across;
            for (int i = 0; i < pairs; i++)
                for (int j = 0; j < 2; j++) {
                    int p = base + i * g.side * along + j * (g.side + 1) * across;
                    if (!legal.get(p))
                        return null;
                    r.placements.add(new int[] { g.anchorX(p), g.anchorY(p) });
                    r.coverage += g.score[p];
                }
            for (int i = 0; i < pairs * g.side; i++) {
                int p = base + g.side * across + i * along;
                if (!clear(g, p))
                    return null;
                int next = p + (dir < 2 ? along : -along);
                r.links.add(new int[] { g.x(p), g.y(p), g.x(next), g.y(next), 0, 0 });
            }
        }
        return r;
    }

    private static boolean clear(LayoutGrid g, int p) {
        return g.free[p] && !g.installedPath[p] && !g.junction[p] && !g.destination[p];
    }

    static LayoutResult coordinated(LayoutGrid g, LayoutResult rows, int dir, int length, int lanes,
            java.util.function.BiConsumer<LayoutGrid, LayoutResult> discover) {
        java.util.function.Supplier<LayoutResult> build = () -> {
            LayoutResult result = new LayoutResult();
            result.coverage = rows.coverage;
            // Routing mutates tail links, so each neighbor retry needs fresh link arrays.
            result.placements.addAll(rows.placements);
            for (int[] link : rows.links)
                result.links.add(link.clone());
            return route(g, result, dir, length, lanes) ? result : null;
        };
        return RouteCoordination.resolve(g, discover, build,
                original -> RouteCoordination.fixedRows(g, original, build));
    }

    static boolean route(LayoutGrid g, LayoutResult r, int dir, int length, int lanes) {
        BitSet used = RouteCoordination.producerRim(g, r);
        for (int[] a : r.links)
            used.set((a[1] - g.bottom) * g.width + a[0] - g.left);
        int[] prev = new int[g.size];
        for (int lane = 0; lane < lanes; lane++) {
            int[] tail = r.links.get(lane * length + (dir < 2 ? length - 1 : 0));
            int start = (tail[1] - g.bottom) * g.width + tail[0] - g.left;
            int end = RouteCoordination.path(g, start, dir, prev, true, t -> !used.get(t) && !g.junction[t]);
            if (end < 0)
                return false;
            for (int t = end; t != start; t = prev[t]) {
                int p = prev[t];
                used.set(p);
                int[] link = p == start ? tail : new int[] { g.x(p), g.y(p), 0, 0, 0, 0 };
                link[2] = g.x(t);
                link[3] = g.y(t);
                link[4] = t == end ? 1 : 0;
                if (p != start)
                    r.links.add(link);
            }
        }
        return true;
    }
}
