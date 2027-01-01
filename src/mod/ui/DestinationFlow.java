/*
 * Group discharge meters by receiver and forecast storage or recipe demand.
 *
 * Referenced by MiningPanel and PlanDetails.
 * Uses MiningLayout, ProductionGraph and live building inventories on the game thread.
 */
package mod.ui;

import arc.math.geom.Point2;
import java.util.*;
import mindustry.Vars;
import mindustry.gen.Building;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.blocks.storage.StorageBlock;
import mod.mining.MiningLayout;
import mod.mining.MiningDemand;
import mod.planning.layout.ProductionGraph.Link;

final class DestinationFlow {
    final List<Link> meters = new ArrayList<>();
    final Map<Link, Link> controls = new IdentityHashMap<>();
    private final MiningLayout layout;
    final Building target;
    private final boolean accepts;

    private DestinationFlow(MiningLayout layout, Building target) {
        this.layout = layout;
        this.target = target;
        accepts = target != null
                && mod.planning.Delivery.accepts(target.block, MiningDemand.item(layout.graph().resource));
    }

    // Several collection nodes can share one physical discharge.
    static Collection<DestinationFlow> groups(MiningLayout layout) {
        var graph = layout.graph();
        var edges = new HashMap<Integer, Link>();
        for (var part : Arrays.asList(graph.collection, graph.delivery))
            for (var e : part)
                edges.put(Point2.pack(e.x, e.y), e);
        var owners = new HashMap<Integer, Link>();
        for (var port : graph.outputs) {
            if (!layout.connected(port.exit))
                continue;
            var todo = new ArrayDeque<Integer>();
            todo.add(Point2.pack(port.exit.x, port.exit.y));
            while (!todo.isEmpty()) {
                int p = todo.remove();
                var e = edges.get(p);
                if (e == null || owners.putIfAbsent(p, port.exit) != null)
                    continue;
                todo.add(Point2.pack(e.tx, e.ty));
                todo.addAll(layout.forks.getOrDefault(p, Collections.emptyList()));
            }
        }
        var groups = new LinkedHashMap<Object, DestinationFlow>();
        var parked = layout.parkedLinks();
        for (var a : layout.links) {
            if (!layout.discharge(a))
                continue;
            int p = Point2.pack(a[0], a[1]);
            var e = edges.get(p);
            if (e == null || parked.contains(p))
                continue;
            var b = layout.target(e.tx, e.ty);
            // Vaults linked to the core share the same item module.
            Object key = b == null ? null : b.block instanceof StorageBlock ? b.items : b;
            var g = groups.computeIfAbsent(key, k -> new DestinationFlow(layout, b));
            if (!g.controls.containsKey(e))
                g.meters.add(e);
            g.controls.put(e, owners.getOrDefault(p, e));
        }
        for (var port : graph.outputs) {
            var e = port.exit;
            if (e.kind >= 0)
                continue;
            var target = layout.target(e.tx, e.ty);
            if (target == null)
                continue;
            Object key = target.block instanceof StorageBlock ? target.items : target;
            var group = groups.computeIfAbsent(key, k -> new DestinationFlow(layout, target));
            group.meters.add(e);
            group.controls.put(e, e);
        }
        var result = new ArrayList<>(groups.values());
        result.sort(Comparator.comparing(group -> group.target == null));
        return result;
    }

    float rate(Link e) {
        if (layout.simulated() && layout.evaluation.values.containsKey(e))
            return layout.evaluation.values.get(e);
        return accepts ? PlanDetails.flow(layout, e) : 0;
    }

    String name() {
        return target == null ? "[orange]No destination[]" : target.block.localizedName;
    }

    String context() {
        if (target == null)
            return "";
        float supply = 0;
        for (var e : meters)
            supply += rate(e);
        var item = MiningDemand.item(layout.graph().resource);
        if (!accepts)
            return "[orange]Cannot accept " + item.localizedName + ".[]";
        var forecast = layout.forecast.shown;
        var state = forecast == null ? null : forecast.at(target);
        if (state != null && state.turret) {
            StringBuilder text = new StringBuilder("[lightgray]Ammo[] ").append(state.initial).append(" / ")
                    .append(state.capacity).append(state.firing ? "   [accent]Firing[]" : "   [lightgray]Idle[]");
            if (state.first > 0)
                text.append("\nFirst delivery ~").append((state.first + 59) / 60).append("s");
            if (!state.firing && state.full != 0) {
                text.append(state.full < 0 ? "\n[stat]Ammo full[]"
                        : "\n[stat]Ammo full in ~" + (state.full + 59) / 60 + "s[]");
                if (state.fillingRate() > 0)
                    text.append("\nWhile filling ").append(PlanDetails.rate(state.fillingRate()));
                text.append("\n[lightgray]Supply stops when full.[]");
            }
            text.append("\nPeak ").append(item.localizedName).append(" use ").append(PlanDetails.rate(state.peak));
            if (state.firing && state.peak > supply + .02f) {
                text.append("\n[orange]Short by ").append(PlanDetails.rate(state.peak - supply)).append("[]");
                if (state.starved > 0 && state.initial > 0)
                    text.append("\n[orange]Ammo runs out in ~").append((state.starved + 59) / 60).append("s[]");
            }
            return text.toString();
        }
        if (target.block instanceof StorageBlock) {
            var core = target.team.core();
            CoreBuild shared = target instanceof CoreBuild c ? c
                    : core != null && target.items == core.items ? core : null;
            int cap = shared == null ? target.block.itemCapacity : shared.storageCapacity;
            int stock = target.items.get(item);
            int room = Math.max(0, cap - stock);
            if (shared == null) {
                if (state == null)
                    return "[lightgray]Storage forecast unavailable[]";
                String text = item.localizedName + " " + stock + " / " + cap;
                if (state.first > 0)
                    text += "\nFirst delivery ~" + (state.first + 59) / 60 + "s";
                int full = state.inventoryFull();
                if (full != 0) {
                    text += full < 0 ? "\n[orange]Storage full[]"
                            : "\n[orange]Storage fills in ~" + (full + 59) / 60 + "s[]";
                    text += supply > 0 ? "\nWithdrawals free space." : "\n[orange]Delivery stops when full.[]";
                }
                return text;
            }
            int seconds = state != null
                    ? (state.inventoryFull() < 0 ? 0
                            : state.inventoryFull() == 0 ? -1 : (state.inventoryFull() + 59) / 60)
                    : supply > 0 ? (int) Math.ceil(room / supply) : -1;
            String change = "";
            if (state != null) {
                float gain = supply - forecast.acceptingRate(meters);
                if (gain > .025f)
                    change = "[stat]+" + PlanDetails.rate(gain) + "[] vs. open branches";
            }
            if (seconds < 0 || seconds > 120)
                return change;
            String when = seconds == 0 ? " is full" : " fills in ~" + seconds + "s at projected use";
            return (change.isEmpty() ? "" : change + "\n") + "[orange]Core storage for " + item.localizedName + when
                    + (Vars.state.rules.coreIncinerates ? ". Excess is destroyed." : ". Delivery stops when full.")
                    + "[]";
        }
        if (!(target.block instanceof GenericCrafter
                || target.block instanceof mindustry.world.blocks.power.ConsumeGenerator) || state == null)
            return "[lightgray]Showing supply while accepting[]";
        String text = "Simulated use " + PlanDetails.rate(state.use());
        if (state.first > 0)
            text += "\nFirst delivery ~" + (state.first + 59) / 60 + "s";
        if (target.block.consumesPower && state.powerFraction() > 0 && state.powerFraction() < .995f)
            text += "\n[orange]Power supplied " + Math.round(100 * state.powerFraction()) + "%[]";
        if (state.use() == 0 && !state.constraint().isEmpty())
            text += "\n[orange]" + state.constraint() + "[]";
        if (state.inventoryFull() > 0 && supply == 0)
            text += "\n[orange]Input fills in ~" + (state.inventoryFull() + 59) / 60 + "s[]";
        return text;
    }
}
