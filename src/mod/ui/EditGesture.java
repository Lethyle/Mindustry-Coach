/*
 * Keep the original pointer press and drag axis stable while switching edit modes.
 *
 * Referenced by GameGUI.
 * Uses ConveyorEdit, Delivery, PlacementRenderer.
 */
package mod.ui;

import arc.Core;
import arc.math.Mathf;
import arc.scene.ui.layout.Scl;

final class EditGesture {
    interface Destination {
        mod.planning.Delivery at(int x, int y, boolean snap);
    }

    private final PlacementRenderer renderer;
    private final Destination destination;
    private final Runnable cancel;
    mod.mining.ConveyorEdit pressedEdit;
    boolean wheelDirection, draggingBelt;
    int pointerX, pointerY;
    private int axis, downX, downY;

    EditGesture(PlacementRenderer renderer, Destination destination, Runnable cancel) {
        this.renderer = renderer;
        this.destination = destination;
        this.cancel = cancel;
    }

    void press(int x, int y) {
        pressedEdit = renderer.gesture;
        axis = 0;
        downX = x;
        downY = y;
    }

    void reset() {
        pressedEdit = null;
        axis = 0;
        wheelDirection = draggingBelt = false;
    }

    void preview(int x, int y, int rotation) {
        pointerX = x;
        pointerY = y;
        if (!draggingBelt && Mathf.len(x - downX, y - downY) < Scl.scl(5))
            return;
        draggingBelt = true;
        var edit = renderer.gesture;
        var dest = Core.scene.hasMouse(x, y) ? null : destination.at(x, y, edit.endpoint || edit.branch);
        if (!edit.endpoint && !edit.branch && !edit.output() && pressedEdit != null) {
            var start = pressedEdit.origin;
            var corner = pressedEdit.corner();
            int dx = Math.abs(x - downX), dy = Math.abs(y - downY);
            // Only returning to the pressed corner unlocks the axis. Modifier changes
            // rebuild from that same press, even if the pointer has stopped moving.
            if (dest != null && dest.x == start.x && dest.y == start.y)
                axis = 0;
            else if (axis == 0 && Math.max(dx, dy) >= Scl.scl(5) && (dx != dy || dx > Scl.scl(12)))
                axis = dx >= dy ? 1 : 2;
            // Read modifiers on every preview so a stationary drag can switch modes.
            boolean waypoint = Core.input.alt(), strict = !waypoint && Core.input.shift();
            if (!waypoint && corner != null && axis == 0) {
                renderer.gesture = pressedEdit;
                return;
            }
            var link = !waypoint && corner != null && (start.x == start.tx) != (axis == 1) ? corner : start;
            if (edit != pressedEdit && edit.origin == link && edit.slide == !waypoint && edit.restricted == strict
                    && java.util.Objects.equals(dest, edit.target()))
                return;
            // Keep the last drawn candidate immutable until another frame replaces it.
            if (edit == pressedEdit || edit == renderer.displayed || edit.origin != link || edit.slide != !waypoint
                    || edit.restricted != strict) {
                edit = mod.mining.ConveyorEdit.begin(pressedEdit.base, link.x, link.y, false);
                if (edit == null) {
                    cancel.run();
                    return;
                }
                edit.grabFrom(pressedEdit);
                renderer.gesture = edit;
            }
            edit.slide = !waypoint;
            edit.restricted = strict;
        }
        if (dest != null && dest.building == null && (edit.endpoint || edit.branch)) {
            int dx = dest.x - edit.origin.x, dy = dest.y - edit.origin.y;
            int preferred = wheelDirection ? rotation
                    : Math.abs(dx) >= Math.abs(dy) ? (dx < 0 ? 2 : 0) : (dy < 0 ? 3 : 1);
            for (int i = 0; i < 4; i++)
                if (edit.preview(new mod.planning.Delivery(null, dest.x, dest.y, (preferred + i) % 4)))
                    return;
        }
        edit.preview(dest);
    }

}
