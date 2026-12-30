/*
 * Replay independent bridge policies on a constrained deposit.
 *
 * Referenced by the regression suite and benchmark.
 * Uses LayoutFixture and RouteQuality.
 */
package mod.planning.layout;

import java.util.zip.GZIPInputStream;
import java.io.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ReplayTest {
    static LayoutFixture open(String name) throws IOException {
        try (var data = new GZIPInputStream(ReplayTest.class.getResourceAsStream("/routing/" + name + ".bin.gz"))) {
            return LayoutFixture.read(data);
        }
    }

    @ParameterizedTest
    @CsvSource({ "with,75", "without,74" })
    void respectsCollectionBudget(String policy, int limit) throws IOException {
        var fixture = open("scrap-" + policy + "-bridges");
        var plan = fixture.replay(new LayoutTrace());
        assertEquals(5, fixture.total);
        assertEquals(5, plan.coverage);
        assertEquals(2, plan.placements.size());
        assertTrue(plan.links.size() <= limit, () -> "Links: " + plan.links.size());
        assertTrue(new RouteQuality(fixture.grid).assess(plan));
        assertTrue(plan.overload <= .00001f);
        var again = LayoutFixture.read(new ByteArrayInputStream(fixture.encode())).replay(null);
        assertTrue(LayoutTrace.same(again, plan.placements, plan.links), "Round trip changed geometry");
    }

    @ParameterizedTest
    @CsvSource({ "copper-first,31", "copper-second,31", "lead-first,27", "lead-second,27" })
    void keepsBothDepositsProductiveInEitherOrder(String name, int coverage) throws IOException {
        var fixture = open(name);
        var plan = fixture.replay(null);
        assertEquals(coverage, plan.coverage);
        assertEquals(1, plan.streams);
        assertFalse(plan.links.stream().anyMatch(link -> link[5] == 2), "Unexpected crossing");
        assertTrue(plan.overload <= .00001f);
        var again = open(name).replay(null);
        assertTrue(LayoutTrace.same(again, plan.placements, plan.links), "Repeated solve changed geometry");
    }
}
