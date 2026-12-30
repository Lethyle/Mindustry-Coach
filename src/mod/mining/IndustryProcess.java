/*
 * Simulate one captured consumer, producer or storage building.
 *
 * Referenced by Industry.
 * Uses Industry, FlowForecast, FlowNetwork.
 */
package mod.mining;

import java.util.*;
import mindustry.Vars;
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
import static mod.mining.Industry.*;

final class IndustryProcess {
    private final Industry industry;
    FlowNetwork.Building node;
    final Item ore;
    final boolean core;
    IndustryProcess storage = this;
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

    IndustryProcess(Industry industry, Building b, Item ore, FlowForecast.Mode mode) {
        this.industry = industry;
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
            for (int k = 0; k < (filter == null ? industry.network.all.size : 1); k++) {
                Item i = filter == null ? industry.network.all.get((k + src.items.cursor) % industry.network.all.size)
                        : filter;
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
                var p = industry.processAt(next.pos());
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
