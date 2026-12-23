package mod.world;

/**
 * Packed rows in file order. The scanner owns the bytes until synchronous
 * consumers return.
 */
public final class WorldSnapshot {
    public final int width, height, channels, offset;
    public final byte[] bytes;

    public WorldSnapshot(int width, int height, int channels, byte[] bytes, int offset) {
        this.width = width;
        this.height = height;
        this.channels = channels;
        this.bytes = bytes;
        this.offset = offset;
    }
}
