/*
 * Check reverse distances from delivery targets.
 *
 * Referenced by the JUnit regression suite.
 * Uses DestinationField.
 */
package mod.planning.layout;

import java.util.Arrays;

public class DestinationFieldTest {
    @org.junit.jupiter.api.Test
    void distinguishesCornersGapsAndDetours() {
        int w = 32;
        boolean[] target = new boolean[w * w];
        byte[] blocked = new byte[w * w];
        for (int[] a : new int[][] { { 10, 10, 3 }, { 13, 10, 4 }, { 17, 14, 5 } })
            for (int y = 0; y < a[2]; y++)
                for (int x = 0; x < a[2]; x++)
                    target[(a[1] + y) * w + a[0] + x] = true;
        DestinationField f = new DestinationField(w, target, blocked);
        if (f.group(10 * w + 10) != f.group(13 * w + 16) || f.group(10 * w + 10) == f.group(14 * w + 17))
            throw new AssertionError("edge vs corner");
        if (f.distance(13 * w + 12) != 1)
            throw new AssertionError("notch");
        for (int y = 0; y < 27; y++)
            blocked[y * w + 7] = 1;
        int source = 11 * w + 5;
        f = new DestinationField(w, target, blocked);
        int[] box = f.window(Arrays.asList(source));
        if (box[3] < 27 || box[2] < 21 || f.distance(source) == Integer.MAX_VALUE)
            throw new AssertionError("detour");
    }
}
