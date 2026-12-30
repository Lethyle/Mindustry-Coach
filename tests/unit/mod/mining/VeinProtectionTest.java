/*
 * Check that nearby deposits retain usable space.
 *
 * Referenced by the JUnit regression suite.
 * Uses BlockRegistry, OreVeinDetector.
 */
package mod.mining;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import mod.world.BlockRegistry;

public class VeinProtectionTest {
    @Test
    void protectsScarceDeposits() {
        byte sand = (byte) (Arrays.asList(BlockRegistry.canonicalOreList).indexOf("sand") + 1);
        byte[] tiles = new byte[20 * 12];
        Arrays.fill(tiles, 0, 200, sand);
        tiles[45] = 1; // effective copper drop on sand
        tiles[220] = sand;
        var deposits = OreVeinDetector.detect(20, 12, tiles);
        if (deposits.size() != 3 || deposits.get(0).tiles.size() != 199 || deposits.get(0).protectsRoutingSpace()
                || !deposits.get(1).protectsRoutingSpace() || !deposits.get(2).protectsRoutingSpace())
            throw new AssertionError();
        byte[] floors = tiles.clone();
        floors[45] = sand;
        var copper = deposits.get(1);
        var hidden = OreVeinDetector.underlyingSand(copper, deposits, 20, 12, floors);
        if (!hidden.equals(java.util.Set.of(deposits.get(0))))
            throw new AssertionError("Wrong sand component");
        if (!OreVeinDetector.underlyingSand(deposits.get(0), deposits, 20, 12, floors).isEmpty()
                || !OreVeinDetector.underlyingSand(copper, deposits, 20, 12, null).isEmpty())
            throw new AssertionError("Explicit sand or legacy snapshot");
        floors[45] = 0;
        if (!OreVeinDetector.underlyingSand(copper, deposits, 20, 12, floors).isEmpty())
            throw new AssertionError("Copper on stone must preserve neighboring sand");
    }

    @Test
    void protectsLargeCopperDeposits() {
        byte[] tiles = new byte[20 * 12];
        Arrays.fill(tiles, (byte) 1);
        if (!OreVeinDetector.detect(20, 12, tiles).get(0).protectsRoutingSpace())
            throw new AssertionError();
    }
}
