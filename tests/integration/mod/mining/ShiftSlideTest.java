/*
 * Verify Shift slides across a step between two parallel belts.
 *
 * Referenced by the headless integration suite.
 * Uses ConveyorEdit and the committed layout.
 */
package mod.mining;

import arc.math.geom.Geometry;
import arc.math.geom.Point2;
import java.util.*;
import mod.planning.Delivery;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class ShiftSlideTest extends mod.GameWorld {
    private int dx, dy;

    private int x(int along, int across) {
        return 20 + dx * along - dy * across;
    }

    private int y(int along, int across) {
        return 20 + dy * along + dx * across;
    }

    private List<int[]> route(int depth) {
        var links = new ArrayList<int[]>();
        int a = -9, b = 2;
        for (int[] end : new int[][] { { -4, 2 }, { -4, depth }, { 4, depth }, { 4, 2 }, { 9, 2 } }) {
            while (a != end[0] || b != end[1]) {
                int u = a + Integer.signum(end[0] - a), v = b + Integer.signum(end[1] - b);
                links.add(new int[] { x(a, b), y(a, b), x(u, v), y(u, v), a == 8 ? 1 : 0, 0 });
                a = u;
                b = v;
            }
        }
        return links;
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 1, 2, 3 })
    void preservesBothNeighborsBeforeAtAndPastAlignment(int dir) {
        dx = Geometry.d4x(dir);
        dy = Geometry.d4y(dir);
        var layout = HistoryLayout.at(0);
        layout.input.belt = (mindustry.world.blocks.distribution.Conveyor) mindustry.content.Blocks.conveyor;
        layout.input.beltRate = 5;
        layout.input.unitRate = 1;
        layout.input.destination[x(9, 2) + 40 * y(9, 2)] = true;
        layout.links.addAll(route(0));
        layout.describe = m -> layout.plan;
        var link = layout.editTopology().edges.get(Point2.pack(20, 20));
        var edit = new ConveyorEdit(layout, link, false, false, null, List.of());
        edit.slide = edit.restricted = true;
        for (int depth : new int[] { 1, 2, 3, 2, 1 }) {
            assertTrue(edit.preview(new Delivery(null, x(0, depth), y(0, depth), 0)), edit::result);
            var result = EditCommit.apply(edit, null);
            assertEquals(geometry(route(depth)), geometry(result.links), "committed depth " + depth);
            for (int[] step : edit.path()) {
                int along = dx * (step[0] - 20) + dy * (step[1] - 20);
                if (along < -4 || along >= 4 && step[2] - step[0] == dx && step[3] - step[1] == dy)
                    assertTrue(edit.retained(step), "neighbor at " + along + " depth " + depth);
                if (along == 0)
                    assertFalse(edit.retained(step));
            }
        }
    }

    private List<String> geometry(List<int[]> links) {
        return links.stream().map(Arrays::toString).sorted().toList();
    }
}
