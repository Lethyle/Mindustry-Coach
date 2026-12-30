/*
 * Create captured simulation nodes, then bind links in construction order.
 *
 * Referenced by FlowNetwork.
 * Uses FlowNetwork, FlowNetwork.Spec.
 */
package mod.mining;

import mindustry.content.Blocks;
import mindustry.type.Item;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.Drill;
import mod.mining.FlowNetwork.*;
import static mod.mining.FlowNetwork.pos;

final class FlowAssembly {
    private final FlowNetwork network;

    FlowAssembly(FlowNetwork network) {
        this.network = network;
    }

    private Building create(Spec s) {
        Building b;
        if (s.localBuilding != null)
            b = s.localBuilding.apply(network);
        else if (s.process != null) {
            var p = s.process;
            b = p.node = network.new Building() {
                boolean acceptItem(Building from, Item item) {
                    return p.accepts(item);
                }

                void handleItem(Building from, Item item) {
                    p.receive(item, network.tick);
                }
            };
        } else if (s.block instanceof Conveyor) {
            Conveyor c = (Conveyor) s.block;
            Belt z = network.new Belt();
            z.speed = c.speed;
            b = z;
        } else if (s.block instanceof Drill) {
            Drill d = (Drill) s.block;
            DrillNode z = network.new DrillNode();
            z.dominantItem = s.item;
            z.dominantItems = s.ore;
            z.delay = s.delay;
            z.warmupSpeed = d.warmupSpeed;
            z.itemCapacity = d.itemCapacity;
            z.dumpTime = d.dumpTime;
            b = z;
        } else if (s.block instanceof BufferedItemBridge) {
            BufferedItemBridge c = (BufferedItemBridge) s.block;
            ItemBridgeBuild z = network.new ItemBridgeBuild();
            z.link = s.link;
            z.speed = c.speed;
            z.buffer = network.new ItemBuffer(c.bufferCapacity);
            z.itemCapacity = c.itemCapacity;
            b = z;
        } else if (s.block instanceof Junction) {
            Junction c = (Junction) s.block;
            Cross z = network.new Cross();
            z.speed = c.speed;
            z.capacity = c.capacity;
            z.buffer = network.new DirectionalItemBuffer(z.capacity);
            b = z;
        } else if (s.block == Blocks.router || s.block == Blocks.distributor) {
            Distributor router = network.new Distributor();
            router.speed = ((Router) s.block).speed;
            b = router;
        } else if (s.block instanceof Sorter filter) {
            Gate z = network.new Gate();
            z.sorter = true;
            z.invert = filter.invert;
            z.filter = s.item;
            b = z;
        } else if (s.block instanceof OverflowGate) {
            OverflowGate c = (OverflowGate) s.block;
            Gate z = network.new Gate();
            z.invert = c.invert;
            b = z;
        } else if (s.block instanceof mindustry.world.blocks.storage.CoreBlock)
            b = network.new Sink(s.receiver);
        else
            throw new AssertionError(s.block);
        return b;
    }

    void connect(Spec[] specs) {
        var nodes = network.nodes;
        var tiles = network.tiles;
        int j = 0;
        for (Spec s : specs) {
            Building b = create(s);
            b.order = j;
            nodes[j++] = b;
            b.rotation = s.rot;
            b.block = s.block;
            b.rotate = s.block.rotate;
            b.instantTransfer = s.block.instantTransfer;
            for (int x = 0; x < b.block.size; x++)
                for (int y = 0; y < b.block.size; y++)
                    network.new Tile(s.x + s.block.sizeOffset + x, s.y + s.block.sizeOffset + y, b);
            b.tile = tiles.get(pos(s.x, s.y));
        }
        for (int i = 0; i < nodes.length; i++) {
            Building b = nodes[i];
            if (b instanceof Cross || b instanceof Gate) {
                b.adjacent = new Building[4];
                for (int d = 0; d < 4; d++)
                    b.adjacent[d] = b.lookup(d);
            }
            if (b instanceof ItemBridgeBuild)
                ((ItemBridgeBuild) b).bind();
            if (b instanceof Belt) {
                Belt z = (Belt) b;
                z.next = specs[i].demand ? network.new Sink(specs[i].receiver) : z.nearby(b.rotation);
                if (z.next instanceof Belt) {
                    Belt n = (Belt) z.next;
                    z.nextc = n;
                    z.aligned = n.rotation == z.rotation;
                    z.lateral = (n.rotation & 1) != (z.rotation & 1);
                }
            }
            if (specs[i].near == null && (b instanceof DrillNode || b instanceof Distributor
                    || b instanceof ItemBridgeBuild || specs[i].localBuilding != null
                            && b.block instanceof mindustry.world.blocks.production.GenericCrafter)) {
                int n = b.block.size, x = b.tile.x + b.block.sizeOffset, y = b.tile.y + b.block.sizeOffset;
                for (int k = 0; k < n; k++) {
                    neighbor(b, x - 1, y + k);
                    neighbor(b, x + n, y + k);
                    neighbor(b, x + k, y - 1);
                    neighbor(b, x + k, y + n);
                }
                // A fresh build adds neighbors in construction order.
                b.proximity.sort((a, c) -> Integer.compare(a.order, c.order));
            }
            if (specs[i].near != null)
                for (int p : specs[i].near)
                    if (tiles.containsKey(p))
                        b.proximity.add(tiles.get(p).build);
        }
    }

    private void neighbor(Building b, int x, int y) {
        Tile t = network.tiles.get(x, y);
        if (t != null)
            b.proximity.addUnique(t.build);
    }
}
