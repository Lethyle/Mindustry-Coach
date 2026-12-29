/*
 * Convert the live plan into an isolated set of simulation nodes on the game thread.
 *
 * Referenced by FlowNetwork.
 * Uses MiningLayout, MiningPlanAdapter, NativeQueue, FlowNetwork, FlowMeasurement.
 */
package mod.mining;

import java.util.*;
import mindustry.content.Blocks;
import mindustry.type.Item;
import mindustry.world.Block;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.Drill;
import mod.mining.FlowNetwork.Spec;
import static mod.mining.FlowNetwork.pos;

final class FlowCapture {
    static mindustry.gen.Building receiver(MiningLayout layout, int x, int y) {
        var b = target(layout, x, y);
        return b != null && mod.planning.Delivery.accepts(b.block, MiningDemand.item(layout.graph().resource))
                ? b : null;
    }

    // The endpoint remains editable even when its belt backs up permanently.
    static mindustry.gen.Building target(MiningLayout layout, int x, int y) {
        var b = mindustry.Vars.world.build(x, y);
        if (b == null || b.team != mindustry.Vars.player.team())
            return null;
        if (b.block instanceof mindustry.world.blocks.storage.StorageBlock)
            return b;
        return layout.assigned(x, y) ? b : null;
    }

    // Snapshot on the game thread. Assume accepting cores, normal power,
    // no boosters and no traffic from outside this operation.
    static FlowNetwork capture(MiningLayout layout) {
        return capture(layout, null);
    }

    static FlowNetwork capture(MiningLayout layout, FlowForecast forecast) {
        if (mindustry.core.Version.build != 160 || mindustry.core.Version.revision != 9
                || layout.graph().outputs.stream().anyMatch(o -> o.exit.kind < 0))
            return null;
        var g = layout.input;
        var belt = g.belt == null ? Blocks.conveyor : g.belt;
        if (belt != Blocks.conveyor && belt != Blocks.titaniumConveyor)
            return null;
        for (int[] link : layout.links) {
            int p = (link[1] - g.bottom) * g.width + link[0] - g.left;
            if (link[0] >= g.left && link[0] < g.left + g.width && p >= 0 && p < g.size && g.installedPath[p]
                    && !(layout.deliveryOnly && g.retained.containsKey(p)))
                return null;
        }
        var steps = new ArrayList<>(layout.transport ? MiningPlanAdapter.steps(layout, belt) : layout.plan.steps);
        // Match build order because it determines which input wins a merge on the first
        // tick.
        mod.planning.NativeQueue.constructionOrder(steps);
        var specs = new ArrayList<Spec>();
        var sinks = new LinkedHashMap<Integer, Spec>();
        boolean hasTerminal = false;
        var item = MiningDemand.item(layout.graph().resource);
        for (var step : steps) {
            Block b = step.block;
            Spec s = new Spec(b, step.x, step.y, step.rotation);
            if (b instanceof Sorter && step.config instanceof Item)
                s.item = (Item) step.config;
            if (b == Blocks.mechanicalDrill || b == Blocks.pneumaticDrill || b == Blocks.laserDrill
                    || b == Blocks.blastDrill) {
                s.item = item;
                s.ore = g.score[(s.y + g.offset - g.bottom) * g.width + s.x + g.offset - g.left];
                s.delay = ((Drill) b).getDrillTime(item);
            } else if (b != belt && b != Blocks.itemBridge && b != Blocks.junction && b != Blocks.overflowGate
                    && b != Blocks.underflowGate && b != Blocks.router && !(b instanceof Sorter))
                return null;
            var out = step.output;
            if (out != null && out.terminal) {
                hasTerminal = true;
                var core = receiver(layout, out.x, out.y);
                if (core != null && core.block instanceof mindustry.world.blocks.storage.CoreBlock) {
                    var sink = sinks.computeIfAbsent(core.pos(),
                            k -> new Spec(core.block, core.tileX(), core.tileY(), 0));
                    if (forecast != null)
                        sink.receiver = forecast.capture(core, item);
                } else if (b == belt) {
                    // The destination is outside this network. Only this belt may feed it.
                    // An empty waypoint is a dead end. Let the physical belt fill
                    // so backpressure also reaches any shared upstream splitter.
                    s.demand = core != null;
                    if (forecast != null && core != null)
                        s.receiver = forecast.capture(core, item);
                } else
                    return null;
            } else if (out != null && out.span)
                s.link = pos(out.x, out.y);
            specs.add(s);
        }
        if (!hasTerminal && layout.connectedCount() != 0)
            return null;
        specs.addAll(sinks.values());
        var network = new FlowNetwork(mindustry.Vars.content.items().copy(), specs.toArray(new Spec[0]));
        network.forecast = forecast;
        if (forecast == null)
            network.signature = FlowMeasurement.signature(network, ((Conveyor) belt).speed);
        return network;
    }
}
