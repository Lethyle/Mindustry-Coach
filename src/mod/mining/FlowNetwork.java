/*
 * SPDX-License-Identifier: GPL-3.0
 * Adapted from Anuken/Mindustry v160.9 (Conveyor, Drill, BuildingComp, Edges,
 * BufferedItemBridge, ItemBridge, ItemBuffer, DirectionalItemBuffer, Junction and
 * OverflowGate and Router). https://github.com/Anuken/Mindustry/tree/v160.9/core/src/mindustry
 * Fixed-tick transport simulation with local clock, links and inventory.
 * Only capture reads the world. Replay omits campaign, graphics and random effects.
 */
package mod.mining;

import java.util.*;
import mindustry.content.Blocks;
import mod.planning.layout.ProductionGraph;
import mod.planning.layout.ProductionGraph.Link;
import arc.math.Mathf;
import arc.math.geom.Point2;
import arc.struct.*;
import mindustry.type.Item;
import mindustry.gen.BufferItem;
import mindustry.gen.TimeItem;
import mindustry.world.Block;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.Drill;

final class FlowNetwork {
    final Seq<Item> all;

    class Tiles extends IntMap<Tile> {
        Tile get(int x, int y) {
            return get(pos(x, y));
        }
    }

    final Tiles tiles = new Tiles();
    final Building[] nodes;
    int tick, received;
    // Buffered transfers and interval checks use the same float clock in Mindustry.
    private final double epoch;
    private float now;
    // Measurement indices stay immutable while the active group swaps and appends.
    private Building[] active;
    private int size;
    boolean fixedOrder;

    static final class Spec {
        int x, y, rot, link = -1, ore;
        Block block;
        Item item;
        float delay;
        int[] near;
        boolean demand;

        Spec(Block b, int x, int y, int rot) {
            block = b;
            this.x = x;
            this.y = y;
            this.rot = rot;
        }
    }

    static int pos(int x, int y) {
        return Point2.pack(x, y);
    }

    final class Tile {
        int x, y, size;
        Block block;
        Building build;

        Tile(int x, int y, Building b) {
            this.x = x;
            this.y = y;
            build = b;
            block = b.block;
            size = block.size;
            tiles.put(pos(), this);
        }

        int pos() {
            return FlowNetwork.pos(x, y);
        }

        int relativeTo(int x, int y) {
            return mindustry.world.Tile.relativeTo(this.x, this.y, x, y);
        }
    }

    private Tile getFacingEdge(Tile tile, Tile other) {
        if (tile.size == 1)
            return tile;
        int low = -(tile.size - 1) / 2, high = tile.size / 2;
        Tile edge = tiles.get(tile.x + Mathf.clamp(other.x - tile.x, low, high),
                tile.y + Mathf.clamp(other.y - tile.y, low, high));
        return edge == null ? tile : edge;
    }

    // Keep single-resource storage compact. Only mixed inventories need bins.
    class Stock {
        int[] bins;
        int cursor;
        Item item;
        int size;

        void add(Item i, int n) {
            if (bins == null && size > 0 && item != i) {
                bins = new int[all.size];
                bins[item.id] = size;
            }
            if (bins != null)
                bins[i.id] += n;
            item = i;
            size += n;
        }

        void remove(Item i, int n) {
            if (bins != null) {
                bins[i.id] -= n;
                if (bins[i.id] < 0)
                    throw new AssertionError();
            }
            size -= n;
            if (size < 0)
                throw new AssertionError();
        }

        int total() {
            return size;
        }

        boolean has(Item i) {
            return has(i.id);
        }

        boolean has(int i) {
            return bins == null ? size > 0 && i == item.id : bins[i] > 0;
        }

        Item take() {
            if (bins != null) {
                for (int k = 0; k < bins.length; k++) {
                    int id = (cursor + k) % bins.length;
                    if (bins[id] > 0) {
                        item = all.get(id);
                        break;
                    }
                }
            }
            cursor = item.id + 1;
            remove(item, 1);
            return item;
        }
    }

    class Building {
        int order, rotation, cdump, team, count;
        boolean rotate, instantTransfer;
        float timeScale = 1, efficiency = 1;
        boolean enabled = true;
        Block block;
        Tile tile;
        Stock items = new Stock();
        float[] last = new float[3];
        Seq<Building> proximity = new Seq<>();

        boolean timer(int i, float delay) {
            // New buildings in an established world can fire immediately.
            // Anchor subsequent intervals to their first actual update.
            if (last[i] != 0 && now - last[i] < delay)
                return false;
            last[i] = now;
            return true;
        }

        float delta() {
            return 1;
        }

        float edelta() {
            return 1;
        }

        void updateTile() {
        }

        boolean canDump(Building b, Item i) {
            return true;
        }

        boolean acceptItem(Building b, Item i) {
            return false;
        }

        void handleItem(Building b, Item i) {
            items.add(i, 1);
        }

        int tileX() {
            return tile.x;
        }

        int tileY() {
            return tile.y;
        }

        int pos() {
            return tile.pos();
        }

        int relativeTo(Tile t) {
            return relativeTo(t.x, t.y);
        }

        int relativeTo(int x, int y) {
            int dx = x - tile.x, dy = y - tile.y;
            return Math.abs(dx) > Math.abs(dy) ? (dx > 0 ? 0 : 2) : dy == 0 ? -1 : dy > 0 ? 1 : 3;
        }

        int relativeToEdge(Tile t) {
            return relativeTo(getFacingEdge(t, tile));
        }

        Building[] adjacent;

        Building nearby(int d) {
            if (adjacent != null)
                return adjacent[d];
            return lookup(d);
        }

        Building lookup(int d) {
            Tile t = tiles.get(
                    FlowNetwork.pos(tile.x + (d == 0 ? 1 : d == 2 ? -1 : 0), tile.y + (d == 1 ? 1 : d == 3 ? -1 : 0)));
            return t == null ? null : t.build;
        }

        boolean dump() {
            return dump(null);
        }

        public void offload(Item item) {

            int dump = this.cdump;

            for (int i = 0; i < proximity.size; i++) {
                incrementDump(proximity.size);
                Building other = proximity.get((i + dump) % proximity.size);
                if (other.acceptItem(this, item) && canDump(other, item)) {
                    other.handleItem(this, item);
                    return;
                }
            }

            handleItem(this, item);
        }

        public boolean dump(Item todump) {
            if (items.total() == 0 || proximity.size == 0 || (todump != null && !items.has(todump)))
                return false;

            int dump = this.cdump;
            Item single = todump != null ? todump : items.bins == null ? items.item : null;
            for (int i = 0; i < proximity.size; i++) {
                Building other = proximity.get((i + dump) % proximity.size);
                for (int k = 0; k < (single == null ? all.size : 1); k++) {
                    if (single == null && !items.has(k))
                        continue;
                    Item item = single == null ? all.get(k) : single;
                    if (other.acceptItem(this, item) && canDump(other, item)) {
                        other.handleItem(this, item);
                        items.remove(item, 1);
                        count++;
                        incrementDump(proximity.size);
                        return true;
                    }
                }
                incrementDump(proximity.size);
            }
            return false;
        }

        public void incrementDump(int prox) {
            // this is possible if transferring an item changed a block
            if (prox != 0) {
                cdump = ((cdump + 1) % prox);
            }
        }
    }

    class Sink extends Building {
        boolean acceptItem(Building b, Item i) {
            return true;
        }

        void handleItem(Building b, Item i) {
            received++;
        }
    }

    class Belt extends Building {
        final int capacity = 3;
        final float itemSpace = .4f;
        Item item0, item1, item2;
        float y0, y1, y2;
        int len, mid, idle;
        float speed, minitem = 1;
        Building next;
        Belt nextc;
        boolean aligned, lateral;

        public void updateTile() {
            minitem = 1f;
            mid = 0;

            if (len == 0)
                return;
            float nextMax = aligned && nextc.minitem < itemSpace ? 1f - (itemSpace - nextc.minitem) : 1f;
            float moved = speed * edelta();

            // Three ordered slots. A successful transfer frees the lead position
            // immediately, so the following slot can advance this tick.
            if (len == 3)
                y2 = move(2, y2, 0, nextMax, moved);
            if (len >= 2)
                y1 = move(1, y1, y2, nextMax, moved);
            y0 = move(0, y0, y1, nextMax, moved);
        }

        private float move(int i, float y, float ahead, float limit, float distance) {
            if (i + 1 < len)
                distance = Mathf.clamp(ahead - itemSpace - y, 0, distance);
            y += distance;
            if (y > limit)
                y = limit;
            if (i > 0 && y > .5f)
                mid = i - 1;
            if (y >= 1f && pass(i == 0 ? item0 : i == 1 ? item1 : item2))
                len = i;
            else if (y < minitem)
                minitem = y;
            return y;
        }

        public boolean pass(Item item) {
            // Belt orientation is fixed. Space and side-entry priority change every tick.
            if (nextc != null) {
                if ((!aligned && !lateral) || !nextc.space(aligned))
                    return false;
                nextc.insert(item, aligned);
                count++;
                return true;
            }
            if (item != null && next != null && next.team == team && next.acceptItem(this, item)) {
                next.handleItem(this, item);
                count++;
                return true;
            }
            return false;
        }

        public boolean acceptItem(Building source, Item item) {
            if (len >= capacity)
                return false;
            Tile facing = getFacingEdge(source.tile, tile);
            if (facing == null)
                return false;
            int direction = Math.abs(facing.relativeTo(tile.x, tile.y) - rotation);
            return (direction == 0 || direction % 2 == 1) && space(direction == 0)
                    && !(source.rotate && next == source);
        }

        boolean space(boolean rear) {
            return len < capacity && (rear ? minitem >= itemSpace : minitem > .7f);
        }

        public void handleItem(Building source, Item item) {
            if (len < capacity)
                insert(item, getFacingEdge(source.tile, tile).relativeTo(tile.x, tile.y) == rotation);
        }

        void insert(Item item, boolean rear) {
            if (idle >= 60)
                active[size++] = this;
            idle = 0;
            // Side input enters before the first item past the midpoint.
            boolean second = !rear && mid == 1;
            if (len == 2) {
                item2 = item1;
                y2 = y1;
            }
            if (second) {
                item1 = item;
                y1 = .5f;
            } else {
                if (len > 0) {
                    item1 = item0;
                    y1 = y0;
                }
                item0 = item;
                y0 = rear ? 0 : .5f;
            }
            len++;
        }
    }

    class DrillNode extends Building {
        int timerDump, dumpTime, itemCapacity, dominantItems;
        float warmup, progress, liquidBoostIntensity, optionalEfficiency, warmupSpeed, delay;
        Item dominantItem;

        float getDrillTime(Item i) {
            return delay;
        }

        public void updateTile() {
            // Mindustry checks consumption before dumping can free inventory.
            boolean canMine = enabled && items.total() < itemCapacity;
            if (timer(timerDump, dumpTime / timeScale)) {
                dump(dominantItem != null && items.has(dominantItem) ? dominantItem : null);
            }

            if (dominantItem == null) {
                return;
            }

            float delay = getDrillTime(dominantItem);

            if (canMine && dominantItems > 0 && efficiency > 0) {
                float speed = Mathf.lerp(1f, liquidBoostIntensity, optionalEfficiency) * efficiency;

                warmup = Mathf.approach(warmup, speed, warmupSpeed);
                progress += delta() * dominantItems * speed * warmup;

            } else {

                warmup = Mathf.approach(warmup, 0f, warmupSpeed);
                return;
            }

            if (dominantItems > 0 && progress >= delay && items.total() < itemCapacity) {
                int amount = (int) (progress / delay);
                for (int i = 0; i < amount; i++) {
                    offload(dominantItem);
                }

                progress %= delay;

            }
        }
    }

    public class ItemBuffer {
        private long[] buffer;
        private int index;

        public ItemBuffer(int capacity) {
            this.buffer = new long[capacity];
        }

        public boolean accepts() {
            return index < buffer.length;
        }

        public void accept(Item item, short data) {
            buffer[index++] = TimeItem.get(data, item.id, now);
        }

        public void accept(Item item) {
            accept(item, (short) -1);
        }

        public Item poll(float speed) {
            if (index > 0) {
                long l = buffer[0];
                float time = TimeItem.time(l);

                if (now >= time + speed || now < time) {
                    return all.get(TimeItem.item(l));
                }
            }
            return null;
        }

        public void remove() {
            System.arraycopy(buffer, 1, buffer, 0, index - 1);
            index--;
        }

    }

    public class DirectionalItemBuffer {
        public final long[][] buffers;
        public final int[] indexes;

        public DirectionalItemBuffer(int capacity) {
            this.buffers = new long[4][capacity];
            this.indexes = new int[5];
        }

        public boolean accepts(int buffer) {
            return indexes[buffer] < buffers[buffer].length;
        }

        public void accept(int buffer, Item item) {
            if (!accepts(buffer))
                return;
            buffers[buffer][indexes[buffer]++] = BufferItem.get(item.id, now);
        }

    }

    class ItemBridgeBuild extends Building {
        int link, timerAccept = 2, itemCapacity;
        IntSeq incoming = new IntSeq();
        float speed;
        ItemBuffer buffer;
        Tile receiver;
        // Incoming faces become active on the sender's first update, preserving
        // construction order even though the topology is known in advance.
        boolean registered;

        void bind() {
            Tile other = tiles.get(link);
            if (other != null && other.block == block
                    && ((ItemBridge) block).positionsValid(tile.x, tile.y, other.x, other.y)
                    && ((ItemBridgeBuild) other.build).link != pos())
                receiver = other;
        }

        public void updateTile() {
            if (receiver == null) {
                if (items.total() > 0)
                    dump();
                return;
            }
            if (!registered) {
                ((ItemBridgeBuild) receiver.build).incoming.add(pos());
                registered = true;
            }
            updateTransport(receiver.build);
        }

        public boolean acceptItem(Building source, Item item) {
            if (items.total() >= itemCapacity)
                return false;
            if (source instanceof ItemBridgeBuild && ((ItemBridgeBuild) source).receiver == tile)
                return true;
            // v160.9 deliberately does not exclude other incoming directions.
            return receiver != null && relativeTo(receiver) != relativeTo(getFacingEdge(source.tile, tile));
        }

        public boolean canDump(Building to, Item item) {
            return checkDump(to);
        }

        protected boolean checkDump(Building to) {
            Tile other = receiver;
            if (other == null) {
                Tile edge = getFacingEdge(to.tile, tile);
                int i = relativeTo(edge.x, edge.y);

                for (int j = 0; j < incoming.size; j++) {
                    int v = incoming.items[j];
                    if (relativeTo(Point2.x(v), Point2.y(v)) == i) {
                        return false;
                    }
                }
                return true;
            }

            int rel = relativeTo(other.x, other.y);
            int rel2 = relativeTo(to.tileX(), to.tileY());

            return rel != rel2;
        }

        public void updateTransport(Building other) {
            if (buffer.accepts() && items.total() > 0) {
                buffer.accept(items.take());
            }

            Item item = buffer.poll(speed / timeScale);
            if (timer(timerAccept, 4 / timeScale) && item != null && other.acceptItem(this, item)) {
                count++;
                other.handleItem(this, item);
                buffer.remove();
            }
        }

    }

    class Cross extends Building {
        float speed;
        int capacity;
        DirectionalItemBuffer buffer;

        public void updateTile() {

            for (int i = 0; i < 4; i++) {
                if (buffer.indexes[i] > 0) {
                    if (buffer.indexes[i] > capacity)
                        buffer.indexes[i] = capacity;
                    long l = buffer.buffers[i][0];
                    float time = BufferItem.time(l);

                    if (now >= time + speed / timeScale || now < time) {

                        Item item = all.get(BufferItem.item(l));
                        Building dest = nearby(i);

                        // skip blocks that don't want the item, keep waiting until they do
                        if (item == null || dest == null || !dest.acceptItem(this, item) || dest.team != team) {
                            continue;
                        }

                        dest.handleItem(this, item);
                        count++;
                        System.arraycopy(buffer.buffers[i], 1, buffer.buffers[i], 0, buffer.indexes[i] - 1);
                        buffer.indexes[i]--;
                    }
                }
            }
        }

        public void handleItem(Building source, Item item) {
            int relative = source.relativeTo(tile);
            buffer.accept(relative, item);
        }

        public boolean acceptItem(Building source, Item item) {
            int relative = source.relativeTo(tile);

            if (relative == -1 || !buffer.accepts(relative))
                return false;
            Building to = nearby(relative);
            return to != null && to.team == team;
        }
    }

    // One carried item and a round-robin cursor per resource.
    class Distributor extends Building {
        Item held;
        Tile from;
        final byte[] cycles = new byte[all.size];
        float speed, time;

        boolean acceptItem(Building source, Item item) {
            return source.team == team && held == null;
        }

        void handleItem(Building source, Item item) {
            held = item;
            from = source.tile;
            time = 0;
        }

        void updateTile() {
            if (held == null)
                return;
            time += delta() / speed;
            for (int i = 0; i < proximity.size; i++) {
                int k = (cycles[held.id] + i) % proximity.size;
                Building other = proximity.get(k);
                if (other.tile == from && from.block == Blocks.overflowGate || !other.acceptItem(this, held))
                    continue;
                if (time >= 1f || !(other instanceof Distributor || other.instantTransfer)) {
                    cycles[held.id] = (byte) ((k + 1) % proximity.size);
                    other.handleItem(this, held);
                    held = null;
                    count++;
                }
                return;
            }
        }
    }

    class Gate extends Building {
        boolean invert, sorter;
        Item filter;

        public boolean acceptItem(Building source, Item item) {
            Building to = getTileTarget(item, source, false);

            return to != null && to.acceptItem(this, item) && to.team == team;
        }

        public void handleItem(Building source, Item item) {
            Building target = getTileTarget(item, source, true);

            if (target != null) {
                target.handleItem(this, item);
                count++;
            }
        }

        public Building getTileTarget(Item item, Building src, boolean flip) {
            int from = relativeToEdge(src.tile);
            if (from == -1)
                return null;
            Building to = nearby((from + 2) % 4);
            boolean fromInst = src.instantTransfer, canForward = to != null && to.team == team
                    && !(fromInst && to.instantTransfer) && to.acceptItem(this, item), inv = invert == enabled;

            // Sorters use the incoming travel direction for their side-selection bit.
            if (sorter) {
                if ((item == filter) != inv)
                    return canForward ? to : null;
                from = (from + 2) % 4;
                inv = true;
            }
            if (!canForward || inv) {
                Building a = nearby(Mathf.mod(from - 1, 4));
                Building b = nearby(Mathf.mod(from + 1, 4));
                boolean ac = a != null && !(fromInst && a.instantTransfer) && a.team == team
                        && a.acceptItem(this, item);
                boolean bc = b != null && !(fromInst && b.instantTransfer) && b.team == team
                        && b.acceptItem(this, item);

                if (!ac && !bc) {
                    return !sorter && inv && canForward ? to : null;
                }

                if (ac && !bc) {
                    to = a;
                } else if (bc && !ac) {
                    to = b;
                } else {
                    to = (rotation & (1 << from)) == 0 ? a : b;
                    if (flip)
                        rotation ^= (1 << from);
                }
            }

            return to;
        }
    }

    FlowNetwork(Seq<Item> all, Spec[] specs) {
        this(all, specs, 0);
    }

    FlowNetwork(Seq<Item> all, Spec[] specs, double epoch) {
        this.epoch = epoch;
        this.all = all;
        nodes = new Building[specs.length];
        int j = 0;
        for (Spec s : specs) {
            Building b;
            if (s.block instanceof Conveyor) {
                Conveyor c = (Conveyor) s.block;
                Belt z = new Belt();
                z.speed = c.speed;
                b = z;
            } else if (s.block instanceof Drill) {
                Drill d = (Drill) s.block;
                DrillNode z = new DrillNode();
                z.dominantItem = s.item;
                z.dominantItems = s.ore;
                z.delay = s.delay;
                z.warmupSpeed = d.warmupSpeed;
                z.itemCapacity = d.itemCapacity;
                z.dumpTime = d.dumpTime;
                b = z;
            } else if (s.block instanceof BufferedItemBridge) {
                BufferedItemBridge c = (BufferedItemBridge) s.block;
                ItemBridgeBuild z = new ItemBridgeBuild();
                z.link = s.link;
                z.speed = c.speed;
                z.buffer = new ItemBuffer(c.bufferCapacity);
                z.itemCapacity = c.itemCapacity;
                b = z;
            } else if (s.block instanceof Junction) {
                Junction c = (Junction) s.block;
                Cross z = new Cross();
                z.speed = c.speed;
                z.capacity = c.capacity;
                z.buffer = new DirectionalItemBuffer(z.capacity);
                b = z;
            } else if (s.block == Blocks.router) {
                Distributor router = new Distributor();
                router.speed = ((Router) s.block).speed;
                b = router;
            } else if (s.block instanceof Sorter filter) {
                Gate z = new Gate();
                z.sorter = true;
                z.invert = filter.invert;
                z.filter = s.item;
                b = z;
            } else if (s.block instanceof OverflowGate) {
                OverflowGate c = (OverflowGate) s.block;
                Gate z = new Gate();
                z.invert = c.invert;
                b = z;
            } else if (s.block instanceof mindustry.world.blocks.storage.CoreBlock)
                b = new Sink();
            else
                throw new AssertionError(s.block);
            b.order = j;
            nodes[j++] = b;
            b.rotation = s.rot;
            b.block = s.block;
            b.rotate = s.block.rotate;
            b.instantTransfer = s.block.instantTransfer;
            for (int x = 0; x < b.block.size; x++)
                for (int y = 0; y < b.block.size; y++)
                    new Tile(s.x + s.block.sizeOffset + x, s.y + s.block.sizeOffset + y, b);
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
                z.next = specs[i].demand ? new Sink() : z.nearby(b.rotation);
                if (z.next instanceof Belt) {
                    Belt n = (Belt) z.next;
                    z.nextc = n;
                    z.aligned = n.rotation == z.rotation;
                    z.lateral = (n.rotation & 1) != (z.rotation & 1);
                }
            }
            if (specs[i].near == null
                    && (b instanceof DrillNode || b instanceof Distributor || b instanceof ItemBridgeBuild)) {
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
        Tile t = tiles.get(x, y);
        if (t != null)
            b.proximity.addUnique(t.build);
    }

    // Snapshot on the game thread. Assume accepting cores, normal power,
    // no boosters and no traffic from outside this operation.
    static FlowNetwork capture(MiningLayout layout) {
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
        mod.planning.NativeQueue.constructionOrder(steps);
        var specs = new ArrayList<Spec>();
        var sinks = new LinkedHashMap<Integer, Spec>();
        boolean assumesDemand = false;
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
                var core = mindustry.Vars.world.build(out.x, out.y);
                if (core != null && core.block instanceof mindustry.world.blocks.storage.CoreBlock)
                    sinks.putIfAbsent(core.pos(), new Spec(core.block, core.tileX(), core.tileY(), 0));
                else if (b == belt && layout.assigned(out.x, out.y)) {
                    // The destination is outside this network. Only this belt may feed it.
                    s.demand = assumesDemand = true;
                } else
                    return null;
            } else if (out != null && out.span)
                s.link = pos(out.x, out.y);
            specs.add(s);
        }
        if (!assumesDemand && sinks.isEmpty() && layout.connectedCount() != 0)
            return null;
        specs.addAll(sinks.values());
        var network = new FlowNetwork(mindustry.Vars.content.items().copy(), specs.toArray(new Spec[0]));
        network.identify(((Conveyor) belt).speed);
        return network;
    }

    // Compare consecutive minutes across the whole network, including newly starved
    // side feeds.
    float delivered;

    // Cache completed measurements only. Node order affects drill discharge and
    // merge priority. Keep exact ordered inputs and remap counts to each graph.
    private static final Map<java.nio.IntBuffer, float[]> recent = Collections
            .synchronizedMap(new LinkedHashMap<java.nio.IntBuffer, float[]>(128, .75f, true) {
                protected boolean removeEldestEntry(Map.Entry<java.nio.IntBuffer, float[]> entry) {
                    return size() > 128;
                }
            });
    private java.nio.IntBuffer signature;

    private void identify(float speed) {
        if (nodes.length > 512)
            return;
        var key = java.nio.IntBuffer.allocate(nodes.length * 12 + 1);
        key.put(Float.floatToIntBits(speed));
        for (Building b : nodes) {
            key.put(b.block.id).put(pos(b.tile.x, b.tile.y)).put(b.rotation).put(b.tile.size).put(b.rotate ? 1 : 0)
                    .put(b.instantTransfer ? 1 : 0);
            if (b instanceof Belt)
                key.put(Float.floatToIntBits(((Belt) b).speed)).put(((Belt) b).next instanceof Sink ? 1 : 0);
            else if (b instanceof DrillNode) {
                var d = (DrillNode) b;
                key.put(d.dominantItem.id).put(d.dominantItems).put(Float.floatToIntBits(d.delay))
                        .put(Float.floatToIntBits(d.warmupSpeed)).put(d.dumpTime);
            } else if (b instanceof ItemBridgeBuild) {
                var bridge = (ItemBridgeBuild) b;
                key.put(bridge.link).put(Float.floatToIntBits(bridge.speed)).put(bridge.buffer.buffer.length);
            } else if (b instanceof Cross) {
                var cross = (Cross) b;
                key.put(Float.floatToIntBits(cross.speed)).put(cross.capacity);
            } else if (b instanceof Distributor)
                key.put(Float.floatToIntBits(((Distributor) b).speed));
            else if (b instanceof Gate g)
                key.put(g.invert ? 1 : 0).put(g.filter == null ? -1 : g.filter.id);
            key.put(b.block.itemCapacity);
        }
        key.flip();
        signature = key.asReadOnlyBuffer();
    }

    Map<Link, Float> measure(ProductionGraph graph, float speed) {
        var key = !fixedOrder && signature != null && signature.get(0) == Float.floatToIntBits(speed) ? signature
                : null;
        float[] counts = key == null ? null : recent.get(key);
        if (counts == null) {
            counts = sample(speed);
            if (key != null)
                recent.put(key, counts);
        }
        delivered = counts[nodes.length];
        Map<Link, Float> rates = new IdentityHashMap<>();
        for (var part : Arrays.asList(graph.collection, graph.delivery))
            for (Link link : part) {
                Tile t = tiles.get(link.x, link.y);
                if (t != null)
                    rates.put(link, counts[t.build.order]);
            }
        return rates;
    }

    private static boolean steady(int a, int b) {
        return Math.abs(a - b) <= 2 && (a == 0) == (b == 0);
    }

    private float[] sample(float speed) {
        advance(Math.max(7200, (int) Math.ceil(nodes.length / speed)));
        int priorReceived = 0;
        int[] previous = new int[nodes.length];
        for (int window = 0; window < 6; window++) {
            resetCounts();
            advance(3600);
            boolean stable = window > 0 && steady(received, priorReceived);
            for (int i = 0; i < nodes.length; i++) {
                int a = nodes[i].count, b = previous[i];
                if (!steady(a, b))
                    stable = false;
            }
            delivered = (priorReceived + received) / 120f;
            priorReceived = received;
            if (stable || window == 5)
                break;
            for (int i = 0; i < nodes.length; i++)
                previous[i] = nodes[i].count;
        }
        float[] counts = new float[nodes.length + 1];
        for (int i = 0; i < nodes.length; i++)
            counts[i] = (nodes[i].count + previous[i]) / 120f;
        counts[nodes.length] = delivered;
        return counts;
    }

    void advance(int ticks) {
        if (active == null) {
            // Passive gates still transfer items but have no slot to swap when a belt
            // sleeps.
            active = new Building[nodes.length];
            for (Building b : nodes)
                if (b.block.update)
                    active[size++] = b;
        }
        while (ticks-- > 0) {
            if ((tick & 63) == 0 && Thread.currentThread().isInterrupted())
                throw new java.util.concurrent.CancellationException();
            tick++;
            now = (float) (epoch + tick);
            for (int i = 0; i < size; i++) {
                Building b = active[i];
                if (b instanceof Belt) {
                    Belt belt = (Belt) b;
                    if (belt.len == 0) {
                        belt.minitem = 1;
                        belt.mid = 0;
                        if (!fixedOrder && ++belt.idle == 60)
                            active[i--] = active[--size];
                    } else {
                        belt.idle = 0;
                        belt.updateTile();
                    }
                } else
                    b.updateTile();
            }
        }
    }

    void resetCounts() {
        received = 0;
        for (Building b : nodes)
            b.count = 0;
    }
}
