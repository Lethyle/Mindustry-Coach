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
import mindustry.world.consumers.ConsumeItems;
import mod.mining.MiningLayout;
import mod.mining.MiningDemand;
import mod.planning.layout.ProductionGraph.Link;

final class DestinationFlow {
    final List<Link> meters = new ArrayList<>();
    final Map<Link, Link> controls = new IdentityHashMap<>();
    private final MiningLayout layout;
    final Building target;

    private DestinationFlow(MiningLayout layout, Building target) {
        this.layout = layout;
        this.target = target;
    }

    // Trace ownership for pin/disconnect actions only. A shared physical
    // discharge is counted once even when several collection nodes reach it.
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
            if (a[4] == 0)
                continue;
            int p = Point2.pack(a[0], a[1]);
            var e = edges.get(p);
            if (e == null || parked.contains(p))
                continue;
            var b = layout.receiver(e.tx, e.ty);
            // Vaults linked to the core share the same item module.
            Object key = b == null ? null : b.block instanceof StorageBlock ? b.items : b;
            var g = groups.computeIfAbsent(key, k -> new DestinationFlow(layout, b));
            if (!g.controls.containsKey(e))
                g.meters.add(e);
            g.controls.put(e, owners.getOrDefault(p, e));
        }
        var result = new ArrayList<>(groups.values());
        result.sort(Comparator.comparing(group -> group.target == null));
        return result;
    }

    float rate(Link e) {
        return target == null ? 0 : PlanDetails.flow(layout, e);
    }

    String name() {
        return target == null ? "[orange]No destination[]" : target.block.localizedName;
    }

    private float sampleAt = Float.NaN, observedDrain;
    private int lastStock;

    // Sample net withdrawals only on standalone storage before the new belts
    // are built. Existing traffic cannot be attributed to individual consumers.
    private float drain(int stock) {
        float now = (float) Vars.state.tick;
        if (Float.isNaN(sampleAt) || now < sampleAt || now - sampleAt >= 300) {
            observedDrain = now > sampleAt ? Math.max(0, (lastStock - stock) * 60f / (now - sampleAt)) : 0;
            lastStock = stock;
            sampleAt = now;
        }
        return observedDrain;
    }

    String context() {
        if (target == null)
            return "";
        float supply = 0;
        for (var e : meters)
            supply += rate(e);
        var item = MiningDemand.item(layout.graph().resource);
        if (target.block instanceof StorageBlock) {
            var core = target.team.core();
            CoreBuild shared = target instanceof CoreBuild c ? c
                    : core != null && target.items == core.items ? core : null;
            int cap = shared == null ? target.block.itemCapacity : shared.storageCapacity;
            int stock = target.items.get(item);
            int room = Math.max(0, cap - stock);
            boolean measured = shared == null && meters.stream().noneMatch(e -> Vars.world.build(e.x, e.y) != null);
            float net = measured ? supply - drain(stock) : supply;
            if (net <= 0 || room > 120 * net)
                return "";
            boolean burns = shared != null && Vars.state.rules.coreIncinerates;
            String storage = shared == null ? "Storage" : "Core storage";
            String when = room == 0 ? " is full"
                    : " fills in ~" + (int) Math.ceil(room / net)
                            + (measured && observedDrain > 0 ? "s at current use" : "s without use");
            return "[orange]" + storage + " for " + item.localizedName + when
                    + (burns ? ". Excess is destroyed." : ". Delivery stops when full.") + "[]";
        }
        if (target.block instanceof mindustry.world.blocks.defense.turrets.ItemTurret)
            return "Ammo supply while accepting. Use depends on firing.";
        if (!(target.block instanceof GenericCrafter recipe))
            return "Demand unknown";
        float demand = 0;
        String missing = null;
        for (var c : recipe.nonOptionalConsumers)
            if (c instanceof ConsumeItems inputs)
                for (var stack : inputs.items)
                    if (stack.item == item)
                        demand += stack.amount * 60f * target.timeScale() / recipe.craftTime;
                    else if (target.items.get(stack.item) < stack.amount)
                        missing = stack.item.localizedName;
        if (demand <= 0)
            return "Demand unknown";
        if (!target.enabled)
            return "[orange]Disabled - consumption 0/s[]";
        if (recipe.hasPower && target.power != null && target.power.status <= 0)
            return "[orange]No power - consumption 0/s[]";
        if (missing != null)
            return "[orange]Needs " + missing + "[]";
        if (!target.shouldConsume())
            return "[orange]Output blocked - use 0/s[]";
        if (recipe.hasPower && target.power != null)
            demand *= arc.math.Mathf.clamp(target.power.status);
        float use = Math.min(supply, demand);
        return "Expected use " + PlanDetails.rate(use)
                + (supply > demand + .005f ? "\n[orange]Demand limited " + PlanDetails.rate(supply - use) + "[]"
                        : supply + .005f < demand ? " of " + PlanDetails.rate(demand) : "");
    }
}
