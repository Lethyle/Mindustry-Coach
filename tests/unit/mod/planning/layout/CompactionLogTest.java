/*
 * Check reconstruction of accepted and rejected conveyor edits.
 *
 * Referenced by the unit test suite.
 * Uses CompactionLog and LayoutResult.
 */
package mod.planning.layout;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class CompactionLogTest {
    private static String export(CompactionLog log) {
        var text = new StringBuilder();
        log.appendTo(text);
        return text.toString();
    }

    @Test
    void rejectedChangesNeverBecomeTheNextStartingPoint() {
        var route = new LayoutResult();
        for (int i = 0; i < 4; i++)
            route.links.add(new int[] { i, 0, i + 1, 0, 0, 0 });
        var log = new CompactionLog(route);
        route.links.get(1)[1] = 9;
        log.record("slide", "blocked", false, route);
        route.links.get(1)[1] = 0;
        route.links.remove(2);
        log.record("shortcut", null, true, route);
        route.links.add(1, new int[] { 5, 6, 7, 8, 0, 1 });
        log.record("bridge", null, true, route);
        log.finish();
        route.links.get(0)[0] = 42;
        var lines = export(log).split("\\n");
        assertTrue(lines[1].contains("[1, 0, 2, 0, 0, 0]"));
        assertTrue(lines[2].contains("invalid: blocked"));
        assertTrue(lines[3].contains("[1, 9, 2, 0, 0, 0]"));
        assertEquals("[0, 0, 1, 0, 0, 0];[1, 0, 2, 0, 0, 0];[3, 0, 4, 0, 0, 0]", lines[5]);
        assertEquals("[0, 0, 1, 0, 0, 0];[5, 6, 7, 8, 0, 1];[1, 0, 2, 0, 0, 0];[3, 0, 4, 0, 0, 0]", lines[7]);
        assertEquals(export(log), export(log));
    }

    @Test
    void repeatedSmallChangesRetainOnlyTheEditedRange() {
        var r = new LayoutResult();
        for (int i = 0; i < 200; i++)
            r.links.add(new int[] { i, 0, i + 1, 0, 0, 0 });
        var log = new CompactionLog(r);
        int before = log.estimatedBytes();
        for (int i = 1; i <= 20; i++) {
            r.links.get(50)[1] = i;
            log.record("slide", null, true, r);
        }
        log.finish();
        assertTrue(log.estimatedBytes() - before < before);
        assertTrue(export(log).contains("[50, 20, 51, 0, 0, 0]"));
    }

    @Test
    void oversizedRecordsAreExplicitlyTruncated() {
        var r = new LayoutResult();
        var log = new CompactionLog(r);
        r.links.add(new int[65536]);
        log.record("oversized", null, true, r);
        log.finish();
        assertTrue(export(log).endsWith("Trace limit reached\n"));
    }
}
