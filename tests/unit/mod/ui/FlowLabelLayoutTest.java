/*
 * Keep destination text fixed on short and long belts at different scales.
 *
 * Referenced by the regression suite.
 * Uses FlowLabelLayout and directed conveyor links.
 */
package mod.ui;

import java.util.*;
import arc.math.geom.*;
import mod.planning.layout.ProductionGraph.Link;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class FlowLabelLayoutTest {
    @ParameterizedTest
    @ValueSource(ints = { 8, 16, 24, 32, 48, 64 })
    void destinationStaysOnAxisAtFullSize(int tile) {
        for (int direction = 0; direction < 4; direction++) {
            int dx = Geometry.d4x(direction), dy = Geometry.d4y(direction);
            for (int length = 0; length <= 5; length++) {
                var links = new HashMap<Integer, Link>();
                for (int i = 0; i <= length; i++)
                    links.put(Point2.pack(-i * dx, -i * dy),
                            new Link(-i * dx, -i * dy, (1 - i) * dx, (1 - i) * dy, 0, 1, 5));
                var end = links.get(0);
                var placer = new FlowLabelLayout(links, Map.of(), Map.of(), Set.of(), Set.of(end));
                placer.begin(false, tile, tile, 0, 0, 500, 500);
                var box = new Rect();
                int width = dx == 0 ? 14 : 42, height = dy == 0 ? 14 : 42;
                assertTrue(placer.place(end, links.get(Point2.pack(-dx, -dy)), box, 0, 0, width, height, 42, false));
                assertEquals(width, box.width);
                assertEquals(height, box.height);
                float x = box.x + box.width / 2, y = box.y + box.height / 2;
                assertEquals(0f, x * dy - y * dx, .001f);
                float distance = -(x * dx + y * dy);
                assertTrue(distance >= 0 && distance <= length * tile);
            }
        }
    }
}
