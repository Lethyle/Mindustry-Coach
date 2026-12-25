package mod.mining;

import java.util.Arrays;
import mod.world.BlockRegistry;

public class VeinProtectionTest {
    public static void main(String[] args) {
        byte sand = (byte)(Arrays.asList(BlockRegistry.canonicalOreList).indexOf("sand") + 1);
        byte[] tiles = new byte[20 * 12];
        Arrays.fill(tiles, 0, 200, sand);
        tiles[45] = 1; // effective copper drop on sand
        tiles[220] = sand;
        var deposits = OreVeinDetector.detect(20, 12, tiles);
        if (deposits.size() != 3 || deposits.get(0).tiles.size() != 199
                || deposits.get(0).protectsRoutingSpace() || !deposits.get(1).protectsRoutingSpace()
                || !deposits.get(2).protectsRoutingSpace()) throw new AssertionError();
        Arrays.fill(tiles, (byte)1);
        if (!OreVeinDetector.detect(20, 12, tiles).get(0).protectsRoutingSpace()) throw new AssertionError();
        System.out.println("PASS extensive sand, scarce sand, overlaid ore and extensive copper");
    }
}
