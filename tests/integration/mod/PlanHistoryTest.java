/*
 * Verify editor boundaries against a disposable game world.
 *
 * Referenced by the headless integration suite.
 * Uses PlanHistory and HistoryLayout.
 */
package mod;

import static mod.HeatmapGenerator.*;
import static mod.mining.HistoryLayout.at;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.*;
import mod.mining.MiningLayout;

class PlanHistoryTest extends GameWorld {
    @BeforeEach
    void start() {
        clearEdits();
        publishRestored(at(0));
    }

    @AfterEach
    void clear() {
        clearEdits();
        publishRestored(new MiningLayout());
    }

    void edit(MiningLayout next) {
        var q = catalog.query();
        q.draft = layout;
        PlanHistory.publishEdit(q, next);
    }

    @Test
    void latePreparationCannotReplaceTheSelectedAlternative() {
        reset();
        var first = at(0);
        var second = at(1);
        var options = java.util.List.of(first, second);
        first.options = second.options = options;
        prepared(catalog.query(), first);
        variant(1);
        assertSame(second, layout);
        prepared(catalog.query(), at(2));
        assertSame(second, layout);
        assertSame(options, layout.options);
        assertFalse(awaitingPlan());
    }

    @Test
    void newEditAfterUndoDiscardsRedo() {
        var first = layout;
        var second = at(1);
        edit(second);
        assertTrue(PlanHistory.history(false));
        assertSame(first, layout);
        assertTrue(PlanHistory.history(true));
        assertSame(second, layout);
        assertTrue(PlanHistory.history(false));
        edit(at(2));
        assertFalse(PlanHistory.history(true));
    }

    @Test
    void retainsLastFiftyEdits() {
        for (int i = 1; i <= 55; i++)
            edit(at(i));
        for (int i = 54; i >= 5; i--) {
            assertTrue(PlanHistory.history(false));
            assertTrue(layout.sameLayout(at(i)));
        }
        assertFalse(PlanHistory.history(false));
    }

    @Test
    void rebuildingRecommendationRecoversAlternatives() {
        var initial = layout;
        initial.options = java.util.List.of(initial, at(2));
        edit(at(1));
        assertTrue(canReset());
        edit(at(0));
        assertSame(initial, layout);
        assertEquals(2, layout.options.size());
        assertFalse(canReset());
    }

    @Test
    void consecutiveReplansUndoTogetherAndStayRestored() {
        var old = mindustry.Vars.ui;
        try {
            mindustry.Vars.ui = new mindustry.core.UI() {
                @Override
                public void showInfoToast(String text, float duration) {
                }
            };
            var original = layout;
            var manual = at(1);
            edit(manual);
            assertTrue(PlanHistory.reconsider(layout, at(2), catalog.query()));
            assertTrue(PlanHistory.reconsider(layout, at(3), catalog.query()));
            assertTrue(PlanHistory.history(false));
            assertSame(manual, layout);
            assertTrue(PlanHistory.reconsider(layout, at(4), catalog.query()));
            assertSame(manual, layout);
            assertTrue(PlanHistory.history(false));
            assertSame(original, layout);
        } finally {
            mindustry.Vars.ui = old;
        }
    }
}
