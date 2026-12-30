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
    private int inletSide = -1, inletX, inletY;

    EditGesture(PlacementRenderer renderer, Destination destination, Runnable cancel) {
        this.renderer = renderer;
        this.destination = destination;
        this.cancel = cancel;
    }

    void press(int x, int y) {
        inletSide = -1;
        pressedEdit = renderer.gesture;
        axis = 0;
        downX = x;
        downY = y;
    }

    // The shield owns scene hit tests while world targeting continues in screen
    // coordinates.
    private final arc.scene.ui.layout.Table shield = new arc.scene.ui.layout.Table();

    void release() {
        shield.remove();
    }

    void reset() {
        release();
        pressedEdit = null;
        axis = 0;
        wheelDirection = draggingBelt = false;
    }

    void preview(int x, int y, int rotation) {
        pointerX = x;
        pointerY = y;
        if (!draggingBelt && Mathf.len(x - downX, y - downY) < Scl.scl(5))
            return;
        if (!draggingBelt) {
            shield.touchable = arc.scene.event.Touchable.enabled;
            shield.setFillParent(true);
            shield.setSize(Core.scene.getWidth(), Core.scene.getHeight());
            Core.scene.add(shield);
            Core.scene.setScrollFocus(null);
        }
        draggingBelt = true;
        var edit = renderer.gesture;
        var dest = destination.at(x, y, edit.endpoint || edit.branch);
        if (pressedEdit != null && pressedEdit.movingDevice() && dest != null) {
            boolean off = !pressedEdit.onBelt(dest.x, dest.y);
            if (off != edit.branch) {
                var start = pressedEdit.origin;
                edit = mod.mining.ConveyorEdit.begin(pressedEdit.base, start.x, start.y, off);
                if (edit == null) {
                    cancel.run();
                    return;
                }
                renderer.gesture = edit;
            }
            if (off)
                dest = destination.at(x, y, true);
        }
        if ((edit.movingDevice() || edit.extending) && edit == renderer.displayed) {
            if (java.util.Objects.equals(dest, edit.target()) && (!edit.extending || !wheelDirection))
                return;
            edit = mod.mining.ConveyorEdit.begin(edit.base, edit.origin.x, edit.origin.y, false);
            if (edit == null) {
                cancel.run();
                return;
            }
            renderer.gesture = edit;
        }
        if (!edit.movingDevice() && !edit.endpoint && !edit.branch && !edit.output() && pressedEdit != null) {
            var start = pressedEdit.origin;
            var corner = pressedEdit.corner();
            int dx = Math.abs(x - downX), dy = Math.abs(y - downY);
            // The press tile anchors both corner-axis selection and modifier changes.
            if (dest != null && dest.x == start.x && dest.y == start.y)
                axis = 0;
            else if (axis == 0 && Math.max(dx, dy) >= Scl.scl(5) && (dx != dy || dx > Scl.scl(12)))
                axis = dx >= dy ? 1 : 2;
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
        if (dest != null && (edit.endpoint || edit.branch)) {
            var point = Core.input.mouseWorld(x, y);
            var tile = mindustry.Vars.world.tileWorld(point.x, point.y);
            if (tile != null && tile.build == null && edit.receiverAt(tile.x, tile.y)) {
                int previous = tile.x == inletX && tile.y == inletY ? inletSide : -1;
                inletX = tile.x;
                inletY = tile.y;
                inletSide = DestinationPicker.inlet((point.x - tile.worldx()) / mindustry.Vars.tilesize,
                        (point.y - tile.worldy()) / mindustry.Vars.tilesize, previous);
                edit.preview(inletSide < 0 ? new mod.planning.Delivery(null, tile.x, tile.y, 0)
                        : mod.planning.Delivery.inlet(tile.x, tile.y, inletSide));
                return;
            }
            inletSide = -1;
        }
        if (dest != null && (edit.endpoint || edit.branch) && dest.building == null) {
            if (wheelDirection) {
                edit.preview(edit.facing(DestinationPicker.facing(dest.x, dest.y, rotation)));
                return;
            }
            var current = edit.target();
            if (current != null && !current.inlet && current.x == dest.x && current.y == dest.y
                    && !edit.path().isEmpty() && edit.preview(current))
                return;
            int preferred = Math.max(0, edit.approachDirection(dest));
            for (int i = 0; i < 4; i++)
                if (edit.preview(DestinationPicker.facing(dest.x, dest.y, (preferred + i) % 4)))
                    return;
            return;
        }
        edit.previewBuilding(dest);
    }

}
