/*
 * Exercise construction and remote route invalidation with native build orders.
 *
 * Referenced by the integration suite.
 * Uses QueueTiles, PlanningChanges and RouteContext.
 */
package mod.planning;

import java.util.*;
import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.*;
import mod.planning.layout.*;

class PlanningChangesTest extends mod.GameWorld {
    private final LayoutGrid grid = new LayoutGrid(3, 3, 10, 10, 2, 0);

    @BeforeEach
    @AfterEach
    void resetChanges() {
        QueueTiles.reset();
        player.unit().plans().clear();
        player.team().data().buildings.clear();
    }

    private RouteContext capture() {
        var context = new RouteContext(grid, player.team(), world.width());
        grid.context = context;
        return context;
    }

    private void build(int x, int y, int rotation) {
        var tile = world.tile(x, y);
        QueueTiles.mark(tile);
        tile.setBlock(conveyor, player.team(), rotation);
        QueueTiles.mark(tile);
        if (!player.team().data().buildings.contains(tile.build))
            player.team().data().buildings.add(tile.build);
    }

    private mindustry.entities.units.BuildPlan order(int x) {
        var request = new mindustry.entities.units.BuildPlan(x, 8, 0, conveyor);
        player.unit().plans().add(request);
        QueueTiles.refresh();
        return request;
    }

    @Test
    void completingSeveralReservedBeltsKeepsTheSearchAndTheRoute() {
        for (int x = 7; x < 11; x++)
            order(x);
        var watch = capture().watch(new BitSet(), false, new BitSet());
        long start = PlanningChanges.version();
        for (int x = 7; x < 11; x++) {
            build(x, 8, 0);
            player.unit().plans().removeFirst();
            assertTrue(QueueTiles.refresh());
            assertEquals(start, PlanningChanges.version());
            assertTrue(watch.getAsBoolean());
        }
    }

    @Test
    void orderChangesAndCancellationInvalidateButReorderingDoesNot() {
        var first = order(6);
        order(7);
        long start = PlanningChanges.version();
        var orders = player.unit().plans();
        orders.add(orders.removeFirst());
        QueueTiles.refresh();
        assertEquals(start, PlanningChanges.version());
        first.rotation = 1;
        QueueTiles.refresh();
        assertFalse(PlanningChanges.valid(start, grid));
        start = PlanningChanges.version();
        orders.clear();
        QueueTiles.refresh();
        assertFalse(PlanningChanges.valid(start, grid));
    }

    @Test
    void wrongDirectionCannotPassAsCompleted() {
        order(7);
        var watch = capture().watch(new BitSet(), false, new BitSet());
        long start = PlanningChanges.version();
        build(7, 8, 1);
        player.unit().plans().clear();
        QueueTiles.refresh();
        assertFalse(PlanningChanges.valid(start, grid));
        assertFalse(watch.getAsBoolean());
    }

    @Test
    void remoteInputStillMattersButADisconnectedBeltDoesNot() {
        for (int x = 9; x <= 26; x++)
            build(x, 8, 2);
        QueueTiles.refresh();
        var watch = capture().watch(new BitSet(), false, new BitSet());
        long start = PlanningChanges.version();
        build(29, 30, 1);
        QueueTiles.refresh();
        assertTrue(PlanningChanges.valid(start, grid));
        assertTrue(watch.getAsBoolean());
        world.build(26, 8).rotation = 1;
        QueueTiles.mark(world.tile(26, 8));
        QueueTiles.refresh();
        assertFalse(PlanningChanges.valid(start, grid));
        assertFalse(watch.getAsBoolean());
    }

    @Test
    void manualExtensionsWatchAdjacentBuildingsOutsideTheOriginalGrid() {
        var route = new BitSet();
        route.set(22 + 8 * world.width());
        var watch = capture().watch(route, true, new BitSet());
        var wall = world.tile(22, 9);
        wall.setBlock(copperWall, player.team(), 0);
        if (!player.team().data().buildings.contains(wall.build))
            player.team().data().buildings.add(wall.build);
        assertTrue(watch.getAsBoolean());
        var tile = world.tile(27, 8);
        tile.setBlock(scatter, player.team(), 0);
        if (!player.team().data().buildings.contains(tile.build))
            player.team().data().buildings.add(tile.build);
        assertTrue(watch.getAsBoolean());
        var existing = capture().watch(route, true, new BitSet());
        route.set(26 + 8 * world.width());
        assertTrue(existing.getAsBoolean());
        assertFalse(watch.getAsBoolean());
    }

    @Test
    void globalChangesInvalidateEvenAcrossEmptyHistory() {
        long version = PlanningChanges.version();
        PlanningChanges.reset();
        assertFalse(PlanningChanges.valid(version, grid));
    }
}
