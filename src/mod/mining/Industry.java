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
    private final Map<Integer, Process> ports = new HashMap<>();
    final FlowNetwork network;
    final Process[] processes;
    boolean partial, turrets;
    final List<Grid> grids = new ArrayList<>();

    // Unrelated loads and generators stay fixed while simulated consumers share the
    // battery.
    static final class Grid {
        float generation, external, stored, capacity, previous;
        final List<Process> generators = new ArrayList<>();
        final List<FlowNetwork.Building> loads = new ArrayList<>();

        Grid(PowerGraph graph, Set<Building> simulated, Map<Integer, Process> ports) {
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

    // Only the monitor holds live buildings.
    static List<Building> discover(Collection<Building> roots) {
        var list = new ArrayList<Building>();
        var seen = new HashSet<Building>();
        var power = new HashSet<PowerGraph>();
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

    Industry(List<Building> live, Item ore, FlowForecast.Mode mode) {
        var specs = new FlowNetwork.Spec[live.size()];
        var work = new ArrayList<Process>();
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
                var p = s.process = new Process(b, ore, mode);
                work.add(p);
                ports.put(b.pos(), p);
                partial |= p.unsupported;
                turrets |= p.gun != null;
            }
        }
        network = new FlowNetwork(Vars.content.items().copy(), specs);
        processes = work.toArray(new Process[0]);
        var graphs = new IdentityHashMap<mindustry.world.blocks.power.PowerGraph, Grid>();
        Set<Building> loads = new HashSet<>();
        for (var b : live)
            if (b.power != null && b.block.consPower != null && !b.block.consPower.buffered
                    && (b.block instanceof GenericCrafter || b.block instanceof Drill || b.block instanceof Pump))
                loads.add(b);
        var sharedPorts = new IdentityHashMap<Object, Process>();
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

    Process at(Building b) {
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

    final class Process {
        FlowNetwork.Building node;
        final Item ore;
        final boolean core;
        Process storage = this;
        boolean unsupported;
        FlowForecast.Receiver gun;
        int capacity, full, consumed, sampled, previous, lastStock;
        float sampleSeconds = 120;
        int allConsumed;
        double allPower;
        Item filter, source;
        Liquid pump;
        float pumpRate, progress, timer, fuel, multiplier, powerSum, lastPower, powerFraction = 1;
        float[] fluids;
        List<ItemStack> inputs = new ArrayList<>();
        List<LiquidStack> liquids = new ArrayList<>();
        String stop = "";
        String missing;

        Process(Building b, Item ore, FlowForecast.Mode mode) {
            this.ore = ore;
            core = core(b);
            capacity = core ? b.team.core().storageCapacity : b.block.itemCapacity;
            if (b.liquids != null) {
                fluids = new float[Vars.content.liquids().size];
                for (var l : Vars.content.liquids())
                    fluids[l.id] = b.liquids.get(l);
            }
            if (fuelPlant(b)) {
                var build = (ConsumeGenerator.ConsumeGeneratorBuild) b;
                var gen = (ConsumeGenerator) b.block;
                fuel = build.generateTime * gen.itemDuration * build.itemDurationMultiplier;
                multiplier = build.efficiencyMultiplier;
                for (var c : gen.nonOptionalConsumers)
                    if (c instanceof ConsumeLiquid cl)
                        liquids.add(new LiquidStack(cl.liquid, cl.amount));
            } else if (b instanceof GenericCrafter.GenericCrafterBuild g) {
                progress = g.progress;
                for (var c : b.block.nonOptionalConsumers) {
                    if (c instanceof ConsumeItems ci)
                        Collections.addAll(inputs, ci.items);
                    else if (c instanceof ConsumeLiquid cl)
                        liquids.add(new LiquidStack(cl.liquid, cl.amount));
                    else if (c instanceof ConsumeLiquids cls)
                        Collections.addAll(liquids, cls.liquids);
                    else if (!(c instanceof ConsumePower))
                        unsupported = true;
                }
            } else if (b instanceof Unloader.UnloaderBuild u) {
                filter = u.sortItem;
                timer = u.unloadTimer;
            } else if (b instanceof ItemTurretBuild t
                    && ((mindustry.world.blocks.defense.turrets.ItemTurret) t.block).ammoTypes.containsKey(ore)) {
                gun = new FlowForecast.Receiver(t, ore, mode);
            } else if (b instanceof Pump.PumpBuild p) {
                pump = p.liquidDrop;
                pumpRate = p.amount * ((Pump) b.block).pumpAmount;
                if (b.block instanceof SolidPump sp && p instanceof SolidPump.SolidPumpBuild solid) {
                    pump = sp.result;
                    pumpRate = sp.pumpAmount * Math.max(0, sp.baseEfficiency + solid.boost);
                }
            } else if (b instanceof LiquidSource.LiquidSourceBuild s) {
                pump = s.source;
                pumpRate = b.block.liquidCapacity;
            } else if (b instanceof ItemSource.ItemSourceBuild s)
                source = s.outputItem;
            else if (!(b.block instanceof StorageBlock || b.block instanceof Conduit || b.block instanceof LiquidRouter
                    || b.block instanceof ItemVoid || b.block instanceof LiquidVoid))
                unsupported = true;
            if (b.items != null && capacity > 0 && b.items.get(ore) >= capacity)
                full = -1;
        }

        float generate() {
            if (!node.enabled)
                return 0;
            var gen = (ConsumeGenerator) node.block;
            float delta = node.timeScale;
            for (var l : liquids)
                delta = Math.min(delta, fluids[l.liquid.id] / l.amount);
            if (delta <= 0) {
                stop = "Needs water";
                return 0;
            }
            stop = "";
            if (fuel <= 0) {
                if (node.items.total() == 0) {
                    stop = "Needs fuel";
                    return 0;
                }
                Item item = node.items.take();
                node.consumedItems++;
                fuel = gen.itemDuration * gen.itemDurationMultipliers.get(item, 1f);
                multiplier = gen.filterItem.itemEfficiencyMultiplier(item);
                if (item == ore) {
                    consumed++;
                    allConsumed++;
                }
            }
            delta = Math.min(delta, fuel);
            for (var l : liquids)
                fluids[l.liquid.id] -= delta * l.amount;
            fuel -= delta;
            return gen.powerProduction * multiplier * delta;
        }

        int stock(Item i) {
            var s = node.items;
            return s.bins != null ? s.bins[i.id] : s.item == i ? s.size : 0;
        }

        boolean accepts(Item i) {
            if (gun != null)
                return i == ore && gun.accepts();
            return core || node.block instanceof ItemVoid || stock(i) < capacity && (node.block instanceof StorageBlock
                    || (node.block instanceof GenericCrafter || node.block instanceof ConsumeGenerator && !unsupported)
                            && node.block.consumesItem(i));
        }

        void receive(Item i, int tick) {
            if (gun != null) {
                gun.receive(tick);
                node.consumedItems++;
            } else if (!(node.block instanceof ItemVoid) && stock(i) < capacity) {
                node.items.add(i, 1);
                if (i == ore && storage.full == 0 && stock(i) >= capacity)
                    storage.full = tick;
            } else
                node.consumedItems++;
        }

        void update(int tick) {
            if (gun != null && gun.firing)
                gun.advance(tick);
            if (!node.enabled) {
                stop = "Disabled";
                return;
            }
            if (source != null) {
                if (!node.items.has(source)) {
                    node.items.add(source, 1);
                    node.produced++;
                }
                node.dump(source);
            }
            if (node.block instanceof GenericCrafter g) {
                missing = null;
                craft(g);
            }
            if (node.block instanceof Unloader u && (timer += node.timeScale) >= u.speed) {
                timer = unload() ? timer % u.speed : u.speed;
            }
            if (fluids != null) {
                if (pump != null)
                    fluids[pump.id] = Math.min(node.block.liquidCapacity,
                            fluids[pump.id] + pumpRate * node.efficiency * node.timeScale);
                moveLiquid();
            }
        }

        boolean unload() {
            int n = node.proximity.size;
            for (int j = 0; j < n; j++) {
                var src = node.proximity.get((node.cdump + j) % n);
                if (!src.block.unloadable || src.items.total() == 0 || src instanceof FlowNetwork.Belt)
                    continue;
                for (int k = 0; k < (filter == null ? network.all.size : 1); k++) {
                    Item i = filter == null ? network.all.get((k + src.items.cursor) % network.all.size) : filter;
                    if (!src.items.has(i))
                        continue;
                    for (int x = 0; x < n; x++) {
                        var dst = node.proximity.get((node.cdump + x) % n);
                        if (dst.items == src.items || dst.block instanceof StorageBlock || !dst.acceptItem(node, i))
                            continue;
                        src.items.remove(i, 1);
                        src.items.cursor = i.id + 1;
                        dst.handleItem(node, i);
                        src.sent(node, i);
                        node.sent(dst, i);
                        node.cdump = (node.cdump + x + 1) % n;
                        return true;
                    }
                }
            }
            return false;
        }

        void moveLiquid() {
            if (node.block instanceof LiquidVoid) {
                Arrays.fill(fluids, 0);
                return;
            }
            for (int j = 0; j < fluids.length; j++) {
                if (fluids[j] <= .00001f)
                    continue;
                if (node.block instanceof ConsumeGenerator)
                    return;
                if (node.block instanceof GenericCrafter g) {
                    boolean output = false;
                    if (g.outputLiquids != null)
                        for (var o : g.outputLiquids)
                            output |= o.liquid.id == j;
                    if (!output)
                        continue;
                }
                for (int k = 0; k < node.proximity.size; k++) {
                    var next = node.proximity.get(k);
                    if (node.block instanceof Conduit && node.nearby(node.rotation) != next)
                        continue;
                    var p = ports.get(next.pos());
                    if (p == null || p.fluids == null || p.pump != null || p.unsupported)
                        continue;
                    if (next.block instanceof GenericCrafter || next.block instanceof ConsumeGenerator) {
                        boolean input = false;
                        for (var l : p.liquids)
                            input |= l.liquid.id == j;
                        if (!input)
                            continue;
                    }
                    float cap = next.block.liquidCapacity;
                    float diff = fluids[j] / node.block.liquidCapacity - p.fluids[j] / cap;
                    float transfer = Math.min(fluids[j], Math.min(cap - p.fluids[j], diff * cap * .5f));
                    if (transfer > 0) {
                        fluids[j] -= transfer;
                        p.fluids[j] += transfer;
                    }
                }
            }
        }

        void craft(GenericCrafter g) {
            if (g.outputItems != null && node.timer(0, 5 / node.timeScale))
                for (var o : g.outputItems)
                    node.dump(o.item);
            if (unsupported) {
                stop = "Unsupported recipe";
                return;
            }
            node.requesting = false;
            if (g.outputItems != null)
                for (var o : g.outputItems)
                    if (stock(o.item) + o.amount > capacity) {
                        stop = "Output blocked";
                        return;
                    }
            for (var i : inputs)
                if (stock(i.item) < i.amount) {
                    missing = i.item.localizedName;
                    stop = "Needs ";
                    return;
                }
            for (var l : liquids)
                if (fluids[l.liquid.id] <= .000001f) {
                    missing = l.liquid.localizedName;
                    stop = "Needs ";
                    return;
                }
            node.requesting = true;
            if (node.efficiency <= 0) {
                stop = "No power";
                return;
            }
            float delta = node.timeScale * node.efficiency;
            for (var l : liquids) {
                delta = Math.min(delta, fluids[l.liquid.id] / l.amount);
                if (delta <= .000001f) {
                    missing = l.liquid.localizedName;
                    stop = "Needs ";
                    return;
                }
            }
            if (g.outputLiquids != null && !g.ignoreLiquidFullness) {
                float room = g.dumpExtraLiquid ? 0 : delta;
                for (var o : g.outputLiquids) {
                    float space = (g.liquidCapacity - fluids[o.liquid.id]) / o.amount;
                    room = g.dumpExtraLiquid ? Math.max(room, space) : Math.min(room, space);
                }
                delta = Math.min(delta, room);
                if (delta <= .000001f) {
                    stop = "Liquid output blocked";
                    return;
                }
            }
            stop = "";
            for (var l : liquids)
                fluids[l.liquid.id] -= delta * l.amount;
            if (g.outputLiquids != null)
                for (var o : g.outputLiquids)
                    fluids[o.liquid.id] = Math.min(g.liquidCapacity, fluids[o.liquid.id] + delta * o.amount);
            progress += delta / g.craftTime;
            if (progress >= 1) {
                progress %= 1;
                for (var i : inputs) {
                    node.items.remove(i.item, i.amount);
                    node.consumedItems += i.amount;
                    if (i.item == ore) {
                        consumed += i.amount;
                        allConsumed += i.amount;
                    }
                }
                if (g.outputItems != null)
                    for (var o : g.outputItems)
                        for (int k = 0; k < o.amount; k++)
                            node.offload(o.item);
            }
        }
    }
}
