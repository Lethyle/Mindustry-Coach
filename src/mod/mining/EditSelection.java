/*
 * Resolve the pressed belt, its corner and the arms highlighted during a gesture.
 *
 * Referenced by ConveyorEdit.
 * Uses ConveyorEdit, JunctionEdit, QueueTiles.
 */
package mod.mining;

import java.util.*;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.world.*;
import mod.planning.*;
import mod.planning.layout.*;
import mod.planning.layout.ProductionGraph.Link;
import static arc.math.geom.Point2.pack;
import static mod.mining.ConveyorEdit.*;

final class EditSelection {
    static ConveyorEdit begin(MiningLayout layout, int x, int y, boolean branch) {
        if (layout.describe == null || !layout.editable())
            return null;
        int pos = pack(x, y);
        // A queued or built handoff fixes the first tile and its output face.
        if (!branch && layout.reserved.contains(pos))
            for (var output : layout.graph().outputs) {
                var exit = output.exit;
                if (key(exit) == pos)
                    return new ConveyorEdit(layout, exit, false, true, null, Collections.emptyList());
            }
        if (QueueTiles.contains(pos) || Vars.world.build(x, y) != null)
            return null;
        for (var step : layout.plan.steps)
            if (step.x == x && step.y == y
                    && (step.block == layout.input.belt
                            || !branch && (step.block == Blocks.itemBridge || step.block == Blocks.junction)
                            || layout.devices.containsKey(pack(x, y)))
                    && step.output != null) {
                for (var group : Arrays.asList(layout.graph().delivery, layout.graph().collection))
                    for (Link e : group)
                        if (e.x == x && e.y == y
                                && (e.kind == 0 || !branch && (e.kind == 1 || e.kind == 2 || e.kind == 3)
                                        || layout.devices.containsKey(key(e)))) {
                            var edit = new ConveyorEdit(layout, e, branch, step.output.terminal, null,
                                    Collections.emptyList());
                            return e.kind == 2 && !JunctionEdit.isolation(edit, e) ? null : edit;
                        }
            }
        return null;
    }

    static Link corner(ConveyorEdit edit) {
        var before = edit.incoming.get(key(edit.origin));
        if (edit.branch || edit.endpoint || edit.output() || edit.fixed.contains(key(edit.origin)) || before == null
                || edit.fixed.contains(key(before)) || before.kind != 0
                || (before.x == before.tx) == (edit.origin.x == edit.origin.tx))
            return null;
        return before;
    }

    static List<Link> highlight(ConveyorEdit edit) {
        Link start = edit.grab();
        int center = key(start);
        if (edit.movingDevice())
            return Collections.singletonList(start);
        if (start.kind != 0 && !JunctionEdit.isolation(edit, start) || edit.base.devices.containsKey(center))
            return Collections.singletonList(start);
        // At a merge, the highlight includes every inlet even though the route stays
        // anchored.
        var run = new LinkedHashSet<Link>();
        run.add(start);
        boolean dragging = edit.sliding() && edit.target != null && !edit.path.isEmpty() && !edit.unchanged();
        for (int d = 0; d < 4; d++) {
            var end = highlightArm(edit, run, start, d);
            if (dragging && end != start && !edit.fixed.contains(center)
                    && (d % 2 == 1) == (edit.origin.x == edit.origin.tx)) {
                highlightArm(edit, run, end, (d + 1) % 4);
                highlightArm(edit, run, end, (d + 3) % 4);
            }
        }
        return new ArrayList<>(run);
    }

    private static Link highlightArm(ConveyorEdit edit, Set<Link> run, Link start, int direction) {
        Link end = start;
        boolean downstream = next(start) == near(key(start), direction);
        while (true) {
            int p = near(key(end), direction);
            Link e = edit.edges.get(p);
            if (e == null || edit.fixed.contains(p) || (downstream ? next(end) != p : next(e) != key(end))
                    || !run.add(e))
                return end;
            end = e;
        }
    }

}
