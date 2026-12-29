/*
 * Restore the previous draft for an inverse belt, bridge or output gesture.
 *
 * Referenced by ConveyorEdit and MiningLayout.
 * Uses the prior draft and world revision to avoid reversing unrelated edits.
 */
package mod.mining;

import java.util.*;
import static arc.math.geom.Point2.pack;
import static mod.mining.ConveyorEdit.*;

final class ReverseDrag {
    private final MiningLayout before;
    private final long revision;
    private final int from, to, kind;
    private final boolean output, vertical;

    private ReverseDrag(ConveyorEdit edit, int target) {
        // A single detached snapshot bounds undo state without retaining a chain of
        // gestures.
        before = edit.base.copy();
        before.cost = edit.base.cost;
        revision = mod.HeatmapGenerator.changeVersion();
        kind = edit.origin.kind;
        from = key(edit.grab());
        to = target;
        output = edit.output();
        vertical = edit.origin.x == edit.origin.tx;
    }

    private static boolean eligible(ConveyorEdit edit) {
        return edit.slide && !edit.restricted && !edit.branch && !edit.endpoint && edit.target().building == null
                && (edit.origin.kind == 0 || edit.bridge()) && edit.base == edit.draft;
    }

    static void remember(ConveyorEdit edit, MiningLayout result) {
        if (result == null || !eligible(edit))
            return;
        var dest = edit.target();
        if (edit.bridge()) {
            result.reverseDrag = new ReverseDrag(edit, pack(dest.x, dest.y));
            return;
        }
        int x = edit.output() || edit.origin.x == edit.origin.tx ? dest.x : edit.grab().x;
        int y = edit.output() || edit.origin.y == edit.origin.ty ? dest.y : edit.grab().y;
        int target = pack(x, y);
        if (target == key(edit.grab()))
            return;
        // A blocked slide may stop short or split around an obstacle.
        // Never attach a reverse gesture to an unrelated belt at the cursor.
        if (edit.output() ? result.graph().collectionEnds().stream().anyMatch(e -> key(e) == target)
                : edit.path().stream().anyMatch(a -> pack(a[0], a[1]) == target && a[5] == 0
                        && (a[0] == a[2]) == (edit.origin.x == edit.origin.tx)))
            result.reverseDrag = new ReverseDrag(edit, target);
    }

    MiningLayout preview(ConveyorEdit edit, int cursor) {
        if (!eligible(edit) || from != cursor || to != key(edit.grab()) || output != edit.output()
                || kind != edit.origin.kind
                || !output && !edit.bridge() && vertical != (edit.origin.x == edit.origin.tx)
                || revision != mod.HeatmapGenerator.changeVersion())
            return null;

        var changes = new ArrayList<int[]>();
        var removed = new LinkedHashSet<>(edit.edges.values());
        var graph = before.graph();
        for (var group : Arrays.asList(graph.collection, graph.delivery))
            for (var link : group) {
                var old = edit.edges.get(key(link));
                if (old != null && next(old) == next(link) && old.kind == link.kind)
                    removed.remove(old);
                else
                    changes.add(new int[] { link.x, link.y, link.tx, link.ty, 0, link.kind });
            }
        if (changes.isEmpty()) {
            if (!output)
                return null;
            // Pure boundary moves have no changed arrows. Show the restored outlet.
            var e = edit.edges.get(from);
            if (e == null)
                return null;
            changes.add(new int[] { e.x, e.y, e.tx, e.ty, 0, e.kind });
        }
        edit.reverseRemoved = removed;
        edit.path = Collections.unmodifiableList(changes);
        var restored = before.copy();
        restored.cost = before.cost;
        return restored;
    }
}
