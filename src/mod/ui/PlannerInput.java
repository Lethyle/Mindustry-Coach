/*
 * Dispatch shortcuts, tile selections and pointer releases to the planner.
 *
 * Referenced by GameGUI.
 * Uses GameGUI, EditGesture, HeatmapGenerator.
 */
package mod.ui;

import arc.Core;
import arc.input.*;
import mindustry.Vars;
import mindustry.world.blocks.production.Drill;
import mod.HeatmapGenerator;
import static mod.HeatmapGenerator.catalog;

final class PlannerInput {
    private final GameGUI hud;
    private final PlacementRenderer renderer;
    private boolean held, clicked;

    PlannerInput(GameGUI hud) {
        this.hud = hud;
        renderer = hud.renderer;
    }

    void reset() {
        held = clicked = false;
    }

    public boolean keyDown(KeyCode key) {
        if (!hud.available())
            return false;
        if (key == KeyCode.backtick && !Core.input.ctrl() && !Core.input.alt() && !Core.input.shift()
                && !Core.input.keyDown(KeyCode.mouseLeft) && !hud.placement.holdingToolbar && !hud.picking
                && !hud.aiming && !hud.branches.open() && renderer.gesture == null && !renderer.debug.active()
                && renderer.planRequested() && renderer.visible() && HeatmapGenerator.layout.plan != null
                && HeatmapGenerator.layout.key() != null) {
            hud.placement.recall(Core.input.mouseX(), Core.input.mouseY(), hud.anchor != null && hud.toolbar.visible);
            hud.tools.palette = false;
            hud.anchor = hud.savedAnchor = HeatmapGenerator.layout.key();
            return true;
        }
        if (renderer.gesture != null && key == KeyCode.escape) {
            hud.cancelBelt();
            return true;
        }
        if (hud.aiming && hud.movementInput(key))
            return false;
        if (hud.aiming && key == KeyCode.escape) {
            hud.aim(false);
            return true;
        }
        if (renderer.planRequested() && renderer.visible() && !hud.picking && !hud.aiming && !renderer.debug.active()
                && Core.input.ctrl() && (key == KeyCode.z || key == KeyCode.y))
            return renderer.gesture != null || HeatmapGenerator.history(key == KeyCode.y);
        if (key == KeyCode.p && Core.input.ctrl()) {
            if (!held)
                hud.pick();
            held = true;
            return true;
        }
        if (key == KeyCode.escape && (hud.picking || hud.anchor != null)) {
            hud.picking = false;
            hud.setMiningCursor(false);
            hud.anchor = null;
            hud.tools.palette = false;
            return true;
        }
        return false;
    }

    public boolean keyUp(KeyCode key) {
        if (key != KeyCode.p || !held)
            return false;
        held = false;
        return true;
    }

    public boolean touchDown(int x, int y, int pointer, KeyCode button) {
        boolean handled = press(x, y, pointer, button);
        String result = handled ? "handled"
                : !hud.available() ? "ui-busy"
                        : Core.scene.hasMouse(x, y) ? "over-ui"
                                : Vars.control.input.block != null ? "building-selected"
                                        : HeatmapGenerator.awaitingPlan() ? "pending"
                                                : renderer.debug.active() ? "debug" : "pass";
        renderer.debug.record("down " + pointer + " " + button, x, y, result);
        return handled;
    }

    private boolean press(int x, int y, int pointer, KeyCode button) {
        if (!hud.available() || pointer != 0)
            return false;
        if (Core.scene.hasMouse(x, y) && !(renderer.gesture != null && button == KeyCode.mouseRight))
            return false;
        if (renderer.gesture != null) {
            hud.cancelBelt();
            return true;
        }
        if (hud.aiming)
            return pressDestination(x, y, button);
        var layout = HeatmapGenerator.layout;
        if (!hud.picking && renderer.planRequested() && !renderer.debug.active() && renderer.visible()
                && layout.editable() && (button == KeyCode.mouseLeft || button == KeyCode.mouseRight)
                && (!hud.movementInput(button) || Core.input.alt() || button == KeyCode.mouseLeft && Core.input.ctrl()))
            return pressBelt(layout, x, y, button);
        return pressVein(x, y, button);
    }

    private boolean pressDestination(int x, int y, KeyCode button) {
        // Preserve movement bindings even when they use a mouse button.
        if (hud.movementInput(button) && !(button == KeyCode.mouseLeft && Core.input.alt()))
            return false;
        if (button == KeyCode.mouseRight)
            hud.aim(false);
        else if (button == KeyCode.mouseLeft) {
            clicked = true;
            hud.preview(x, y);
            if (renderer.hover != null && renderer.legal) {
                var destination = renderer.hover;
                hud.aim(false);
                var current = HeatmapGenerator.layout;
                if (current.editable())
                    HeatmapGenerator.edit(-1, current.connectedCount(), destination, renderer.pinnedExits());
                else {
                    catalog.delivery = destination;
                    HeatmapGenerator.refreshSelection();
                }
            } else
                mod.ui.PlannerNotice.show("Choose a clear output tile or a friendly building", 2f);
        } else
            return false;
        return true;
    }

    private boolean pressBelt(mod.mining.MiningLayout layout, int x, int y, KeyCode button) {
        var point = Core.input.mouseWorld(x, y);
        var tile = Vars.world.tileWorld(point.x, point.y);
        if (button == KeyCode.mouseRight && tile != null && layout.handEdited) {
            var removed = mod.mining.ConveyorEdit.removeBranch(layout, tile.x, tile.y);
            if (removed != null) {
                if (!HeatmapGenerator.applyEdit(layout, removed))
                    PlannerNotice.show("Branch changed", 2f);
                return true;
            }
        }
        if (button == KeyCode.mouseLeft && tile != null && Vars.control.input.block == null
                && !HeatmapGenerator.awaitingPlan()) {
            // Consume the prepared splice once. A gesture mutates its search state.
            if (!Core.input.ctrl() && hud.hoverLayout == layout && hud.hoverTile == tile.pos() && hud.hoverEdit != null
                    && hud.hoverEdit.current() && !mod.planning.QueueTiles.contains(tile.pos())) {
                renderer.gesture = hud.hoverEdit;
            } else
                renderer.gesture = mod.mining.ConveyorEdit.begin(layout, tile.x, tile.y, Core.input.ctrl());
            if (renderer.gesture != null) {
                if (renderer.gesture.branch && mod.mining.ConveyorEdit.branchHint() != null) {
                    PlannerNotice.show(mod.mining.ConveyorEdit.branchHint(), 2f);
                    hud.cancelBelt();
                    clicked = true;
                    return true;
                }
                renderer.displayed = null;
                hud.drag.press(x, y);
                renderer.gesture.slide = !Core.input.alt();
                hud.tappedOutput = renderer.outputAt(tile.x, tile.y);
                return true;
            }
        }
        if (Vars.control.input.block != null)
            return false;
        for (var o : layout.graph().outputs)
            if (tile != null && o.exit == renderer.owner(renderer.outputAt(tile.x, tile.y))) {
                if (button == KeyCode.mouseRight)
                    hud.disconnect(layout, o.exit);
                else
                    renderer.pin(renderer.outputAt(tile.x, tile.y));
                clicked = button == KeyCode.mouseLeft;
                return true;
            }
        return pressVein(x, y, button);
    }

    private boolean pressVein(int x, int y, KeyCode button) {
        if (!hud.picking && hud.anchor == null)
            return false;
        if (button == KeyCode.mouseRight) {
            hud.picking = false;
            hud.setMiningCursor(false);
            hud.anchor = null;
            hud.tools.palette = false;
            return true;
        }
        if (!hud.picking || button != KeyCode.mouseLeft)
            return false;
        clicked = true;
        var point = Core.input.mouseWorld(x, y);
        var tile = Vars.world.tileWorld(point.x, point.y);
        if (tile != null && tile.drop() != null) {
            boolean researched = false;
            for (var b : Vars.content.blocks())
                if (b instanceof Drill && mod.mining.MiningDemand.available(b)
                        && mod.mining.MiningDemand.compatible((Drill) b, tile.drop())) {
                    researched = true;
                    break;
                }
            if (!researched) {
                PlannerNotice.show(
                        "No available drill for " + tile.drop().localizedName + ". Check research and sector rules.",
                        3f);
                return true;
            }
        }
        if (tile != null) {
            int id = tile.y * Vars.world.width() + tile.x;
            for (var entry : catalog.entries()) {
                if (!entry.tiles.contains(id))
                    continue;
                hud.anchor = hud.savedAnchor = entry.key;
                hud.placement.moved = false;
                hud.placement.worldX = point.x;
                hud.placement.worldY = point.y;
                hud.picking = false;
                hud.setMiningCursor(false);
                hud.browser.showOverlay();
                catalog.selectAt(entry.key, id);
                return true;
            }
        }
        mod.ui.PlannerNotice.show(
                hud.pickHint().startsWith("No drill") ? hud.pickHint() : "Select a mineable vein or change drill type",
                2f);
        return true;
    }

    public boolean touchUp(int x, int y, int pointer, KeyCode button) {
        if (pointer == 0 && renderer.gesture != null && !hud.branches.open() && button == KeyCode.mouseLeft) {
            if (!hud.available() || !hud.refreshGesture()) {
                renderer.debug.record("up", x, y, "cancelled");
                hud.cancelBelt();
                return true;
            }
            var edit = renderer.gesture;
            if (!edit.extending && (edit.endpoint || edit.branch || edit.output())) {
                hud.drag.preview(x, y, hud.rotation);
                edit = renderer.gesture;
            } else if (hud.drag.draggingBelt) {
                // Release commits the last rendered preview, even if modifiers changed between
                // frames.
                var shown = renderer.displayed;
                if (shown == null || !shown.current() || edit.unchanged() || !edit.movingDevice() && !edit.extending
                        && (shown == hud.drag.pressedEdit || edit == hud.drag.pressedEdit)) {
                    hud.cancelBelt();
                    return true;
                }
                renderer.gesture = edit = shown;
            }
            hud.drag.release();
            renderer.debug.record("up", x, y, hud.drag.draggingBelt ? "drop" : "tap");
            if (!hud.drag.draggingBelt) {
                if (edit.branch || edit.movingDevice()) {
                    if (edit.pickDevice())
                        hud.branches.chooseDevice();
                    else {
                        PlannerNotice.show("No branch block fits this belt", 2f);
                        hud.cancelBelt();
                    }
                    return true;
                }
                if (edit.origin.kind == 2) {
                    if (!HeatmapGenerator.applyEdit(edit.base, edit.convertJunction()))
                        PlannerNotice.show("Cannot replace this junction", 2f);
                } else if (hud.tappedOutput != null)
                    renderer.pin(hud.tappedOutput);
                hud.cancelBelt();
            } else if (edit.path().isEmpty()) {
                if (!edit.unchanged())
                    PlannerNotice.show(edit.explanation(), 2f);
                hud.cancelBelt();
            } else if (!edit.joining() && (edit.endpoint || edit.branch)
                    && (edit.target().building == null || edit.target().rotation >= 0
                            && Vars.world.buildWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY()) == null))
                hud.branches.chooseDirection();
            else if (edit.branch)
                hud.branches.chooseBranch();
            else
                hud.acceptBelt(null);
            return true;
        }
        if (!clicked || button != KeyCode.mouseLeft)
            return false;
        clicked = false;
        return true;
    }
}
