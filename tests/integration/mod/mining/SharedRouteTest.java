/*
 * Exercise installed and pending routes to a common core.
 *
 * Referenced by the headless integration suite.
 * Uses isolated Mindustry tiles and native build plans.
 */
package mod.mining;

import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import arc.math.geom.Point2;
import mindustry.entities.units.BuildPlan;
import mod.planning.QueueTiles;
import mod.planning.layout.*;

class SharedRouteTest extends mod.GameWorld {
    @BeforeEach
    void core() {
        player.team().data().buildings.clear();
        world.tile(24, 12).setBlock(coreShard, player.team());
        index(24);
    }

    private void index(int x) {
        var b = world.build(x, 12);
        var buildings = player.team().data().buildings;
        if (!buildings.contains(b))
            buildings.add(b);
    }

    @AfterEach
    void clear() {
        player.unit().plans().clear();
        QueueTiles.refresh();
        player.team().data().buildings.clear();
    }

    private void line(int built) {
        for (int x = 12; x < 23; x++) {
            if (x < 12 + built) {
                world.tile(x, 12).setBlock(conveyor, player.team(), 0);
                index(x);
            } else
                player.unit().plans().add(new BuildPlan(x, 12, 0, conveyor));
        }
        QueueTiles.refresh();
    }

    private MiningLayout layout() {
        var m = new MiningLayout();
        m.input = new LayoutGrid(0, 0, 40, 40, 2, 0);
        var g = m.input;
        g.belt = conveyor;
        g.beltRate = 5;
        g.unitRate = .1f;
        g.score[6 + 12 * 40] = 4;
        m.coverage = 4;
        m.drill = (mindustry.world.blocks.production.Drill) mechanicalDrill;
        m.vein = new OreVein();
        m.vein.oreType = 5;
        m.drills.add(new int[] { 6, 12 });
        for (int x = 8; x < 12; x++) {
            g.free[x + 12 * 40] = true;
            m.links.add(new int[] { x, 12, x + 1, 12, 0, 0 });
        }
        var net = new TransportNetwork();
        var entry = world.build(12, 12);
        if (entry != null)
            g.residual[12 + 12 * 40] = net.spare(entry);
        net.captureHandoffs(g, mindustry.content.Items.scrap);
        m.handoffs = SharedRoute.exits(m);
        m.plan = new mod.planning.BuildPlan(MiningPlanAdapter.steps(m, conveyor));
        return m;
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 5, 11 })
    void nearbyHandoffCanReachADistantCore(int built) {
        line(built);
        int w = world.width();
        boolean[] cores = new boolean[w * world.height()];
        cores[12 * w + 24] = cores[12 * w + 1] = true;
        var field = new DestinationField(w, cores, new byte[cores.length]);
        var tiles = java.util.List.of(12 * w + 7);
        var bounds = field.window(tiles);
        assertEquals(7, bounds[2]);
        var access = field.access(tiles);
        new TransportNetwork().includeAccess(bounds, access);
        assertEquals(13, bounds[2]);
        // A newly connected line outside the grid but inside the same radius
        // changes the search, even if the previous recommendation missed it.
        var context = new RouteContext(new LayoutGrid(0, 9, 9, 6, 2, 0), player.team(), w, access);
        assertTrue(context.dependsOn(10, 10));
        assertFalse(context.dependsOn(10, 6));
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 5, 11 })
    void deliversThroughCompatibleRoute(int built) {
        line(built);
        var m = layout();
        assertEquals(1, m.handoffs.size());
        assertEquals(11 - built, m.pendingTransport());
        assertSame(world.build(24, 12), m.receiver(12, 12));
        assertEquals(5, m.plan.steps.size());
        mindustry.core.Version.init();
        var network = FlowCapture.capture(m);
        assertNotNull(network, mindustry.core.Version.buildString());
        network.measure(m.graph(), ((mindustry.world.blocks.distribution.Conveyor) conveyor).speed);
        assertEquals(.4f, network.delivered, .015f);
        assertEquals(0, network.report.violations);
    }

    private LayoutGrid brokenLine(mindustry.type.Item item, int ore) {
        for (int x = 12; x < 23; x++) {
            if (x >= 15 && x < 18)
                continue;
            world.tile(x, 12).setBlock(conveyor, player.team(), 0);
            index(x);
        }
        world.tile(12, 13).setBlock(mechanicalDrill, player.team());
        var drill = (mindustry.world.blocks.production.Drill.DrillBuild) world.build(12, 13);
        drill.dominantItem = item;
        drill.dominantItems = ore;
        player.team().data().buildings.add(drill);
        QueueTiles.refresh();
        var g = new LayoutGrid(0, 0, 40, 40, 2, 0);
        g.belt = conveyor;
        for (int x = 15; x < 18; x++) {
            world.tile(x, 12).setFloor(stone.asFloor());
            g.free[x + 12 * 40] = true;
        }
        var net = new TransportNetwork();
        ItemRoutes.capture(g, player.team(), net, mindustry.content.Items.scrap);
        net.captureHandoffs(g, mindustry.content.Items.scrap);
        return g;
    }

    @Test
    void repairReservesExistingProductionAndRequiresEveryMissingStep() {
        var g = brokenLine(mindustry.content.Items.scrap, 4);
        int start = 12 + 12 * 40;
        assertTrue(g.residual[start] > 0 && g.residual[start] < g.beltRate, "Spare " + g.residual[start]);
        assertEquals(2, new TransportNetwork().repairPadding(new LayoutGrid(0, 0, 14, 30, 2, 0)));
        var m = layout();
        m.input = g;
        g.unitRate = .1f;
        int anchor = 6 + 12 * g.width;
        g.score[anchor] = 4;
        g.candidates.add(anchor);
        for (int cell : g.cells)
            g.free[anchor + cell] = g.target[anchor + cell] = true;
        for (int x = 8; x < 12; x++)
            g.free[x + 12 * g.width] = true;
        var result = new LayoutSearch(g).solve(4);
        assertEquals(4, result.coverage);
        assertEquals(7, result.links.size());
        m.links.clear();
        m.links.addAll(result.links);
        m.plan = new mod.planning.BuildPlan(MiningPlanAdapter.steps(m, conveyor));
        m.handoffs = SharedRoute.exits(m);
        assertNotNull(m.handoffs.get(Point2.pack(12, 12)));
        assertEquals(0, m.pendingTransport());
        mindustry.core.Version.init();
        var flow = FlowCapture.capture(m);
        assertNotNull(flow);
        flow.measure(m.graph(), ((mindustry.world.blocks.distribution.Conveyor) conveyor).speed);
        assertEquals(.4f, flow.delivered, .015f);
        assertEquals(0, flow.report.violations);
        m.links.removeIf(a -> a[0] == 16);
        assertFalse(SharedRoute.exits(m).containsKey(Point2.pack(12, 12)));
    }

    @Test
    void incompatibleDrillCannotShareRepairedBelt() {
        assertEquals(0, brokenLine(mindustry.content.Items.copper, 4).residual[12 + 12 * 40]);
    }

    @Test
    void saturatedSourceCannotShareRepairedBelt() {
        assertEquals(0, brokenLine(mindustry.content.Items.scrap, 100).residual[12 + 12 * 40]);
    }

    @Test
    void cancelledTileBreaksRoute() {
        line(5);
        var before = layout();
        player.unit().plans().removeFirst();
        QueueTiles.refresh();
        assertEquals(-1, before.pendingTransport());
        assertTrue(layout().handoffs.isEmpty());
    }

    @Test
    void rotatedQueueIsNotAConnection() {
        line(4);
        player.unit().plans().first().rotation = 1;
        QueueTiles.refresh();
        assertTrue(layout().handoffs.isEmpty());
    }

    @Test
    void demolitionBreaksInstalledRoute() {
        line(11);
        var before = layout();
        player.unit().plans().add(new BuildPlan(18, 12));
        QueueTiles.refresh();
        assertEquals(-1, before.pendingTransport());
        assertTrue(layout().handoffs.isEmpty());
    }

    @Test
    void saturatedRouteAcceptsNothing() {
        var gate = new SharedRoute.Gate(0);
        assertFalse(gate.accepts(1));
        assertFalse(gate.accepts(600));
    }

    @Test
    void sharedCapacityCannotBeSpentTwice() {
        var gate = new SharedRoute.Gate(2.5f);
        int accepted = 0;
        for (int tick = 1; tick <= 600; tick++)
            for (int i = 0; i < 2; i++)
                if (gate.accepts(tick)) {
                    gate.take(tick);
                    accepted++;
                }
        assertEquals(25, accepted);
    }
}
