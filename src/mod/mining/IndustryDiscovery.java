/*
 * Reuse graph traversal storage on the game thread while checking live connections each poll.
 *
 * Referenced by FlowForecast.Monitor, Industry.
 * Uses Industry, Building, PowerGraph.
 */
package mod.mining;

import java.util.*;
import mindustry.Vars;
import mindustry.gen.Building;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.power.*;
import static mod.mining.Industry.*;

final class IndustryDiscovery {
    final List<Building> roots = new ArrayList<>();
    final arc.struct.ObjectSet<PowerGraph> grids = new arc.struct.ObjectSet<>();
    private final List<Building> list = new ArrayList<>();
    private final arc.struct.ObjectSet<Building> seen = new arc.struct.ObjectSet<>();
    private final arc.struct.ObjectSet<PowerGraph> power = new arc.struct.ObjectSet<>();

    void clear() {
        roots.clear();
        grids.clear();
        list.clear();
        seen.clear();
        power.clear();
    }

    // The returned view is consumed synchronously by the snapshot constructor.
    List<Building> collect(Collection<Building> roots) {
        for (var b : roots)
            if (seen.add(b))
                list.add(b);
        for (int i = 0; i < list.size(); i++) {
            var b = list.get(i);
            if (b.power != null && (b.block.consumesPower || fuelPlant(b)) && power.add(b.power.graph))
                for (var producer : b.power.graph.producers)
                    if (fuelPlant(producer) && seen.add(producer))
                        list.add(producer);
            if (core(b)) {
                for (var n : b.proximity)
                    if (n.items == b.items && seen.add(n))
                        list.add(n);
                for (var c : b.team.cores())
                    if (c.items == b.items && seen.add(c))
                        list.add(c);
            }
            for (var n : b.proximity)
                if (linked(b, n) && seen.add(n))
                    list.add(n);
            if (b instanceof ItemBridge.ItemBridgeBuild bridge && b.block instanceof BufferedItemBridge) {
                var out = Vars.world.build(bridge.link);
                if (out != null && out.team == b.team && seen.add(out))
                    list.add(out);
                for (int k = 0; k < bridge.incoming.size; k++) {
                    var in = Vars.world.build(bridge.incoming.get(k));
                    if (in != null && in.team == b.team && seen.add(in))
                        list.add(in);
                }
            }
        }
        return list;
    }

}
