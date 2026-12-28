/*
 * Find straight gaps where existing transport can join a compatible route.
 *
 * Referenced by ItemRoutes, SideFeedIsolation.
 * Uses LayoutGrid, TransportNetwork, LayoutResult.
 */
package mod.planning.layout;

import java.util.BitSet;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.game.Team;
import mindustry.world.Build;

/**
 * Recognize a clear straight gap between an unused segment and a compatible
 * core line.
 */
final class BeltGap {
    static void allowStub(LayoutGrid g, int q, int end, int direction) {
        g.installedPath[q] = g.free[q] = true;
        g.axis[q] = 0;
        g.junction[q] = false;
        g.requiredTarget[q] = q == end ? 0 : q + direction;
    }

    static void capture(LayoutGrid g, Team team, TransportNetwork network) {
        for (int p = 0; p < g.size; p++) {
            if (!g.installedPath[p] || g.residual[p] > 0 || g.junction[p])
                continue;
            var b = Vars.world.build(g.x(p), g.y(p));
            if (b.block != Blocks.conveyor || !b.enabled || b.front() != null || network.hasFeed(b))
                continue;
            int d = b.rotation == 0 ? 1 : b.rotation == 1 ? g.width : b.rotation == 2 ? -1 : -g.width;
            int gap = p + d, end = gap;
            while (end > 0 && end < g.size && !g.installedPath[end] && g.free[end] && !g.protectedTiles[end]
                    && Vars.world.build(g.x(end), g.y(end)) == null
                    && Build.validPlace(Blocks.conveyor, team, g.x(end), g.y(end), b.rotation)) {
                if (g.requiredTarget[end] != 0 || unsafe(g, end, p))
                    break;
                end += d;
            }
            // A feedless stub can be extended around a corner. Retain the
            // existing direction up to the open end even without a straight suffix.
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
            for (int t = gap; t != end; t += d) {
                g.junction[t] = false;
                g.axis[t] = 0;
                g.requiredTarget[t] = t + d;
            }
            for (int q = p; q > 0 && q < g.size && (g.installedPath[q] || g.junction[q]); q -= d) {
                var t = Vars.world.build(g.x(q), g.y(q));
                if (t == null || t.team != team || t.block != Blocks.conveyor || !t.enabled || t.rotation != b.rotation
                        || network.hasFeed(t))
                    break;
                g.requiredTarget[q] = q + d;
                g.installedPath[q] = true;
                g.free[q] = true;
                g.residual[q] = g.residual[end];
                g.suffix[q] = g.suffix[end];
                g.repair[q] = gap;
                g.isolation[q] = g.isolation[end];
            }
        }
    }

    private static boolean unsafe(LayoutGrid g, int tile, int upstream) {
        // A deferred repair must not run through a future producer.
        for (int offset : g.cells) {
            int anchor = tile - offset;
            if (anchor >= 0 && g.score[anchor] > 0 && g.candidates.contains(anchor))
                return true;
        }
        for (int step : new int[] { 1, -1, g.width, -g.width }) {
            int side = tile + step;
            if (side != upstream
                    && TransportNetwork.emits(Vars.world.build(g.x(side), g.y(side)), g.x(tile), g.y(tile), null))
                return true;
        }
        return false;
    }

    static void append(LayoutGrid g, LayoutResult result) {
        BitSet gaps = new BitSet();
        for (int[] a : result.links) {
            int p = (a[3] - g.bottom) * g.width + a[2] - g.left;
            for (int t = g.repair[p]; t != 0 && !g.installedPath[t] && !gaps.get(t); t = g.requiredTarget[t])
                gaps.set(t);
        }
        for (int[] a : result.links)
            gaps.clear((a[1] - g.bottom) * g.width + a[0] - g.left);
        for (int p = gaps.nextSetBit(0); p >= 0; p = gaps.nextSetBit(p + 1)) {
            int q = g.requiredTarget[p];
            result.links.add(new int[] { g.x(p), g.y(p), g.x(q), g.y(q), 0, 0 });
        }
    }
}
