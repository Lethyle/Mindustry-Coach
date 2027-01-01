/*
 * Publish changed tiles and camera bounds while a local desktop viewer is present.
 *
 * Referenced by TileDetection.
 * Uses TileClassifier, TileFiles, HeatmapGenerator.
 */
package mod.world;

import arc.Core;
import arc.util.Log;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.BitSet;
import mindustry.Vars;
import mindustry.world.Tile;
import mod.HeatmapGenerator;
import mod.io.TileFiles;

public final class LiveMap {
    // Little endian. The reader copies an even revision and verifies it again
    // before applying a batch. Missed batches use the complete tile table.
    private static final int HEADER = 64, STRIDE = 16, LIMIT = 65536;
    private final java.util.concurrent.atomic.AtomicInteger fence = new java.util.concurrent.atomic.AtomicInteger();
    private MappedByteBuffer out;
    private Path file;
    private long check, heartbeat;
    private int width, height, revision, camera, changes, overlay;
    private final BitSet dirty = new BitSet();
    private TileClassifier classifier;
    private Object team, plan, path, rates;
    private boolean refresh;
    private final byte[] cell = new byte[STRIDE];

    public void close() {
        if (out != null)
            out.putInt(0, 0);
        out = null;
        plan = path = rates = null;
        classifier = null;
        team = null;
        dirty.clear();
        if (file != null)
            try {
                Files.deleteIfExists(file);
            } catch (java.io.IOException ignored) {
                // Windows keeps a mapped file until both processes release it.
                file.toFile().deleteOnExit();
            }
        file = null;
    }

    public void mark(Tile t) {
        if (out == null)
            return;
        if (t == null) {
            dirty.set(0, width * height);
            return;
        }
        int size = t.build == null ? 1 : t.build.block.size;
        int x = size == 1 ? t.x : t.build.tileX() + t.build.block.sizeOffset;
        int y = size == 1 ? t.y : t.build.tileY() + t.build.block.sizeOffset;
        for (int j = Math.max(0, y); j < Math.min(height, y + size); j++)
            if (x < width && x + size > 0)
                dirty.set(j * width + Math.max(0, x), j * width + Math.min(width, x + size));
    }

    public void update(boolean queueChanged, mod.ui.GameGUI gui) {
        if (Vars.headless || Vars.mobile || Vars.state.rules.fog || Vars.state.rules.pvp || Vars.player == null
                || !Vars.state.isGame()) {
            if (out != null)
                close();
            return;
        }
        long now = System.currentTimeMillis();
        try {
            if (out != null
                    && (team != Vars.player.team() || width != Vars.world.width() || height != Vars.world.height()))
                close();
            if (now >= check) {
                check = now + 500;
                Path dir = TileFiles.directory(), request = dir.resolve("viewer.watch");
                if (!Files.isRegularFile(request, LinkOption.NOFOLLOW_LINKS)
                        || Math.abs(now - Files.getLastModifiedTime(request).toMillis()) > 2500) {
                    if (out != null)
                        close();
                    return;
                }
                if (out == null)
                    open(dir);
            }
            if (out == null)
                return;
            var current = HeatmapGenerator.activePlan();
            var preview = gui.previewPath();
            var evaluation = HeatmapGenerator.layout.evaluation;
            var flow = evaluation == null ? null : evaluation.displayed;
            if (refresh || preview != path || flow != rates || queueChanged || plan != current || !dirty.isEmpty()) {
                out.putInt(4, ++revision);
                fence.incrementAndGet();
                int count = 0;
                for (int p = dirty.nextSetBit(0); p >= 0; p = dirty.nextSetBit(p + 1)) {
                    if (count < LIMIT)
                        out.putInt(changes + count * 4, p);
                    count++;
                    int x = p % width, y = p / width;
                    Tile tile = Vars.world.tile(x, y);
                    classifier.write(tile, cell, 0);
                    var block = tile.block();
                    cell[TileChannels.DRILL] = (byte) (block instanceof mindustry.world.blocks.production.Drill ? 1
                            : 0);
                    cell[TileChannels.CONVEYOR] = (byte) (block instanceof mindustry.world.blocks.distribution.Conveyor
                            ? 1
                            : 0);
                    cell[15] = (byte) (tile.build == null ? 0 : tile.build.rotation + 1);
                    out.position(HEADER + ((height - 1 - y) * width + x) * STRIDE);
                    out.put(cell);
                }
                dirty.clear();
                out.putLong(56, now);
                out.putInt(16, count);
                int n = 0;
                var unit = Vars.player.unit();
                if (unit != null)
                    for (var b : unit.plans()) {
                        if (n >= LIMIT)
                            break;
                        block(n++, b.x, b.y, b.rotation, b.breaking ? 2 : 1, b.block);
                    }
                if (current != null)
                    for (var b : current.steps) {
                        if (n >= LIMIT)
                            break;
                        block(n++, b.x, b.y, b.rotation, 3, b.block);
                    }
                if (preview != null)
                    for (int[] edge : preview) {
                        if (n >= LIMIT)
                            break;
                        block(n++, edge[0], edge[1],
                                edge[2] > edge[0] ? 0 : edge[2] < edge[0] ? 2 : edge[3] > edge[1] ? 1 : 3, 4,
                                mindustry.content.Blocks.conveyor);
                    }
                if (flow != null && current != null)
                    for (var entry : flow.entrySet()) {
                        if (n >= LIMIT)
                            break;
                        var link = entry.getKey();
                        // Negative x distinguishes rate samples from tile records.
                        block(n, ~link.x, link.y, 0, 5, null);
                        out.putFloat(overlay + n++ * 12 + 8, entry.getValue());
                    }
                out.putInt(20, n);
                path = preview;
                rates = flow;
                plan = current;
                refresh = false;
                fence.incrementAndGet();
                out.putInt(4, ++revision);
            }
            var c = Core.camera;
            out.putInt(24, ++camera);
            fence.incrementAndGet();
            out.putFloat(28, c.position.x / Vars.tilesize + .5f);
            out.putFloat(32, c.position.y / Vars.tilesize + .5f);
            out.putFloat(36, c.width / Vars.tilesize);
            out.putFloat(40, c.height / Vars.tilesize);
            if (now >= heartbeat) {
                out.putLong(48, now);
                heartbeat = now + 250;
            }
            fence.incrementAndGet();
            out.putInt(24, ++camera);
        } catch (Exception e) {
            close();
            check = now + 5000;
            Log.warn("Map viewer unavailable: @", e);
        }
    }

    private void block(int n, int x, int y, int rotation, int kind, mindustry.world.Block b) {
        int i = overlay + n * 12;
        out.putInt(i, x);
        out.putInt(i + 4, y);
        out.put(i + 8, (byte) rotation);
        out.put(i + 9, (byte) kind);
        out.put(i + 10, (byte) (b == null ? 1 : b.size));
        out.put(i + 11, (byte) (b instanceof mindustry.world.blocks.production.Drill ? 1
                : b instanceof mindustry.world.blocks.distribution.Conveyor ? 2 : 0));
    }

    private void open(Path dir) throws java.io.IOException {
        width = Vars.world.width();
        height = Vars.world.height();
        if (width <= 0 || height <= 0 || (long) width * height > 4000000)
            return;
        team = Vars.player.team();
        classifier = new TileClassifier(new BlockRegistry(), team, new ScanStatistics());
        changes = HEADER + width * height * STRIDE;
        overlay = changes + LIMIT * 4;
        file = Files.createTempFile(dir, "viewer-", ".mmap");
        try (var channel = FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS)) {
            out = channel.map(FileChannel.MapMode.READ_WRITE, 0, overlay + LIMIT * 12);
        }
        out.order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(8, width);
        out.putInt(12, height);
        revision = camera = 0;
        heartbeat = 0;
        refresh = true;
        dirty.set(0, width * height);
        out.putInt(0, 0x4d415001);
    }
}
