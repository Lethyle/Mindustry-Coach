/*
 * Verify camera priority, shared map accounting and cache eviction.
 *
 * Referenced by the integration suite.
 * Uses PreparedPlans, MiningLayout and WorldSnapshot.
 */
package mod.planning;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import mod.mining.MiningLayout;
import mod.world.WorldSnapshot;

class PreparedPlansTest extends mod.GameWorld {
    private final WorldSnapshot map = new WorldSnapshot(100, 100, 1, new byte[10000], 0, null);

    private PreparedPlans.Result result(String name) {
        var layout = new MiningLayout();
        layout.snapshot = map;
        return new PreparedPlans.Result(layout, new PlanCatalog.Query(name, Collections.emptySet()),
                PlanningChanges.version(), 1);
    }

    @Test
    void sharedMapCountsOnceAndVisiblePlansSurviveEviction() {
        var a = result("near");
        var b = result("far");
        Set<Object> counted = Collections.newSetFromMap(new IdentityHashMap<>());
        long first = a.bytes(counted);
        long next = b.bytes(counted);
        assertEquals(map.bytes.length, first - next);
        var cache = new PreparedPlans(first + next);
        cache.prioritize(Map.of("near", 1, "far", 3, "hover", 0));
        assertTrue(cache.put(List.of("near"), a));
        assertTrue(cache.put(List.of("far"), b));
        assertTrue(cache.put(List.of("hover"), result("hover")));
        assertFalse(cache.contains(List.of("far")));
        assertTrue(cache.contains(List.of("near")));
    }

    @Test
    void capacityIsMeasuredInBytesRatherThanNumberOfVeins() {
        var cache = new PreparedPlans(PreparedPlans.budget);
        for (int i = 0; i < 25; i++)
            assertTrue(cache.put(List.of(i), result("ore" + i)));
        assertTrue(cache.contains(List.of(0)));
        assertFalse(new PreparedPlans(1).put(List.of(0), result("large")));
    }

    @Test
    void oversizedResultDoesNotFlushTheCache() {
        var small = result("small");
        var cache = new PreparedPlans(small.bytes(Collections.newSetFromMap(new IdentityHashMap<>())));
        assertTrue(cache.put(List.of(1), small));
        var large = result("large");
        large.layout.snapshot = new WorldSnapshot(200, 200, 1, new byte[40000], 0, null);
        assertFalse(cache.put(List.of(2), large));
        assertTrue(cache.contains(List.of(1)));
    }

    @Test
    void zoomChangesWhichVeinsAreVisible() {
        var view = new PlanPreparation.View(50, 50, 20, 10);
        assertTrue(view.priority(68, 50) < view.priority(50, 68));
        assertTrue(view.priority(50, 68) < view.priority(50, 78));
        assertTrue(view.moved(50, 50, 40, 20));
        assertFalse(view.moved(51, 50, 20, 10));
        assertEquals(1, new PlanPreparation.View(50, 50, 40, 20).priority(50, 68));
    }

    @Test
    void transportKeyChargesOnlyUnsharedPartsOfQueuedLayout() {
        var q = new PlanCatalog.Query("near", Set.of());
        q.queued = result("queued").layout;
        var route = result("near").layout;
        var entry = new PreparedPlans.Result(route, q, 0, 1);
        Set<Object> counted = Collections.newSetFromMap(new IdentityHashMap<>());
        long size = entry.bytes(counted);
        assertEquals(map.bytes.length + 2 * MiningLayout.minimumBytes, size);
        assertEquals(0, q.queued.preparedBytes(counted));
        assertFalse(new PreparedPlans(size - 1).put(List.of(q.queued), entry));
    }

    @Test
    void admissionStopsAtCapacityButAllowsPromotion() {
        var a = result("near");
        var cache = new PreparedPlans(a.bytes(Collections.newSetFromMap(new IdentityHashMap<>())));
        cache.prioritize(Map.of("near", 1, "far", 3, "focus", 0));
        assertTrue(cache.put(List.of("a"), a));
        assertFalse(cache.affordable("far"));
        assertTrue(cache.affordable("focus"));
        cache.invalidate(List.of("a"));
        assertTrue(cache.affordable("far"));
    }

    @Test
    void oversizedRejectionSurvivesCameraButNotWorldChanges() {
        var cache = new PreparedPlans(1);
        assertFalse(cache.put(List.of("a"), result("near")));
        cache.prioritize(Map.of("near", 0));
        assertTrue(cache.rejected(List.of("a")));
        cache.inputsChanged();
        assertFalse(cache.rejected(List.of("a")));
    }

    @Test
    void identicalCatalogIsSharedButChangedPriorityIsPreserved() {
        var q = new PlanCatalog.Query("near", Set.of());
        var list = List.of(new PlanCatalog.Entry("near", "lead", 1, 2, 0, List.of(3)));
        q.found.add(new PlanCatalog.Entry("near", "lead", 1, 2, 0, List.of(3)));
        var a = new PreparedPlans.Result(new MiningLayout(), q, 0, 1, list);
        assertSame(list, a.found);
        q.found.set(0, new PlanCatalog.Entry("near", "lead", 1, 2, 1, List.of(3)));
        var b = new PreparedPlans.Result(new MiningLayout(), q, 0, 1, list);
        assertEquals(1, b.found.get(0).priority);
        assertEquals(0, a.found.get(0).priority);
    }
}
