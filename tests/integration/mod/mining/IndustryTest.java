/*
 * Check private inventories against a live factory recipe.
 *
 * Referenced by the headless integration suite.
 * Uses Industry and the graphite press.
 */
package mod.mining;

import static mindustry.Vars.*;
import static mindustry.content.Items.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import mindustry.world.blocks.production.GenericCrafter;

class IndustryTest extends mod.GameWorld {
    @ParameterizedTest
    @EnumSource(FlowForecast.Mode.class)
    void pressConsumesOnlyItsPrivateStock(FlowForecast.Mode mode) {
        var press = (GenericCrafter) mindustry.content.Blocks.graphitePress;
        world.tile(10, 10).setBlock(press, player.team());
        var live = world.build(10, 10);
        live.items.add(coal, 2);
        var industry = new Industry(java.util.List.of(live), coal, mode);
        var process = industry.processes[0];
        assertTrue(process.accepts(coal));
        assertFalse(process.accepts(copper));
        for (int tick = 1; tick <= press.craftTime * 2; tick++)
            industry.advance(tick);
        assertEquals(1, process.stock(graphite));
        assertEquals(0, process.stock(coal));
        assertEquals(2, live.items.get(coal));
        assertEquals(0, live.items.get(graphite));
    }
}
