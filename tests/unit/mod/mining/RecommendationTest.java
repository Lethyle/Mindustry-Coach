/*
 * Exercise recommendation selection independently of search order and live tiles.
 *
 * Referenced by the JUnit regression suite.
 * Uses CandidateRanking, MiningVariants and LayoutGrid.
 */
package mod.mining;

import java.util.*;
import mod.planning.layout.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecommendationTest {
    private static MiningLayout route(int y, int ore, int cost, float measured) {
        var m = new MiningLayout();
        m.vein = new OreVein();
        m.vein.oreType = 1;
        m.input = new LayoutGrid(0, 0, 20, 20, 2, 0);
        m.input.unitRate = .1f;
        m.input.beltRate = 5;
        m.input.score[y * 20 + 2] = ore;
        m.drills.add(new int[] { 2, y });
        m.input.destination[y * 20 + 15] = true;
        for (int x = 4; x < 15; x++)
            m.links.add(new int[] { x, y, x + 1, y, x == 14 ? 1 : 0, 0 });
        m.coverage = ore;
        m.measuredDelivery = measured;
        m.cost = cost;
        return m;
    }

    private static List<MiningLayout> select(MiningLayout... layouts) {
        var options = new ArrayList<>(Arrays.asList(layouts));
        CandidateRanking.select(options, true);
        return options;
    }

    @Test
    void coveragePrecedesCostAndDisplayLimit() {
        var options = new ArrayList<MiningLayout>();
        for (int y = 1; y <= MiningVariants.LIMIT + 1; y++)
            options.add(route(y, 3, 10, .3f));
        var best = route(13, 4, 50, .4f);
        options.add(best);
        CandidateRanking.select(options, true);
        assertEquals(List.of(best), options);
        assertTrue(best.candidateReport.contains("lower feasible coverage"));
        assertTrue(best.candidateDetails().contains("Candidate " + (MiningVariants.LIMIT + 2)));
    }

    @Test
    void capacityAndMeasurementMatter() {
        var good = route(9, 3, 20, .3f);
        var overloaded = route(6, 4, 19, .2f);
        overloaded.overload = .2f;
        assertEquals(List.of(good), select(overloaded, good));
        assertEquals(good, select(route(5, 3, 17, Float.NaN), good).get(0));
        assertEquals(good, select(route(6, 4, 19, 0), good).get(0));
    }

    @Test
    void onlyTheWinnerCanClaimToBeRecommended() {
        var original = route(4, 4, 24, .4f);
        var alternate = route(10, 4, 20, .4f);
        alternate.strategy = "Collection east";
        var redundant = route(10, 4, 25, .398f);
        assertEquals(List.of(alternate, original), select(original, alternate, redundant));
        assertEquals("Original layout", original.strategy);
        assertTrue(original.candidateReport.contains("dominated by 2"));
        assertTrue(original.candidateReport.contains("Collection east"));
    }

    @Test
    void tinyMeasurementNoiseDoesNotBuyAnExpensiveRoute() {
        var plain = route(6, 4, 20, .398f);
        var expensive = route(8, 4, 65, .4f);
        assertEquals(plain, select(expensive, plain).get(0));
        assertEquals(plain, select(plain, expensive).get(0));
    }

    @Test
    void geometryIsSymmetricAndIgnoresIncidentalDrillChanges() {
        var a = route(4, 4, 20, .4f);
        var b = route(4, 4, 20, .4f);
        for (int i = 1; i <= 9; i++) {
            a.drills.add(new int[] { 2 * i, 9 });
            b.drills.add(new int[] { 2 * i, 9 });
        }
        b.drills.add(new int[] { 3, 12 });
        Collections.reverse(b.links);
        assertTrue(MiningVariants.similar(a, b));
        assertTrue(MiningVariants.similar(b, a));
        assertFalse(MiningVariants.similar(a, route(9, 4, 20, .4f)));
    }

    @Test
    void preferUsefulExitsOverLongBypasses() {
        var direct = route(4, 4, 20, .4f);
        var shifted = route(11, 4, 24, .4f);
        var detour = route(5, 4, 24, .4f);
        for (var m : List.of(shifted, detour)) {
            int y = m.drills.get(0)[1];
            m.input.destination[15 + 20 * y] = false;
            m.input.destination[19 + 20 * y] = true;
            m.links.get(10)[4] = 0;
            for (int x = 15; x < 19; x++)
                m.links.add(new int[] { x, y, x + 1, y, x == 18 ? 1 : 0, 0 });
        }
        assertEquals(List.of(direct, shifted), select(detour, shifted, direct));
        assertTrue(direct.candidateReport.contains("detour versus 3"));
    }

    @Test
    void equalCoverageWithDifferentDrillCountsSurvivesWarmSearch() {
        var g = new LayoutGrid(0, 0, 20, 20, 2, 0);
        g.unitRate = .1f;
        g.beltRate = 5;
        for (int x = 1; x < 19; x++)
            for (int y = 1; y < 19; y++)
                g.free[x + y * 20] = true;
        int target = 206;
        g.target[target] = g.target[target + 1] = true;
        for (int p = target - 1; p <= target + 1; p++) {
            g.candidates.add(p);
            g.score[p] = p == target ? 2 : 1;
        }
        g.free[216] = false;
        g.destination[216] = true;
        var first = enumerate(g);
        assertEquals(first, enumerate(g));
        assertEquals(2, first.size());
        for (int i = 0; i < first.size(); i++) {
            var replay = new LayoutFixture(g.copyForSearch(), 2).replay(new LayoutTrace(), i);
            assertEquals(first.get(i),
                    Arrays.deepToString(replay.placements.toArray()) + Arrays.deepToString(replay.links.toArray()));
        }
        assertNull(new LayoutFixture(g.copyForSearch(), 2).replay(null, first.size()));
        var pinned = g.copyForSearch();
        pinned.retain(6, 10);
        assertEquals(1, enumerate(pinned).size());
    }

    private List<String> enumerate(LayoutGrid g) {
        var trials = new ArrayList<LayoutResult>();
        var search = new LayoutSearch(g);
        var first = search.solve(2, trials);
        trials.add(0, first);
        var result = new ArrayList<String>();
        for (var trial : trials) {
            assertEquals(2, trial.coverage);
            assertFalse(trial.links.isEmpty());
            result.add(Arrays.deepToString(trial.placements.toArray()) + Arrays.deepToString(trial.links.toArray()));
        }
        if (trials.size() > 1)
            assertNotEquals(first.placements.size(), trials.get(1).placements.size());
        return result;
    }

    @Test
    void matchingExitDoesNotMakeDifferentPickupsEquivalent() {
        var a = route(4, 4, 20, .4f);
        var b = route(4, 4, 20, .4f);
        assertTrue(CollectorRouting.sameInputs(a.graph(), b.graph()));
        b.drills.get(0)[1]--;
        assertFalse(CollectorRouting.sameInputs(a.graph(), b.network()));
    }
}
