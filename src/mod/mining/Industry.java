/*
 * Simulate existing production, storage and transport connected to planned deliveries.
 *
 * Referenced by FlowForecast, FlowNetwork.
 * Uses FlowForecast, FlowNetwork.
 */
package mod.mining;

import java.util.*;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.gen.Building;
import mindustry.type.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.sandbox.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild;
import mindustry.world.consumers.*;

/**
 * A second transport graph for existing buildings. Only deliveries across
 * the planned boundary increment the plan's throughput counters.
 */
final class Industry {
    private final Map<Integer, IndustryProcess> ports = new HashMap<>();
    final FlowNetwork network;
    final IndustryProcess[] processes;
    boolean partial, turrets;
    final List<Grid> grids = new ArrayList<>();

    // Unrelated loads and generators stay fixed while simulated consumers share the
    // battery.
    static final class Grid {
        float generation, external, stored, capacity, previous;
        final List<IndustryProcess> generators = new ArrayList<>();
        final List<FlowNetwork.Building> loads = new ArrayList<>();

        Grid(PowerGraph graph, Set<Building> simulated, Map<Integer, IndustryProcess> ports) {
            for (var b : graph.producers)
                if (fuelPlant(b) && ports.containsKey(b.pos()))
                    generators.add(ports.get(b.pos()));
                else
                    generation += b.getPowerProduction() * b.timeScale();
            for (var b : graph.consumers)
                if (!simulated.contains(b) && b.shouldConsumePower)
                    external += b.block.consPower.requestedPower(b) * b.timeScale();
            stored = previous = graph.getBatteryStored();
            capacity = graph.getTotalBatteryCapacity();
        }

        void advance() {
            float generation = this.generation;
            for (int j = 0; j < generators.size(); j++)
                generation += generators.get(j).generate();
            float demand = external;
            for (int i = 0; i < loads.size(); i++) {
                var b = loads.get(i);
                if (b.enabled && b.requesting)
                    demand += b.block.consPower.usage * b.timeScale;
            }
            float fraction = demand <= 0 ? 1 : Math.min(1, (generation + stored) / demand);
            stored = Math.max(0, Math.min(capacity, stored + generation - demand));
            for (int i = 0; i < loads.size(); i++)
                loads.get(i).efficiency = fraction;
        }
    }

    static boolean fuelPlant(Building b) {
        return b.block == Blocks.combustionGenerator || b.block == Blocks.steamGenerator;
    }

    static boolean core(Building b) {
        return b instanceof CoreBlock.CoreBuild
                || b.block instanceof StorageBlock && b.team.core() != null && b.team.core().items == b.items;
    }

    static boolean items(Building b) {
        return b.block.hasItems || b.block.acceptsItems || b.block instanceof Sorter || b.block instanceof OverflowGate
                || b.block instanceof Junction || b instanceof ItemTurretBuild;
    }

    static boolean relevant(Building b) {
        return b != null && (items(b) || b.block.hasLiquids || b.block instanceof Unloader);
    }

    static boolean linked(Building a, Building b) {
        if (b == null || b.team != a.team || !relevant(b))
            return false;
        if (a.block instanceof Unloader || b.block instanceof Unloader)
            return true;
        return sends(a, b) || sends(b, a);
    }

    private static boolean sends(Building a, Building b) {
        if (a.block instanceof Conveyor)
            return a.front() == b && items(b);
        if (a.block instanceof Conduit)
            return a.front() == b && b.block.hasLiquids;
        if (a.block instanceof StorageBlock || a instanceof ItemTurretBuild)
            return false;
        return (a.block.outputsItems() || a.block instanceof Sorter || a.block instanceof OverflowGate
                || a.block instanceof Junction) && items(b) || a.block.outputsLiquid && b.block.hasLiquids;
    }

    static List<Building> discover(Collection<Building> roots) {
        return new IndustryDiscovery().collect(roots);
    }

    Industry(List<Building> live, Item ore, FlowForecast.Mode mode) {
        var specs = new FlowNetwork.Spec[live.size()];
        var work = new ArrayList<IndustryProcess>();
        for (int i = 0; i < specs.length; i++) {
            var b = live.get(i);
            var s = specs[i] = new FlowNetwork.Spec(b.block, b.tileX(), b.tileY(), b.rotation);
            s.near = new int[b.proximity.size];
            for (int k = 0; k < s.near.length; k++)
                s.near[k] = b.proximity.get(k).pos();
            if (b instanceof Drill.DrillBuild d && d.dominantItem != null) {
                s.item = d.dominantItem;
                s.ore = d.dominantItems;
                s.delay = ((Drill) b.block).getDrillTime(s.item);
            } else if (b instanceof Sorter.SorterBuild sorter) {
                s.item = sorter.sortItem;
            } else if (b.block instanceof BufferedItemBridge) {
                s.link = ((ItemBridge.ItemBridgeBuild) b).link;
            } else if (!(b.block instanceof Conveyor || b.block instanceof Junction || b.block instanceof OverflowGate
                    || b.block == Blocks.router || b.block == Blocks.distributor)) {
                var p = s.process = new IndustryProcess(this, b, ore, mode);
                work.add(p);
                ports.put(b.pos(), p);
                partial |= p.unsupported;
                turrets |= p.gun != null;
            }
        }
        network = new FlowNetwork(Vars.content.items().copy(), specs);
        processes = work.toArray(new IndustryProcess[0]);
        var graphs = new IdentityHashMap<mindustry.world.blocks.power.PowerGraph, Grid>();
        Set<Building> loads = new HashSet<>();
        for (var b : live)
            if (b.power != null && b.block.consPower != null && !b.block.consPower.buffered
                    && (b.block instanceof GenericCrafter || b.block instanceof Drill || b.block instanceof Pump))
                loads.add(b);
        var sharedPorts = new IdentityHashMap<Object, IndustryProcess>();
        var inventories = new IdentityHashMap<Object, FlowNetwork.Stock>();
        for (int i = 0; i < specs.length; i++) {
            var b = live.get(i);
            var n = network.nodes[i];
            n.enabled = b.enabled;
            n.timeScale = b.timeScale();
            n.efficiency = b.power != null && b.block.consumesPower ? b.power.status : 1;
            if (loads.contains(b) || fuelPlant(b)) {
                var graph = b.power.graph;
                if (!graph.producers.isEmpty() || !graph.batteries.isEmpty()) {
                    var grid = graphs.computeIfAbsent(graph, g -> new Grid(g, loads, ports));
                    if (loads.contains(b))
                        grid.loads.add(n);
                }
            }
            if (n instanceof FlowNetwork.Belt belt && b instanceof Conveyor.ConveyorBuild c) {
                for (int j = c.len - 1; j >= 0; j--)
                    belt.insert(c.ids[j], true);
                if (c.len > 0)
                    belt.minitem = belt.y0 = c.ys[0];
                if (c.len > 1)
                    belt.y1 = c.ys[1];
                if (c.len > 2)
                    belt.y2 = c.ys[2];
                belt.speed *= b.enabled ? b.timeScale() : 0;
            } else if (b.items != null) {
                if (specs[i].process != null && specs[i].process.core) {
                    var p = specs[i].process;
                    var first = sharedPorts.putIfAbsent(b.items, p);
                    if (first != null)
                        p.storage = first;
                }
                var shared = inventories.putIfAbsent(b.items, n.items);
                if (shared != null)
                    n.items = shared;
                else
                    b.items.each(n.items::add);
                if (n instanceof FlowNetwork.Distributor r && n.items.total() > 0)
                    r.held = n.items.take();
            }
            if (n instanceof FlowNetwork.DrillNode d && b instanceof Drill.DrillBuild drill) {
                d.progress = drill.progress;
                d.warmup = drill.warmup;
            }
        }
        grids.addAll(graphs.values());
    }

    IndustryProcess at(Building b) {
        return ports.get(b.pos());
    }

    boolean changing() {
        boolean changing = false;
        for (var g : grids) {
            if (g.stored < g.previous && g.stored > 0)
                changing = true;
            g.previous = g.stored;
        }
        for (var p : processes) {
            if (p.core)
                continue;
            int stock = p.node.items.total();
            if (stock != p.lastStock && (p.node.block instanceof StorageBlock
                    || p.node.block instanceof ConsumeGenerator || p.node.block instanceof GenericCrafter))
                changing = true;
            p.lastStock = stock;
            if (p.gun != null && !p.gun.firing && p.gun.first > 0 && p.gun.full == 0)
                changing = true;
        }
        return changing;
    }

    void advance(int tick) {
        for (int i = 0; i < grids.size(); i++)
            grids.get(i).advance();
        network.advance(1);
        for (var p : processes) {
            p.update(tick);
            p.powerSum += p.node.efficiency;
            p.allPower += p.node.efficiency;
            if (tick % 3600 == 0) {
                p.powerFraction = (p.powerSum + p.lastPower) / 7200;
                p.lastPower = p.powerSum;
                p.powerSum = 0;
                p.sampled = p.previous + p.consumed;
                p.previous = p.consumed;
                p.consumed = 0;
            }
        }
    }

    IndustryProcess processAt(int pos) {
        return ports.get(pos);
    }
}
