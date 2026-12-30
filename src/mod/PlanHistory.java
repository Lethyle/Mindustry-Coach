/*
 * Keep undo, redo and automatic reconsideration boundaries together.
 *
 * Referenced by HeatmapGenerator.
 * Uses MiningLayout, HeatmapGenerator.
 */
package mod;

import java.util.*;
import mod.mining.*;
import static mod.HeatmapGenerator.*;

final class PlanHistory {
    private static final int historyLimit = 50;

    private static final class Checkpoint {
        final MiningLayout plan;
        final boolean automatic;

        Checkpoint(MiningLayout plan, boolean automatic) {
            this.plan = plan;
            this.automatic = automatic;
        }
    }

    private static final Deque<Checkpoint> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private static MiningLayout edited, original;

    static boolean canReset() {
        return original != null && edited == layout && original != layout && !awaitingPlan();
    }

    static boolean resetPlan() {
        if (!canReset())
            return false;
        var target = original.restoreOn(layout);
        if (target == null)
            return false;
        original = target;
        return applyEdit(layout, target);
    }

    // Repeated searches during a demolition share a single undo boundary.
    private static MiningLayout automatic, restoredChoice;

    static void clearEdits() {
        undo.clear();
        redo.clear();
        automatic = restoredChoice = original = edited = null;
    }

    static void publishEdit(mod.planning.PlanCatalog.Query q, MiningLayout next) {
        if (q.draft != null) {
            if (edited != q.draft)
                clearEdits();
            if (original == null)
                original = q.draft;
            if (next != original && original.sameLayout(next) && new mod.planning.PlanProgress().fits(original.plan))
                next = original;
            undo.addLast(new Checkpoint(q.draft, false));
            if (undo.size() > historyLimit) {
                int manual = 0;
                for (var entry : undo)
                    if (!entry.automatic)
                        manual++;
                while (manual > historyLimit || undo.size() > 2 * historyLimit + 1)
                    if (!undo.removeFirst().automatic)
                        manual--;
            }
            redo.clear();
            automatic = restoredChoice = null;
            edited = next;
            catalog.delivery = next.destination;
            catalog.exports = next.connectedCount();
        } else
            clearEdits();
        catalog.draft = null;
        catalog.publish(q);
        publish(next);
    }

    static boolean reconsider(MiningLayout prior, MiningLayout next, mod.planning.PlanCatalog.Query query) {
        if (prior == null || prior != layout || prior != edited || prior == original || query.draft != null
                || next.plan == null || next.plan.steps.isEmpty() || prior.key() == null
                || !prior.key().equals(next.key()) || prior.transport != next.transport
                || prior.deliveryOnly != next.deliveryOnly)
            return false;
        boolean repeat = prior == automatic;
        var checkpoint = repeat ? undo.getLast().plan : prior;
        var restored = checkpoint.restoreOn(next);
        if (restored != null && prior == restoredChoice) {
            catalog.publish(query);
            restoredChoice = edited = restored;
            publish(restored);
            return true;
        }
        restoredChoice = null;
        if (repeat)
            undo.removeLast();
        undo.addLast(new Checkpoint(restored == null ? checkpoint : restored, true));
        redo.clear();
        automatic = edited = next;
        catalog.publish(query);
        publish(next);
        if (!repeat && restored != null)
            mod.ui.PlannerNotice.show("Plan updated. Ctrl+Z to restore your layout.", 4f);
        return true;
    }

    static boolean history(boolean forward) {
        var from = forward ? redo : undo;
        if (awaitingPlan() || edited != layout || from.isEmpty())
            return false;
        var target = from.peekLast().plan.restoreOn(layout);
        if (target == null) {
            mod.ui.PlannerNotice.show("That layout no longer fits.", 3f);
            return false;
        }
        var entry = from.removeLast();
        (forward ? undo : redo).addLast(new Checkpoint(layout, entry.automatic));
        var previous = entry.plan;
        if (previous == original)
            original = target;
        if (previous == automatic)
            automatic = target;
        restoredChoice = !forward && entry.automatic ? target : null;
        edited = target;
        catalog.delivery = edited.destination;
        catalog.exports = edited.connectedCount();
        publishRestored(edited);
        return true;
    }
}
