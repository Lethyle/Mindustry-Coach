/*
 * Expose captured map data to downstream planners and export tools.
 *
 * Referenced by MiningPlanner, PlanningQueue, PlanPreparation.
 */
package mod.world;

/**
 * Packed rows in file order. The scanner owns the bytes until synchronous
 * consumers return.
 */
public final class WorldSnapshot {
    public final int width, height, channels, offset;
    public final byte[] bytes;
    // Optional live metadata in world order. The exported tensor stays unchanged.
    public final byte[] floorDrops;

    public WorldSnapshot(int width, int height, int channels, byte[] bytes, int offset) {
        this(width, height, channels, bytes, offset, null);
    }

    public WorldSnapshot(int width, int height, int channels, byte[] bytes, int offset, byte[] floorDrops) {
        this.floorDrops = floorDrops;
        this.width = width;
        this.height = height;
        this.channels = channels;
        this.bytes = bytes;
        this.offset = offset;
    }
}
