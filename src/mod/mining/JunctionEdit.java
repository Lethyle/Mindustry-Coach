/*
 * Allow removal for an isolated straight channel with no crossing to preserve.
 *
 * Referenced by ConveyorEdit.
 * Uses ConveyorEdit, EditCommit, QueueTiles.
 */
package mod.mining;

import java.util.*;
import mindustry.Vars;
import mindustry.world.*;
import mod.planning.*;
import mod.planning.layout.*;
import mod.planning.layout.ProductionGraph.Link;
import static arc.math.geom.Point2.pack;
import static mod.mining.ConveyorEdit.*;

final class JunctionEdit {
    static boolean isolation(ConveyorEdit edit, Link link) {
        int p = key(link);
        if (link.kind != 2 || edit.fixed.contains(p) || edit.base.reserved.contains(p) || edit.base.forks.containsKey(p)
                || edit.edges.get(p) != link || !edit.edges.containsKey(next(link)))
            return false;
        Link before = edit.incoming.get(p);
        if (before == null || key(before) != p - (next(link) - p))
            return false;
        int side = link.x == link.tx ? 0 : 1;
        for (int d = side; d < 4; d += 2) {
            int neighbor = near(p, d);
            Link adjacent = edit.edges.get(neighbor);
            if (adjacent != null && next(adjacent) == p)
                return false;
            int opposite = near(p, (d + 2) & 3);
            if (edit.emitsInto(p, d) && (edit.edges.containsKey(opposite) || Vars.world.build(opposite) != null
                    || QueueTiles.contains(opposite)))
                return false;
        }
        return true;
    }

    static MiningLayout convert(ConveyorEdit edit) {
        if (!edit.current() || !isolation(edit, edit.origin) || QueueTiles.contains(key(edit.origin))
                || Vars.world.build(key(edit.origin)) != null
                || !Build.validPlace(edit.base.input.belt, Vars.player.team(), edit.origin.x, edit.origin.y, 0))
            return null;
        var copy = edit.base.copy();
        int p = key(edit.origin);
        for (int i = 0; i < copy.links.size(); i++) {
            int[] a = copy.links.get(i);
            if (pack(a[0], a[1]) != p)
                continue;
            int[] belt = a.clone();
            belt[5] = 0;
            copy.links.set(i, belt);
            var manual = new LinkedHashSet<>(edit.base.manual);
            manual.add(p);
            copy.manual = Collections.unmodifiableSet(manual);
            var graph = edit.base.graph().withLinkKind(edit.origin, 0);
            var group = edit.local ? graph.collection : graph.delivery;
            for (Link e : group)
                if (key(e) == p)
                    copy.replaceGraph(graph.withPickups(Collections.singletonList(e), copy.input));
            copy.handEdited = true;
            copy.strategy = "Rerouted";
            return EditCommit.rebuild(copy);
        }
        return null;
    }

}
