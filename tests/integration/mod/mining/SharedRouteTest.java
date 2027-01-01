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
