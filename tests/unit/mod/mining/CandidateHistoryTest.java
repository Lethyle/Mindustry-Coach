/*
 * Verify search history survives later edits without keeping rejected plans alive.
 *
 * Referenced by the unit test suite.
 * Uses CandidateRanking and MiningLayout.
 */
package mod.mining;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class CandidateHistoryTest {
    @Test
    void exportsIncludeDiscardedPlansAndIgnoreLaterEdits() {
        var kept = new MiningLayout();
        var discarded = new MiningLayout();
        kept.drills.add(new int[] { 2, 3 });
        discarded.links.add(new int[] { 4, 5, 6, 7, 0, 0 });
        var choices = new ArrayList<>(Collections.singletonList(kept));
        CandidateRanking.select(choices, Arrays.asList(kept, discarded), false, new IdentityHashMap<>());
        kept.drills.get(0)[0] = 99;
        discarded.links.clear();
        var text = kept.candidateDetails();
        assertTrue(text.contains("Drills [2, 3]"));
        assertTrue(text.contains("Candidate 2"));
        assertTrue(text.contains("Final [4, 5, 6, 7, 0, 0]"));
        assertEquals(text, kept.candidateDetails());
    }
}
