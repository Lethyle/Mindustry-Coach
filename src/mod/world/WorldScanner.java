/*
 * Update the map representation as terrain and buildings change.
 *
 * Referenced by TileDetection, PlanningCase.
 * Uses BlockRegistry, ScanStatistics, TileClassifier.
 */
package mod.world;

import java.util.*;
import mindustry.Vars;
import mindustry.game.Team;
import mindustry.world.Tile;
import static mod.world.TileChannels.*;
import static mod.world.BlockRegistry.*;

/**
 * One cache per world. Capture on the game thread, then lend it to one worker
 * until completion.
 */
public final class WorldScanner {
    private final BlockRegistry registry = new BlockRegistry();
    private final BitSet dirty = new BitSet();
    private byte[] buffer, ownership, floorDrops;
    private final Map<Integer, String> coreNames = new HashMap<>();
    private int width, height, touched;
    private Team team;
    private long[] blocks;
    private final Map<Integer, Object> configs = new HashMap<>();
    private boolean blocksChanged;

    public boolean blocksChanged() {
        return blocksChanged;
    }

    private void compareBlock(int p, Tile tile) {
        long state = tile == null ? 0 : tile.block().id + 1L;
        Object config = null;
        if (tile != null && tile.build != null) {
            var b = tile.build;
            var target = mod.planning.PlanStep.blockOf(b);
            state |= (long) (target == null ? 0 : target.id + 1) << 16;
            state |= (long) b.team.id << 32;
            if (b.block.rotate)
                state |= (long) b.rotation << 48;
            if (b.block.configurable && b.tile == tile)
                config = b.config();
        }
        Object old = config == null ? configs.remove(p) : configs.put(p, config);
        if (blocks[p] != state || !Objects.deepEquals(old, config))
            blocksChanged = true;
        blocks[p] = state;
    }

    private ScanStatistics stats;
    private TileClassifier classifier;
    private boolean rebuild = true;

    public void invalidate() {
        rebuild = true;
    }

    public ScanStatistics statistics() {
        return stats;
    }

    public int touched() {
        return touched;
    }

    /**
     * Called both before and after mutations, including a multi-block's old
     * footprint.
     */
    public void mark(Tile tile) {
        if (rebuild)
            return;
        if (tile == null || width != Vars.world.width() || height != Vars.world.height()) {
            invalidate();
            return;
        }
        int x = tile.x, y = tile.y;
        if (x < 0 || y < 0 || x >= width || y >= height)
            return;
        dirty.set(y * width + x);
        if (tile.build == null || tile.build.block.size <= 1)
            return;
        int offset = tile.build.block.sizeOffset, side = tile.build.block.size;
        x = tile.build.tileX() + offset;
        y = tile.build.tileY() + offset;
        for (int j = Math.max(0, y); j < Math.min(y + side, height); j++)
            dirty.set(j * width + Math.max(0, x), j * width + Math.min(width, x + side));
    }

    public WorldSnapshot capture() {
        int w = Vars.world.width(), h = Vars.world.height();
        Team own = Vars.player.team();
        blocksChanged = blocks == null || w != width || h != height;
        if (blocksChanged) {
            blocks = new long[w * h];
            configs.clear();
        }
        boolean full = rebuild || w != width || h != height || own != team;
        // An interrupted capture must never leave a partially updated cache reusable.
        rebuild = true;
        touched = 0;
        if (full) {
            width = w;
            height = h;
            team = own;
            stats = new ScanStatistics();
            classifier = new TileClassifier(registry, team, stats);
            coreNames.clear();
            if (buffer == null || buffer.length != w * h * COUNT) {
                buffer = new byte[w * h * COUNT];
                ownership = new byte[w * h];
                floorDrops = new byte[w * h];
            }
            for (int y = 0; y < h; y++) {
                int base = (h - 1 - y) * w * COUNT;
                for (int x = 0; x < w; x++, base += COUNT)
                    write(x, y, y * w + x, base);
            }
            touched = w * h;
        } else {
            for (int p = dirty.nextSetBit(0); p >= 0; p = dirty.nextSetBit(p + 1)) {
                int y = p / w, x = p - y * w, base = ((h - 1 - y) * w + x) * COUNT;
                // The old channels still describe this tile until the rescan overwrites them.
                subtract(p, base);
                write(x, y, p, base);
                touched++;
            }
        }
        dirty.clear();
        rebuild = false;
        return new WorldSnapshot(w, h, COUNT, buffer, 0, floorDrops);
    }

    private void write(int x, int y, int p, int base) {
        Tile tile = Vars.world.tile(x, y);
        compareBlock(p, tile);
        floorDrops[p] = tile == null || tile.floor() == null ? 0
                : registry.drops.getOrDefault(tile.floor().itemDrop, 0).byteValue();
        if (tile == null) {
            Arrays.fill(buffer, base, base + COUNT, (byte) 0);
            ownership[p] = 0;
            return;
        }
        int before = stats.scanned;
        classifier.write(tile, buffer, base);
        // 0 absent, 1 terrain, 2 friendly building, 3 other building.
        ownership[p] = (byte) (stats.scanned == before ? 0 : tile.build == null ? 1 : tile.build.team == team ? 2 : 3);
        if (buffer[base + FRIENDLY_CORE] != 0 || buffer[base + ENEMY_CORE] != 0)
            coreNames.put(p, getBlockName(tile.build.block));
    }

    private void subtract(int p, int base) {
        if (ownership[p] == 0)
            return;
        stats.scanned--;
        int ore = buffer[base + ORE] & 255;
        if (ore > 0)
            stats.oreCounts[ore - 1]--;
        if (ownership[p] == 1)
            return;
        boolean own = ownership[p] == 2;
        if (own)
            stats.builtFriendly--;
        else
            stats.builtEnemy--;
        int factory = buffer[base + FACTORY] & 255;
        if (factory > 0)
            (own ? stats.friendly : stats.enemy)[(factory - 1) % canonicalFactoryList.length]--;
        if (buffer[base + FRIENDLY_CORE] != 0 || buffer[base + ENEMY_CORE] != 0) {
            String name = coreNames.remove(p);
            Map<String, Integer> counts = own ? stats.friendlyCores : stats.enemyCores;
            int n = counts.get(name);
            if (n == 1)
                counts.remove(name);
            else
                counts.put(name, n - 1);
        }
    }
}
