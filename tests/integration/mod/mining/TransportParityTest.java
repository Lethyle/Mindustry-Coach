/*
 * Compare isolated gate decisions with the native block on the same grid.
 *
 * Referenced by the headless integration suite.
 * Uses FlowNetwork, OverflowGate and conveyor buildings.
 */
package mod.mining;

import arc.math.geom.Geometry;

import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;
import static org.junit.jupiter.api.Assertions.*;
import mindustry.content.Items;
import mindustry.world.blocks.distribution.OverflowGate.OverflowGateBuild;
import mod.mining.FlowNetwork.Spec;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.stream.*;

class TransportParityTest extends mod.GameWorld {
    static Stream<Arguments> gates() {
        return IntStream.range(0, 32).mapToObj(i -> Arguments.of(i % 4, (i & 4) != 0, (i & 8) != 0, (i & 16) != 0));
    }

    @ParameterizedTest
    @MethodSource("gates")
    void nativeGateAndReplayAgree(int dir, boolean inverted, boolean straight, boolean side) {
        var specs = new ArrayList<Spec>();
        specs.add(new Spec(inverted ? underflowGate : overflowGate, 12, 12, 0));
        for (int d : new int[] { dir + 2, dir, dir + 1 }) {
            if (d == dir && !straight || d == dir + 1 && !side)
                continue;
            specs.add(
                    new Spec(conveyor, 12 + Geometry.d4x(d % 4), 12 + Geometry.d4y(d % 4), d == dir + 2 ? dir : d % 4));
        }
        for (var s : specs)
            world.tile(s.x, s.y).setBlock(s.block, player.team(), s.rot);
        var gate = (OverflowGateBuild) world.build(12, 12);
        var source = world.build(specs.get(1).x, specs.get(1).y);
        var net = new FlowNetwork(content.items(), specs.toArray(Spec[]::new), 0);
        var model = (FlowNetwork.Gate) net.nodes[0];
        var nativeTarget = gate.getTileTarget(Items.copper, source, false);
        var simulated = model.getTileTarget(Items.copper, net.nodes[1], false);
        assertEquals(straight || side, nativeTarget != null);
        assertEquals(nativeTarget != null, simulated != null);
        if (nativeTarget != null) {
            assertEquals(nativeTarget.tileX(), simulated.tile.x);
            assertEquals(nativeTarget.tileY(), simulated.tile.y);
        }
    }

    @Test
    void cancellationStopsBeforeTick() {
        var net = new FlowNetwork(content.items(), new Spec[] { new Spec(conveyor, 1, 1, 0) }, 0);
        net.cancelled = () -> true;
        assertThrows(java.util.concurrent.CancellationException.class, () -> net.advance(600));
        assertEquals(0, net.tick);
    }

    @Test
    void crossingsKeepResourcesSeparate() {
        var net = new FlowNetwork(
                content.items(), new Spec[] { new Spec(junction, 10, 10, 0), new Spec(conveyor, 9, 10, 0),
                        new Spec(conveyor, 10, 9, 1), new Spec(conveyor, 11, 10, 0), new Spec(conveyor, 10, 11, 1) },
                0);
        var cross = net.nodes[0];
        assertTrue(cross.acceptItem(net.nodes[1], Items.copper));
        assertTrue(cross.acceptItem(net.nodes[2], Items.lead));
        cross.handleItem(net.nodes[1], Items.copper);
        cross.handleItem(net.nodes[2], Items.lead);
        net.advance(120);
        assertEquals(2, cross.count);
        assertSame(Items.copper, ((FlowNetwork.Belt) net.nodes[3]).item0);
        assertSame(Items.lead, ((FlowNetwork.Belt) net.nodes[4]).item0);
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 3, 7, 12, 30 })
    void fullLineConservesItemsAndDrains(int length) {
        Spec[] specs = new Spec[length + 1];
        for (int i = 0; i <= length; i++)
            specs[i] = new Spec(conveyor, i, 5, 0);
        specs[length].demand = true;
        var net = new FlowNetwork(content.items(), specs, 0);
        var entry = net.nodes[1];
        int accepted = 0;
        for (int tick = 0; tick < 600; tick++) {
            if (entry.acceptItem(net.nodes[0], Items.copper)) {
                entry.handleItem(net.nodes[0], Items.copper);
                accepted++;
            }
            net.advance(1);
            int inTransit = 0;
            for (var node : net.nodes)
                inTransit += ((FlowNetwork.Belt) node).len;
            assertEquals(accepted, net.received + inTransit);
        }
        assertTrue(accepted > 0);
        net.advance(1800);
        assertEquals(accepted, net.received);
    }
}
