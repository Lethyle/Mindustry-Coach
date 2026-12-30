/*
 * Advance the settings diorama using local inventories and belt queues.
 *
 * Referenced by CovePreview.
 * Uses the Copper Cove tile export and read-only block definitions.
 */
package mod.ui.preview;

import mod.ui.*;

import arc.struct.Seq;
import arc.math.geom.Point2;
import mindustry.Vars;
import mod.mining.PreviewFlow;
import mindustry.world.Block;
import mindustry.world.blocks.production.Drill;

import static mindustry.content.Blocks.*;
import static arc.math.geom.Geometry.*;

final class CoveSimulation {
    final Cell[][] grid;
    final int left, bottom, columns, rows;
    final float originX, originY, worldWidth, worldHeight;

    private static final byte[] source = Vars.mods.getMod(mod.TileDetection.class).root.child("preview")
            .child("cove.bin").readBytes();

    private static java.io.DataInputStream data() {
        return new java.io.DataInputStream(new java.io.ByteArrayInputStream(source));
    }

    static float aspect() {
        try (java.io.DataInputStream in = data()) {
            in.readInt();
            return (float) in.readUnsignedShort() / in.readUnsignedShort();
        } catch (java.io.IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    float px(Cell c) {
        return (c.x - originX) * 32;
    }

    float py(Cell c) {
        return (c.y - originY) * 32;
    }

    boolean contains(int x, int y) {
        return x >= left && x < left + columns && y >= bottom && y < bottom + rows;
    }

    final Seq<Cell> tiles = new Seq<>(), machinery = new Seq<>();
    final Seq<Cell> conveyors = new Seq<>(), bridges = new Seq<>(), bridgeEnds = new Seq<>(), buildings = new Seq<>(),
            terminals = new Seq<>(), emitters = new Seq<>();
    int ticks;
    float remainder;

    private final PreviewFlow flow;

    static final class Cell extends PreviewFlow.Node {
        int blend, sx = 1, sy = 1, mask, exits, inputs, bridgeDir;
        boolean pickup;

        int span() {
            return link == null ? 0 : Math.abs(link.x - x) + Math.abs(link.y - y);
        }

        Block floor = sand, ore = air;
        Cell link;
        final Seq<Cell> outputs = new Seq<>();

        Cell() {
            block = air;
        }

        boolean delivery, collection;

        boolean device() {
            return block == router || block == underflowGate || block == overflowGate;
        }

        boolean belt() {
            return block == conveyor || block == itemBridge || device() || block == junction;
        }

        boolean turret() {
            return block == duo || block == scatter;
        }

        boolean terminal() {
            return turret() || block == coreShard || block == graphitePress;
        }

        boolean destination() {
            return block == conveyor && outputs.size == 1 && outputs.first().terminal();
        }

    }

    CoveSimulation() {
        try (java.io.DataInputStream in = data()) {
            left = in.readUnsignedShort();
            bottom = in.readUnsignedShort();
            columns = in.readUnsignedShort();
            rows = in.readUnsignedShort();
            originX = left - .5f;
            originY = bottom - .5f;
            worldWidth = columns * 32f;
            worldHeight = rows * 32f;
            grid = new Cell[left + columns + 1][bottom + rows + 1];
            for (int y = bottom; y < bottom + rows; y++)
                for (int x = left; x < left + columns; x++) {
                    Cell c = grid[x][y] = new Cell();
                    c.x = x;
                    c.y = y;
                    tiles.add(c);
                }
            for (Cell c : tiles) {
                c.floor = Vars.content.block(in.readUTF());
                c.ore = Vars.content.block(in.readUTF());
                c.block = Vars.content.block(in.readUTF());
                if (c.block == air)
                    continue;
                c.dir = in.readByte();
                if (c.block == conveyor) {
                    c.blend = in.readByte();
                    c.sx = in.readByte();
                    c.sy = in.readByte();
                } else if (c.block == itemBridge) {
                    int target = in.readInt();
                    if (target != -1) {
                        c.link = grid[Point2.x(target)][Point2.y(target)];
                        c.dir = c.bridgeDir = c.link.bridgeDir = direction(c.link.x - c.x, c.link.y - c.y);
                    }
                } else if (c.block instanceof Drill) {
                    c.mineral = Vars.content.item(in.readUTF());
                    c.oreCount = in.readUnsignedShort();
                }
                if (c.belt() || c.block instanceof Drill || c.terminal())
                    machinery.add(c);
            }
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("Cannot read preview scene", ex);
        }
        machinery.sort((a, b) -> a.y == b.y ? Integer.compare(a.x, b.x) : Integer.compare(b.y, a.y));
        // Resolve multiblock footprints separately so the underlying ore stays visible.
        for (Cell c : machinery)
            if (c.block.size > 1) {
                int start = -(c.block.size - 1) / 2;
                for (int i = start; i < start + c.block.size; i++)
                    for (int j = start; j < start + c.block.size; j++)
                        grid[c.x + i][c.y + j] = c;
            }
        for (Cell c : machinery) {
            if (c.link != null) {
                c.outputs.add(c.link);
                c.bridgeTarget = Point2.pack(c.link.x, c.link.y);
            } else if (c.block == conveyor)
                add(c, c.dir);
        }
        for (Cell c : machinery)
            if (c.device() || c.block == itemBridge && c.link == null) {
                for (int d = 0; d < 4; d++) {
                    Cell target = neighbor(c, d);
                    if (target == null)
                        continue;
                    if (target.block == conveyor && target.dir != ((d + 2) & 3)
                            || target.terminal() && target.block != graphitePress) {
                        add(c, d);
                        if (c.block == itemBridge)
                            c.dir = d;
                    }
                }
            }
        for (Cell c : machinery)
            if (c.block == conveyor) {
                for (int d = 0; d < 4; d++) {
                    Cell other = neighbor(c, d);
                    if (other == null || d == c.dir)
                        continue;
                    if (other.block instanceof Drill)
                        c.pickup = true;
                    if (other.block == graphitePress) {
                        c.mask |= 1 << d;
                        markDelivery(c);
                    }
                }
            }
        // Trace the delivery run back to its last drill input or collection merge.
        for (Cell c : machinery)
            if (c.block == conveyor && (c.pickup || c.inputs > 1) && !c.delivery && !downstreamPickup(c)) {
                c.collection = true;
                markDelivery(c);
            }
        for (Cell c : machinery) {
            if (c.block == conveyor)
                conveyors.add(c);
            else
                buildings.add(c);
            if (c.block == itemBridge)
                bridgeEnds.add(c);
            if (c.link != null)
                bridges.add(c);
            if (c.terminal())
                terminals.add(c);
            if (c.block instanceof Drill || c.block == graphitePress)
                emitters.add(c);
            c.feeder = c.delivery && feedsTurret(c);
            if (c.feeder)
                for (int d = 0; d < 4; d++)
                    if ((c.exits & (1 << d)) != 0) {
                        Cell t = neighbor(c, d);
                        while (t != null && t.block == junction) {
                            t.feederLanes |= 1 << d;
                            t = neighbor(t, d);
                        }
                    }
        }
        flow = new PreviewFlow(machinery);
    }

    void measure() {
        flow.measure();
        flow.reset();
    }

    void reset() {
        flow.reset();
        ticks = 0;
        remainder = 0;
    }

    void prepare(boolean immediate) {
        // Spread the same deterministic warmup over idle Plan frames.
        flow.warmup(immediate ? Integer.MAX_VALUE : 120);
    }

    private static int direction(int dx, int dy) {
        return dx > 0 ? 0 : dy > 0 ? 1 : dx < 0 ? 2 : 3;
    }

    private Cell neighbor(Cell c, int d) {
        int x = c.x + d4x(d), y = c.y + d4y(d);
        return x >= 0 && x < grid.length && y >= 0 && y < grid[x].length ? grid[x][y] : null;
    }

    private boolean downstreamPickup(Cell c) {
        for (Cell to : c.outputs)
            if (!to.device() && !to.terminal() && (to.pickup || to.inputs > 1 || downstreamPickup(to)))
                return true;
        return false;
    }

    private void markDelivery(Cell c) {
        if (c.delivery || c.terminal())
            return;
        c.delivery = true;
        for (Cell to : c.outputs)
            markDelivery(to);
    }

    private void add(Cell from, int d) {
        Cell to = grid[from.x + d4x(d)][from.y + d4y(d)];
        from.mask |= 1 << d;
        from.exits |= 1 << d;
        while (to.block == junction) {
            to.mask |= 5 << (d % 2);
            to.exits |= 1 << d;
            to.delivery = true;
            to = grid[to.x + d4x(d)][to.y + d4y(d)];
        }
        if (!to.belt() && !to.terminal())
            throw new IllegalStateException("Missing preview link at " + from.x + "," + from.y);
        if (to.belt()) {
            to.inputs++;
            if (to.device())
                to.dir = d;
            to.mask |= 1 << ((d + 2) % 4);
        }
        from.outputs.add(to);
    }

    // The exported routes form an acyclic network. Preserve through traffic on the
    // other junction lane.
    private boolean feedsTurret(Cell c) {
        if (c.turret())
            return true;
        for (Cell to : c.outputs)
            if (feedsTurret(to))
                return true;
        return false;
    }

    void step() {
        flow.advance(1);
        ticks++;
    }

    void advance(float delta) {
        remainder += Math.min(.1f, delta) * 60;
        while (remainder >= 1) {
            step();
            remainder--;
        }
    }
}
