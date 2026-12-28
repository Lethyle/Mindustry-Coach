/*
 * Isolate side feeds while preserving an alternate route for the producer.
 *
 * Referenced by ItemRoutes, LayoutSearch.
 * Uses TransportNetwork, LayoutGrid, LayoutResult.
 */
package mod.planning.layout;

import java.util.*;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.world.Build;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;

/**
 * Repair an unused core line only if its side producer retains a separate
 * outlet.
 */
final class SideFeedIsolation {
    static void capture(LayoutGrid g, Team team, TransportNetwork network) {
        if (!Blocks.junction.unlockedNowHost() || Blocks.junction.isBanned())
            return;
        for (int p = 0; p < g.size; p++) {
            if (!g.installedPath[p] || g.free[p])
                continue;
            Building b = Vars.world.build(g.x(p), g.y(p));
            if (b.block != Blocks.conveyor || !network.routed(b))
                continue;
            Building back = b.back();
            if (back == null || back.block != Blocks.conveyor || back.front() != b || network.hasFeed(back))
                continue;
            boolean found = false, unsafe = false;
            for (Building side : b.proximity) {
                if (side == back || side == b.front() || side.team != team
                        || !TransportNetwork.emits(side, b.tileX(), b.tileY(), null))
                    continue;
                if (!(side instanceof ItemBridgeBuild) || !alternate(side, b, network))
                    unsafe = true;
                found = true;
            }
            if (!found || unsafe || !clearTail(b) || !Build.validPlace(Blocks.junction, team, b.tileX(), b.tileY(), 0))
                continue;
            g.axis[p] = b.rotation % 2 == 0 ? 1 : g.width;
            g.free[p] = g.junction[p] = true;
            int k = p;
            for (Building t = b.front(); t != null && t.block == Blocks.conveyor; t = t.front()) {
                k = g.requiredTarget[k];
                if (k <= 0 || k >= g.size || !g.installedPath[k])
                    break;
                g.free[k] = true;
            }
            int q = p;
            for (Building t = back; t != null && t.block == Blocks.conveyor && t.team == team && !network.hasFeed(t);) {
                int i = (t.tileY() - g.bottom) * g.width + t.tileX() - g.left;
                if (i <= 0 || i >= g.size || g.requiredTarget[i] != q)
                    break;
                g.free[i] = true;
                g.residual[i] = g.beltRate;
                g.suffix[i] = network.outlet(t);
                g.isolation[i] = p;
                q = i;
                Building upstream = null;
                for (Building a : t.proximity)
                    if (a.block == Blocks.conveyor && a.front() == t) {
                        if (upstream != null) {
                            upstream = null;
                            break;
                        }
                        upstream = a;
                    }
                t = upstream;
            }
        }
    }

    private static boolean alternate(Building side, Building crossing, TransportNetwork net) {
        for (Building out : side.proximity)
            if (out != crossing && out.team == side.team && out.block instanceof Conveyor && out.front() != side
                    && TransportNetwork.emits(side, out.tileX(), out.tileY(), null)
                    && net.reachesCoreWithout(out, crossing))
                return true;
        return false;
    }

    private static boolean clearTail(Building crossing) {
        Building prev = crossing;
        for (Building b = crossing.front(); b != null && b.team == crossing.team; b = b.front()) {
            if (b instanceof CoreBuild)
                return true;
            if (b.block != Blocks.conveyor || b.front() == prev)
                return false;
            for (Building from : b.proximity)
                if (from != prev && from != b.front() && from.team == b.team
                        && TransportNetwork.emits(from, b.tileX(), b.tileY(), null))
                    return false;
            prev = b;
        }
        return false;
    }

    static LayoutResult includeRepairs(LayoutGrid g, LayoutResult r) {
        BeltGap.append(g, r);
        BitSet needed = new BitSet();
        for (int[] link : r.links) {
            int q = (link[3] - g.bottom) * g.width + link[2] - g.left;
            if (g.isolation[q] != 0)
                needed.set(g.isolation[q]);
        }
        for (int[] link : r.links)
            if (link[5] == 2)
                needed.clear((link[1] - g.bottom) * g.width + link[0] - g.left);
        for (int p = needed.nextSetBit(0); p >= 0; p = needed.nextSetBit(p + 1)) {
            int q = g.requiredTarget[p];
            r.links.add(new int[] { g.x(p), g.y(p), g.x(q), g.y(q), 0, 2 });
        }
        return r;
    }
}
