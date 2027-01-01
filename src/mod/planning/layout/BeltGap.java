/*
 * Find straight gaps where existing transport can join a compatible route.
 *
 * Referenced by ItemRoutes, SideFeedIsolation.
 * Uses LayoutGrid, TransportNetwork, LayoutResult.
 */
package mod.planning.layout;

import java.util.BitSet;
import java.util.Map;
import arc.math.geom.Point2;
import mindustry.type.Item;
import mod.planning.QueueTiles;
import mod.planning.layout.TransportNetwork.Path;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.game.Team;
import mindustry.world.Build;

final class BeltGap {
    static void allowStub(LayoutGrid g, int q, int end, int direction) {
        g.installedPath[q] = g.free[q] = true;
        g.axis[q] = 0;
        g.junction[q] = false;
        g.requiredTarget[q] = q == end ? 0 : q + direction;
    }

    static void capture(LayoutGrid g, Team team, TransportNetwork network, Item item, boolean[] buildable) {
        for (int p = 0; p < g.size; p++) {
            if (!g.installedPath[p] || g.residual[p] > 0 || g.junction[p])
                continue;
            var b = Vars.world.build(g.x(p), g.y(p));
            if (b == null || b.block != Blocks.conveyor || !b.enabled || b.front() != null
                    || QueueTiles.removing(b.pos()) || QueueTiles.pending(b.pos()) != null)
                continue;
            int d = b.rotation == 0 ? 1 : b.rotation == 1 ? g.width : b.rotation == 2 ? -1 : -g.width;
            int gap = p + d, end = gap;
            while (end > 0 && end < g.size && !g.installedPath[end] && (g.free[end] || end == gap && buildable[end])
                    && !g.protectedTiles[end] && !g.destination[end] && end % g.width != 0
                    && end % g.width != g.width - 1 && end >= g.width && end < g.size - g.width
                    && QueueTiles.pending(Point2.pack(g.x(end), g.y(end))) == null
                    && Vars.world.build(g.x(end), g.y(end)) == null
                    && Build.validPlace(Blocks.conveyor, team, g.x(end), g.y(end), b.rotation)) {
                if (g.requiredTarget[end] != 0 || unsafe(g, end, p)
                        || QueueTiles.removing(Point2.pack(g.x(end), g.y(end))))
                    break;
                end += d;
            }
            // An open stub keeps its direction even when the extension turns.
            for (int q = p; q > 0 && q < g.size && (g.installedPath[q] || g.junction[q]); q -= d) {
                var t = Vars.world.build(g.x(q), g.y(q));
                if (t == null || t.team != team || t.block != Blocks.conveyor || !t.enabled || t.rotation != b.rotation
                        || network.hasFeed(t) || g.repair[q] != 0)
                    break;
                allowStub(g, q, p, d);
            }
            if (end == gap || end <= 0 || end >= g.size || !g.installedPath[end] || g.residual[end] <= 0
                    || g.requiredTarget[end] == end - d || g.repair[end] != 0)
                continue;
            float reserved = network.disconnectedLoad(b, item);
            if (!network.routed(Vars.world.build(g.x(end), g.y(end))) || reserved >= g.residual[end]
                    || network.hasFeed(b) && reserved <= 0)
                continue;
            for (int t = gap; t != end; t += d) {
                g.bridgeFree[t] = false;
                g.junction[t] = false;
                g.axis[t] = 0;
                g.requiredTarget[t] = t + d;
            }
            for (int q = p; q > 0 && q < g.size && (g.installedPath[q] || g.junction[q]); q -= d) {
                var t = Vars.world.build(g.x(q), g.y(q));
                if (t == null || t.team != team || t.block != Blocks.conveyor || !t.enabled || t.rotation != b.rotation
                        || QueueTiles.pending(t.pos()) != null || QueueTiles.removing(t.pos()) || g.repair[q] != 0)
                    break;
                g.junction[q] = false;
                g.axis[q] = 0;
                g.requiredTarget[q] = q + d;
                g.installedPath[q] = true;
                g.free[q] = true;
                g.residual[q] = g.residual[end] - reserved;
                g.suffix[q] = g.suffix[end];
                g.repair[q] = gap;
                g.isolation[q] = g.isolation[end];
            }
        }
    }

    // Connect the installed prefix to its downstream path. The intervening
    // tiles are ordinary plan steps, so they must not count as queued twice.
    static void connect(LayoutGrid g, Map<Integer, Path> routes) {
        for (int p = 0; p < g.size; p++) {
            int gap = g.repair[p];
            if (gap == 0 || g.requiredTarget[p] != gap)
                continue;
            int step = gap - p, end = gap;
            while (!g.installedPath[end])
                end += step;
            Path tail = routes.get(Point2.pack(g.x(end), g.y(end)));
            for (int q = p; q > 0 && q < g.size && g.repair[q] == gap; q -= step) {
                var b = Vars.world.build(g.x(q), g.y(q));
                if (tail == null || b == null || g.residual[q] <= 0) {
                    tail = null;
                    g.residual[q] = 0;
                    continue;
                }
                tail = new Path(b, tail, tail.core, g.residual[q], q == p ? (end - gap) / step : 0);
                routes.put(b.pos(), tail);
            }
        }
    }

    private static boolean unsafe(LayoutGrid g, int tile, int upstream) {
        for (int offset : g.cells) {
            int anchor = tile - offset;
            if (anchor >= 0 && g.score[anchor] > 0 && g.candidates.contains(anchor))
                return true;
        }
        for (int step : new int[] { 1, -1, g.width, -g.width }) {
            int side = tile + step;
            if (side != upstream
                    && (TransportNetwork.emits(Vars.world.build(g.x(side), g.y(side)), g.x(tile), g.y(tile), null)
                            || QueueTiles.emits(g.x(side), g.y(side), g.x(tile), g.y(tile), null)))
                return true;
        }
        return false;
    }

    private static void include(LayoutGrid g, BitSet gaps, int p) {
        for (int t = g.repair[p]; t != 0 && !g.installedPath[t] && !gaps.get(t); t = g.requiredTarget[t])
            gaps.set(t);
    }

    static void append(LayoutGrid g, LayoutResult result) {
        BitSet gaps = new BitSet();
        for (int[] a : result.links)
            include(g, gaps, (a[3] - g.bottom) * g.width + a[2] - g.left);
        for (var drill : result.placements) {
            int p = (drill[1] + g.offset - g.bottom) * g.width + drill[0] + g.offset - g.left;
            for (int i = 0; i < g.rim.length; i++) {
                int q = p + g.rim[i];
                if (g.residual[q] > 0 && g.requiredTarget[q] != q - g.outward[i])
                    include(g, gaps, q);
            }
        }
        for (int[] a : result.links)
            gaps.clear((a[1] - g.bottom) * g.width + a[0] - g.left);
        for (int p = gaps.nextSetBit(0); p >= 0; p = gaps.nextSetBit(p + 1)) {
            int q = g.requiredTarget[p];
            result.links.add(new int[] { g.x(p), g.y(p), g.x(q), g.y(q), 0, 0 });
        }
    }
}
