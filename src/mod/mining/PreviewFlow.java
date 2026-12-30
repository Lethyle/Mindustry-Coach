/*
 * Run an isolated transport network for the settings scene.
 *
 * Referenced by CoveSimulation.
 * Uses FlowNetwork, ItemTurret and GenericCrafter.
 */
package mod.mining;

import arc.struct.Seq;
import mindustry.Vars;
import mindustry.type.ItemStack;
import mindustry.world.consumers.ConsumeItems;
import mindustry.type.Item;
import mindustry.world.Block;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import mod.mining.FlowNetwork.*;

public final class PreviewFlow {
    public static class Node {
        public int x, y, dir, oreCount, stock, delivered, count;
        public Block block;
        public Item mineral;
        public float progress, spin;
        public final Item[] cargo = new Item[3];
        public final float[] distance = new float[3], lateral = new float[3];
        public boolean feeder;
        public int feederLanes;
        public float rate;
        public int bridgeTarget = -1;

        private ItemStack ingredient() {
            for (var input : block.nonOptionalConsumers)
                if (input instanceof ConsumeItems items && items.items.length == 1)
                    return items.items[0];
            throw new IllegalArgumentException("Expected a single item ingredient for " + block.name);
        }

        private Building consumer(FlowNetwork net) {
            ItemStack recipe = block instanceof GenericCrafter ? ingredient() : null;
            return net.new Building() {
                boolean acceptItem(Building source, Item item) {
                    if (block instanceof ItemTurret gun) {
                        var ammo = gun.ammoTypes.get(item);
                        return ammo != null && stock + ammo.ammoMultiplier <= gun.maxAmmo;
                    }
                    return recipe != null && item == recipe.item && stock < block.itemCapacity;
                }

                void handleItem(Building source, Item item) {
                    if (block instanceof ItemTurret gun)
                        stock += (int) gun.ammoTypes.get(item).ammoMultiplier;
                    else
                        stock++;
                }

                void updateTile() {
                    if (!(block instanceof GenericCrafter press) || stock < recipe.amount)
                        return;
                    if (++progress < press.craftTime)
                        return;
                    for (Building belt : proximity)
                        if (belt instanceof Belt && belt.acceptItem(this, press.outputItems[0].item)) {
                            belt.handleItem(this, press.outputItems[0].item);
                            stock -= recipe.amount;
                            progress = 0;
                            count++;
                            break;
                        }
                }
            };
        }
    }

    private static final class PreviewBelt extends Belt {
        final float[] offsets;

        PreviewBelt(FlowNetwork network, Node node, float speed) {
            network.super();
            this.speed = speed;
            offsets = node.lateral;
        }

        @Override
        void insert(Item item, int angle, Belt from) {
            int slot = angle != 0 && mid == 1 ? 1 : 0;
            for (int i = len; i > slot; i--)
                offsets[i] = offsets[i - 1];
            offsets[slot] = switch (angle & 3) {
                case 1 -> -1f;
                case 3 -> 1f;
                default -> from instanceof PreviewBelt belt ? belt.offsets[belt.len - 1] : 0f;
            };
            super.insert(item, angle, from);
        }

        @Override
        public void updateTile() {
            float step = 2f * speed * edelta();
            for (int i = 0; i < len; i++)
                offsets[i] = arc.math.Mathf.approach(offsets[i], 0f, step);
            super.updateTile();
        }
    }

    private final Spec[] specs;
    private FlowNetwork net;
    private final Seq<? extends Node> nodes;

    private static final int warmupTicks = 1800;

    public PreviewFlow(Seq<? extends Node> nodes) {
        this.nodes = nodes;
        specs = new Spec[nodes.size];
        for (int i = 0; i < nodes.size; i++) {
            Node n = nodes.get(i);
            Spec spec = specs[i] = new Spec(n.block, n.x, n.y, n.dir);
            spec.link = n.bridgeTarget;
            if (n.block instanceof mindustry.world.blocks.distribution.Conveyor conveyor)
                spec.localBuilding = network -> new PreviewBelt(network, n, conveyor.speed);
            else if (n.block instanceof Drill drill) {
                spec.item = n.mineral;
                spec.ore = n.oreCount;
                spec.delay = drill.getDrillTime(n.mineral);
            } else if (n.block instanceof ItemTurret || n.block instanceof GenericCrafter)
                spec.localBuilding = n::consumer;
        }
    }

    public void reset() {
        net = null;
        for (Node n : nodes) {
            n.stock = n.delivered = n.count = 0;
            n.progress = n.spin = 0;
            java.util.Arrays.fill(n.lateral, 0f);
        }
    }

    public void warmup(int budget) {
        if (net == null)
            net = new FlowNetwork(Vars.content.items(), specs);
        if (net.tick >= warmupTicks)
            return;
        net.advance(Math.min(budget, warmupTicks - net.tick));
        if (net.tick < warmupTicks)
            return;
        for (int i = 0; i < nodes.size; i++) {
            Node n = nodes.get(i);
            Building b = net.nodes[i];
            if (n.block instanceof ItemTurret)
                n.stock = 0;
            if (n.feeder && b instanceof Belt belt) {
                belt.len = 0;
                belt.minitem = 1;
                belt.mid = 0;
            }
            if (n.feeder && b instanceof Distributor router)
                router.held = null;
            if (b instanceof Cross cross)
                for (int d = 0; d < 4; d++)
                    if ((n.feederLanes & (1 << d)) != 0)
                        cross.buffer.indexes[d] = 0;
        }
        net.resetCounts();
        sync();
    }

    public void measure() {
        warmup(warmupTicks);
        float speed = Float.POSITIVE_INFINITY;
        for (Building b : net.nodes)
            if (b instanceof Belt belt)
                speed = Math.min(speed, belt.speed);
        float[] sampled = FlowMeasurement.sample(net, speed);
        for (int i = 0; i < nodes.size; i++)
            nodes.get(i).rate = sampled[i];
    }

    public void advance(int ticks) {
        net.advance(ticks);
        sync();
    }

    private void sync() {
        for (int i = 0; i < nodes.size; i++) {
            Node n = nodes.get(i);
            Building b = net.nodes[i];
            n.delivered = b.count;
            if (b instanceof Belt belt) {
                n.count = belt.len;
                n.cargo[0] = belt.item0;
                n.cargo[1] = belt.item1;
                n.cargo[2] = belt.item2;
                n.distance[0] = belt.y0;
                n.distance[1] = belt.y1;
                n.distance[2] = belt.y2;
            } else if (b instanceof DrillNode drill) {
                n.progress = drill.progress;
                n.spin += drill.warmup * ((Drill) b.block).rotateSpeed;
            }
        }
    }
}
