/*
 * Coordinate the planner HUD, dispatch input and synchronize previews with the active draft.
 *
 * Referenced by TileDetection.
 * Uses MiningPanel, PlanToolbar, EditGesture, HudPlacement.
 */
package mod.ui;

import arc.Core;
import arc.Events;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.input.*;
import arc.scene.event.Touchable;
import arc.scene.ui.layout.*;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import arc.math.Mathf;
import arc.math.Interp;
import arc.util.Time;
import mindustry.world.blocks.production.Drill;
import mindustry.game.EventType.*;
import mod.HeatmapGenerator;
import static mod.HeatmapGenerator.catalog;

public class GameGUI implements InputProcessor {
    final PlacementRenderer renderer = new PlacementRenderer();
    final PlanBrowser browser = new PlanBrowser(renderer);
    private Table root, tab;
    Table panel, toolbar, drillMenu;
    private final EditGesture drag = new EditGesture(renderer, (x, y, snap) -> DestinationPicker.at(x, y, snap, -1),
            this::cancelBelt);
    private final BranchControls branches = new BranchControls(renderer, () -> root, this::acceptBelt,
            this::cancelBelt);
    private mod.planning.layout.ProductionGraph.Link tappedOutput;

    // The gameplay input lock also suspends camera follow.
    private final arc.func.Boolp editingLock = () -> renderer.gesture != null && !branches.open() && root != null
            && !Vars.state.isMenu() && !mod.TileDetection.pvp();
    private mindustry.input.InputHandler lockedInput;

    private void cancelBelt() {
        if (drag.draggingBelt)
            hoverLayout = null;
        branches.close();
        renderer.gesture = renderer.displayed = null;
        drag.reset();
        tappedOutput = null;
    }

    private void acceptBelt(mindustry.world.Block device) {
        var edit = renderer.gesture;
        boolean selectingDevice = branches.selectingDevice;
        cancelBelt();
        if (edit == null)
            return;
        boolean accepted = HeatmapGenerator.applyEdit(edit.base,
                selectingDevice ? edit.finishDevice(device) : edit.finish(device));
        renderer.debug.record(device == null ? "route" : device.name, Core.input.mouseX(), Core.input.mouseY(),
                accepted ? "applied" : "changed-or-blocked");
        if (!accepted)
            PlannerNotice.show("Route changed or blocked", 2f);
    }

    private Table hints;

    @Override
    public boolean touchDragged(int x, int y, int pointer) {
        if (pointer != 0 || renderer.gesture == null || branches.open())
            return false;
        var previous = renderer.gesture.target();
        drag.preview(x, y, rotation);
        if (renderer.gesture != null && !java.util.Objects.equals(previous, renderer.gesture.target()))
            renderer.debug.record("drag", x, y, "preview");
        return true;
    }

    String anchor;
    private String savedAnchor;

    void toggleToolbar() {
        tools.palette = false;
        aim(false);
        if (anchor != null && toolbar.visible && toolbar.x >= 0 && toolbar.y >= 0
                && toolbar.x + toolbar.getWidth() <= Core.scene.getWidth()
                && toolbar.y + toolbar.getHeight() <= Core.scene.getHeight()) {
            anchor = null;
            return;
        }
        String key = HeatmapGenerator.layout.key();
        if (key == null)
            return;
        picking = false;
        setMiningCursor(false);
        renderer.debug.close();
        browser.showOverlay();
        if (anchor != null) {
            var player = Core.camera.project(Vars.player.x, Vars.player.y);
            float sw = Core.scene.getWidth(), sh = Core.scene.getHeight();
            float x = Mathf.clamp(player.x, toolbar.getWidth() / 2, sw - toolbar.getWidth() / 2);
            float y = Mathf.clamp(player.y, toolbar.getHeight() / 2, sh - toolbar.getHeight() / 2);
            var point = Core.camera.unproject(x, y);
            placement.worldX = point.x;
            placement.worldY = point.y;
            placement.moved = true;
        } else if (!key.equals(savedAnchor)) {
            placement.worldX = Core.camera.position.x;
            placement.worldY = Core.camera.position.y;
            placement.moved = true;
        }
        anchor = savedAnchor = key;
    }

    final HudPlacement placement = new HudPlacement();
    private float slide;
    boolean aiming;
    private int rotation;

    mindustry.world.blocks.distribution.Conveyor belt() {
        return catalog.belt == null ? (mindustry.world.blocks.distribution.Conveyor) mindustry.content.Blocks.conveyor
                : catalog.belt;
    }

    void aim(boolean on) {
        cancelBelt();
        setMiningCursor(false);
        renderer.hover = null;
        HeatmapGenerator.destinationHover = null;
        aiming = on;
        tools.palette = tools.belts = false;
        state = -1;
    }

    private mod.planning.Delivery destinationAt(int x, int y, boolean snap) {
        return DestinationPicker.at(x, y, snap, rotation);
    }

    private void preview(int x, int y) {
        renderer.hover = destinationAt(x, y, true);
        if (renderer.hover == null)
            return;
        renderer.legal = false;
        for (var entry : catalog.entries())
            if (entry.key.equals(anchor)) {
                renderer.legal = renderer.hover.valid(mod.mining.MiningDemand.item(entry.ore), belt());
                break;
            }
    }

    @Override
    public boolean scrolled(float x, float y) {
        boolean handled = scroll(x, y);
        renderer.debug.record("wheel " + y, Core.input.mouseX(), Core.input.mouseY(), handled ? "rotate" : "pass");
        return handled;
    }

    private boolean scroll(float x, float y) {
        var focus = Core.scene.getScrollFocus();
        if (focus != null && panel != null && focus.isDescendantOf(panel) && !Core.scene.hasMouse())
            Core.scene.setScrollFocus(null);
        if (drag.draggingBelt && !branches.open() && y != 0 && Core.input.ctrl() && available()
                && (renderer.gesture.endpoint || renderer.gesture.branch)) {
            var current = renderer.gesture.target();
            if (current != null && current.rotation >= 0)
                rotation = current.rotation;
            drag.wheelDirection = true;
            rotation = Math.floorMod(rotation - (int) Math.signum(y), 4);
            drag.preview(Core.input.mouseX(), Core.input.mouseY(), rotation);
            return true;
        }
        if (!aiming || y == 0 || !Core.input.ctrl() || !available() || Core.scene.hasMouse() || renderer.hover == null
                || renderer.hover.building != null)
            return false;
        rotation = Math.floorMod(rotation - (int) Math.signum(y), 4);
        return true;
    }

    arc.scene.ui.Button selectVein;
    final PlanToolbar tools = new PlanToolbar(this);
    private final MiningPanel sidebar = new MiningPanel(this);
    private long version;
    boolean expanded, picking;
    private boolean held, clicked;
    private Object last, lastRates;
    int state = -1;

    public GameGUI() {
        renderer.debug.mode = () -> (picking ? "pick"
                : aiming ? "aim"
                        : renderer.debug.active() ? "debug"
                                : branches.orienting ? "rotate"
                                        : branches.filtering ? "filter" : branches.open() ? "device" : "plan")
                + (expanded ? "+panel" : "") + (toolbar.visible ? "+toolbar" : "")
                + (movementInput(KeyCode.mouseLeft) ? "+left-moves" : "");
        Events.on(mindustry.game.EventType.ClientLoadEvent.class, e -> OverlaySettings.install());
        Events.on(WorldLoadEvent.class, e -> Core.app.post(this::install));
        Events.run(mindustry.game.EventType.Trigger.update, () -> {
            if (mod.TileDetection.pvp()) {
                if (root != null) {
                    remove();
                    renderer.debug.reset();
                }
            } else if (root == null && !Vars.state.isMenu() && Vars.player != null && Vars.ui != null)
                install();
        });
        Events.on(StateChangeEvent.class, e -> {
            if (e.to == mindustry.core.GameState.State.menu)
                Core.app.post(this::remove);
        });
    }

    private void install() {
        if (Vars.state.isMenu() || mod.TileDetection.pvp())
            return;
        aim(false);
        selectVein = null;
        expanded = picking = held = clicked = false;
        state = -1;
        anchor = savedAnchor = null;
        slide = 0;
        tools.palette = false;
        if (root != null)
            return;
        renderer.debug.installTooltip();
        root = new Table();
        root.setFillParent(true);
        root.touchable = Touchable.childrenOnly;
        // Mirror the wave HUD's lower bevel without modifying the shared skin.
        panel = new Table(new arc.scene.style.BaseDrawable() {
            @Override
            public void draw(float x, float y, float width, float height) {
                float right = x + Math.round(width), top = y + height;
                // The divider continues the native 45-degree bevel.
                float edge = Math.round(Scl.scl(4f));
                float cut = Math.round(Scl.scl(9f)), inset = cut + Math.round(Scl.scl(6f));
                float inner = right - edge, join = top - (inset - edge);
                float alpha = Draw.getColor().a;
                float color = Draw.getColor().toFloatBits();
                // Mindustry's wavepane interior is black with alpha 153/255.
                Draw.color(0f, 0f, 0f, alpha * 0.6f);
                Fill.crect(x, y + edge, inner - x, join - y - edge);
                Fill.quad(x, join, x, top, right - inset, top, inner, join);
                float grey = 69f / 255f;
                Draw.color(grey, grey, grey, alpha);
                Fill.quad(right - inset, top, right - cut, top, right, top - cut, inner, join);
                Fill.crect(x, y, inner - x, edge);
                if (panel.hasChildren())
                    Fill.crect(x, y + sidebar.dividerY(edge), inner - x, edge);
                Fill.quad(inner, y, inner, join, right, top - cut, right, y);
                Draw.color(color);
            }
        });
        panel.setClip(true);
        panel.touchable = Touchable.childrenOnly;
        tab = new Table();
        tab.button(Icon.hammer, PlannerButtons.icon, 28, () -> expanded = true).size(48)
                .tooltip("Mining planner   Ctrl+P");
        tab.pack();
        toolbar = new Table(PlannerButtons.frame);
        toolbar.margin(7);
        toolbar.touchable = Touchable.enabled;
        placement.bind(toolbar);
        root.addChild(toolbar);
        drillMenu = new Table();
        drillMenu.visible = false;
        root.addChild(tab);
        root.addChild(panel);
        root.addChild(drillMenu);
        hints = new Table(Styles.black6);
        hints.touchable = Touchable.disabled;
        var label = hints.label(this::editHint).pad(5).get();
        label.setAlignment(arc.util.Align.center);
        hints.visible(() -> renderer.visible() && renderer.planRequested() && !renderer.debug.active()
                && (renderer.gesture != null || renderer.hoverEdit != null) && !branches.open()
                && !PlannerNotice.visible() && !Core.scene.hasDialog());
        hints.update(() -> {
            hints.pack();
            HudPlacement.place(hints, (Core.scene.getWidth() - hints.getWidth()) / 2f,
                    Core.scene.getHeight() - Scl.scl(70) - hints.getHeight());
        });
        root.addChild(hints);
        root.visible(() -> Vars.ui.hudfrag.shown && !Vars.state.isMenu());
        root.update(this::update);
        Vars.ui.hudGroup.addChild(root);
        root.toBack();
        lockedInput = Vars.control.input;
        lockedInput.addLock(editingLock);
        Core.input.getInputProcessors().insert(0, this);
    }

    private void remove() {
        cancelBelt();
        if (root == null)
            return;
        placement.endToolbarDrag();
        setMiningCursor(false);
        cursor.dispose();
        lockedInput.inputLocks.remove(editingLock, true);
        lockedInput = null;
        Core.input.removeProcessor(this);
        renderer.debug.remove();
        root.remove();
        root = null;
        last = null;
    }

    private boolean available() {
        return !mod.TileDetection.pvp() && root != null && Vars.ui.hudfrag.shown && !Vars.state.isMenu()
                && !Core.scene.hasDialog() && !Core.scene.hasKeyboard();
    }

    String planStatus() {
        return HeatmapGenerator.awaitingPlan() ? HeatmapGenerator.planningStage() : HeatmapGenerator.layout.status;
    }

    String pickHint() {
        for (var block : Vars.content.blocks())
            if (block instanceof Drill && mod.mining.MiningDemand.available(block))
                return "Select ore on the map";
        return "No drill available. Check the tech tree and sector rules.";
    }

    private String editHint() {
        var e = renderer.gesture != null ? renderer.gesture : renderer.hoverEdit;
        if (e == null)
            return "";
        if (drag.draggingBelt && e.changesManual())
            return "Changes previous edits     Ctrl+Z to undo";
        if (drag.draggingBelt && e.target() != null && !e.unchanged() && e.path().isEmpty())
            return e.explanation();
        if (e.bridge())
            return "Drag a bridge end to resize or move the span";
        if (e.endpoint)
            return e.extending ? "Drag to connect this output"
                    : e.researchHint != null ? e.researchHint : "Drag to move destination";
        if (e.output())
            return "Drag diamond to move output     Click to select";
        if (e.movingDevice())
            return "Drag along conveyor to move branch block     Click or Ctrl+click to change block";
        if (e.branch)
            return "Click to choose a branch block     Drag to route a branch";
        if (drag.draggingBelt && e.target() != null) {
            if (!e.slide)
                return "Routing through cursor     Release Alt to slide";
            if (e.restricted)
                return "Preserving corners     Release Shift to simplify";
            return "Moving segment     Shift to preserve corners     Alt to route through cursor";
        }
        if (e.origin.kind == 2)
            return "Drag to move segment     Click to replace junction with conveyor";
        String hint = mod.mining.ConveyorEdit.branchHint();
        return (e.corner() == null ? "Drag to move segment" : "Drag horizontally or vertically")
                + "     Shift to preserve corners\nAlt to route through cursor     "
                + (hint == null ? "Ctrl+click to choose branch block     Ctrl+drag to branch" : hint);
    }

    void pick() {
        aim(false);
        renderer.debug.close();
        anchor = null;
        tools.palette = false;
        toolbar.visible = false;
        picking = !picking;
        if (picking)
            expanded = true;
        else
            setMiningCursor(false);
    }

    boolean movementInput(KeyCode key) {
        for (var binding : new arc.input.KeyBind[] { mindustry.input.Binding.mouseMove, mindustry.input.Binding.pan,
                mindustry.input.Binding.moveX, mindustry.input.Binding.moveY, mindustry.input.Binding.detachCamera }) {
            var axis = binding.value;
            if (axis != null && (key == axis.key || key == axis.min || key == axis.max))
                return true;
        }
        return false;
    }

    @Override
    public boolean keyDown(KeyCode key) {
        if (!available())
            return false;
        if (key == KeyCode.backtick && !Core.input.ctrl() && !Core.input.alt() && !Core.input.shift()
                && !Core.input.keyDown(KeyCode.mouseLeft) && !placement.holdingToolbar && !picking && !aiming
                && !branches.open() && renderer.gesture == null && !renderer.debug.active() && renderer.planRequested()
                && renderer.visible() && HeatmapGenerator.layout.plan != null
                && HeatmapGenerator.layout.key() != null) {
            placement.recall(Core.input.mouseX(), Core.input.mouseY(), anchor != null && toolbar.visible);
            tools.palette = false;
            anchor = savedAnchor = HeatmapGenerator.layout.key();
            return true;
        }
        if (renderer.gesture != null && key == KeyCode.escape) {
            cancelBelt();
            return true;
        }
        if (aiming && movementInput(key))
            return false;
        if (aiming && key == KeyCode.escape) {
            aim(false);
            return true;
        }
        if (renderer.planRequested() && renderer.visible() && !picking && !aiming && !renderer.debug.active()
                && Core.input.ctrl() && (key == KeyCode.z || key == KeyCode.y))
            return renderer.gesture != null || HeatmapGenerator.history(key == KeyCode.y);
        if (key == KeyCode.p && Core.input.ctrl()) {
            if (!held)
                pick();
            held = true;
            return true;
        }
        if (key == KeyCode.escape && (picking || anchor != null)) {
            picking = false;
            setMiningCursor(false);
            anchor = null;
            tools.palette = false;
            return true;
        }
        return false;
    }

    @Override
    public boolean keyUp(KeyCode key) {
        if (key != KeyCode.p || !held)
            return false;
        held = false;
        return true;
    }

    @Override
    public boolean touchDown(int x, int y, int pointer, KeyCode button) {
        boolean handled = press(x, y, pointer, button);
        String result = handled ? "handled"
                : !available() ? "ui-busy"
                        : Core.scene.hasMouse(x, y) ? "over-ui"
                                : Vars.control.input.block != null ? "building-selected"
                                        : HeatmapGenerator.awaitingPlan() ? "pending"
                                                : renderer.debug.active() ? "debug" : "pass";
        renderer.debug.record("down " + pointer + " " + button, x, y, result);
        return handled;
    }

    private boolean press(int x, int y, int pointer, KeyCode button) {
        if (!available() || Core.scene.hasMouse(x, y) || pointer != 0)
            return false;
        if (renderer.gesture != null) {
            cancelBelt();
            return true;
        }
        if (aiming)
            return pressDestination(x, y, button);
        var layout = HeatmapGenerator.layout;
        if (!picking && renderer.planRequested() && !renderer.debug.active() && renderer.visible() && layout.editable()
                && (button == KeyCode.mouseLeft || button == KeyCode.mouseRight)
                && (!movementInput(button) || Core.input.alt() || button == KeyCode.mouseLeft && Core.input.ctrl()))
            return pressBelt(layout, x, y, button);
        return pressVein(x, y, button);
    }

    private boolean pressDestination(int x, int y, KeyCode button) {
        // Preserve movement bindings even when they use a mouse button.
        if (movementInput(button) && !(button == KeyCode.mouseLeft && Core.input.alt()))
            return false;
        if (button == KeyCode.mouseRight)
            aim(false);
        else if (button == KeyCode.mouseLeft) {
            clicked = true;
            preview(x, y);
            if (renderer.hover != null && renderer.legal) {
                var destination = renderer.hover;
                aim(false);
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
            if (!Core.input.ctrl() && hoverLayout == layout && hoverTile == tile.pos() && hoverEdit != null
                    && hoverEdit.current() && !mod.planning.QueueTiles.contains(tile.pos())) {
                renderer.gesture = hoverEdit;
            } else
                renderer.gesture = mod.mining.ConveyorEdit.begin(layout, tile.x, tile.y, Core.input.ctrl());
            if (renderer.gesture != null) {
                if (renderer.gesture.branch && mod.mining.ConveyorEdit.branchHint() != null) {
                    PlannerNotice.show(mod.mining.ConveyorEdit.branchHint(), 2f);
                    cancelBelt();
                    clicked = true;
                    return true;
                }
                renderer.displayed = null;
                drag.press(x, y);
                renderer.gesture.slide = !Core.input.alt();
                tappedOutput = renderer.outputAt(tile.x, tile.y);
                return true;
            }
        }
        if (Vars.control.input.block != null)
            return false;
        for (var o : layout.graph().outputs)
            if (tile != null && o.exit == renderer.owner(renderer.outputAt(tile.x, tile.y))) {
                if (button == KeyCode.mouseRight)
                    disconnect(layout, o.exit);
                else
                    renderer.pin(renderer.outputAt(tile.x, tile.y));
                clicked = button == KeyCode.mouseLeft;
                return true;
            }
        return pressVein(x, y, button);
    }

    private boolean pressVein(int x, int y, KeyCode button) {
        if (!picking && anchor == null)
            return false;
        if (button == KeyCode.mouseRight) {
            picking = false;
            setMiningCursor(false);
            anchor = null;
            tools.palette = false;
            return true;
        }
        if (!picking || button != KeyCode.mouseLeft)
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
                anchor = savedAnchor = entry.key;
                placement.moved = false;
                placement.worldX = point.x;
                placement.worldY = point.y;
                picking = false;
                setMiningCursor(false);
                browser.showOverlay();
                catalog.selectAt(entry.key, id);
                return true;
            }
        }
        mod.ui.PlannerNotice.show(
                pickHint().startsWith("No drill") ? pickHint() : "Select a mineable vein or change drill type", 2f);
        return true;
    }

    @Override
    public boolean touchUp(int x, int y, int pointer, KeyCode button) {
        if (pointer == 0 && renderer.gesture != null && !branches.open() && button == KeyCode.mouseLeft) {
            if (!available() || !refreshGesture()) {
                renderer.debug.record("up", x, y, "cancelled");
                cancelBelt();
                return true;
            }
            var edit = renderer.gesture;
            if (!edit.extending && (edit.endpoint || edit.branch || edit.output())) {
                drag.preview(x, y, rotation);
                edit = renderer.gesture;
            } else if (drag.draggingBelt) {
                // Release commits the last rendered preview, even if modifiers changed between
                // frames.
                var shown = renderer.displayed;
                if (shown == null || !shown.current() || edit.unchanged() || !edit.movingDevice() && !edit.extending
                        && (shown == drag.pressedEdit || edit == drag.pressedEdit)) {
                    cancelBelt();
                    return true;
                }
                renderer.gesture = edit = shown;
            }
            drag.release();
            renderer.debug.record("up", x, y, drag.draggingBelt ? "drop" : "tap");
            if (!drag.draggingBelt) {
                if (edit.branch || edit.movingDevice()) {
                    if (edit.pickDevice())
                        branches.chooseDevice();
                    else {
                        PlannerNotice.show("No branch block fits this belt", 2f);
                        cancelBelt();
                    }
                    return true;
                }
                if (edit.origin.kind == 2) {
                    if (!HeatmapGenerator.applyEdit(edit.base, edit.convertJunction()))
                        PlannerNotice.show("Cannot replace this junction", 2f);
                } else if (tappedOutput != null)
                    renderer.pin(tappedOutput);
                cancelBelt();
            } else if (edit.path().isEmpty()) {
                if (!edit.unchanged())
                    PlannerNotice.show(edit.explanation(), 2f);
                cancelBelt();
            } else if (!edit.joining() && (edit.endpoint || edit.branch)
                    && (edit.target().building == null || edit.target().rotation >= 0
                            && Vars.world.buildWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY()) == null))
                branches.chooseDirection();
            else if (edit.branch)
                branches.chooseBranch();
            else
                acceptBelt(null);
            return true;
        }
        if (!clicked || button != KeyCode.mouseLeft)
            return false;
        clicked = false;
        return true;
    }

    void disconnect(mod.mining.MiningLayout layout, mod.planning.layout.ProductionGraph.Link e) {
        if (layout.deliveryOnly || !layout.connected(e) || aiming)
            return;
        if (layout.handEdited) {
            if (!HeatmapGenerator.applyEdit(layout, mod.mining.ConveyorEdit.disconnect(layout, e)))
                PlannerNotice.show("Cannot disconnect this output", 2f);
        } else
            HeatmapGenerator.edit(-1, layout.connectedCount() - 1, layout.destination,
                    java.util.Collections.singleton(arc.math.geom.Point2.pack(e.x, e.y)));
    }

    // World changes invalidate clearance. A different draft invalidates the
    // gesture.
    private mod.mining.MiningLayout hoverLayout;
    private mod.mining.ConveyorEdit hoverEdit;
    private long hoverVersion;
    private int hoverTile;

    private boolean refreshGesture() {
        var old = renderer.gesture;
        if (old.current())
            return true;
        if (old.base != HeatmapGenerator.layout || HeatmapGenerator.awaitingPlan() || branches.selectingDevice)
            return false;
        // The press tile owns the gesture across world revisions and corner-axis
        // changes.
        var start = drag.pressedEdit == null ? old.pressed : drag.pressedEdit.pressed;
        var next = mod.mining.ConveyorEdit.begin(old.base, start.x, start.y, old.branch);
        if (next == null)
            return false;
        drag.pressedEdit = next;
        renderer.displayed = null;
        if (!old.endpoint && !old.branch && !old.output()) {
            renderer.gesture = next;
            if (drag.draggingBelt)
                drag.preview(drag.pointerX, drag.pointerY, rotation);
            return renderer.gesture != null;
        }
        next.slide = old.slide;
        if (old.target() != null && !next.preview(old.target()) && branches.open())
            return false;
        next.filter = old.filter;
        renderer.gesture = next;
        return true;
    }

    private void update() {
        if (placement.holdingToolbar
                && (!Core.input.keyDown(KeyCode.mouseLeft) || !Vars.ui.hudfrag.shown || Core.scene.hasDialog()))
            placement.endToolbarDrag();
        renderer.debug.updateTooltip();
        if (renderer.gesture != null) {
            if (!refreshGesture() || !branches.filtering && !available() || !renderer.visible()
                    || renderer.debug.active()) {
                renderer.debug.record("cancel", Core.input.mouseX(), Core.input.mouseY(),
                        renderer.gesture == null ? "gesture-cleared"
                                : renderer.gesture.base != HeatmapGenerator.layout ? "layout-replaced"
                                        : HeatmapGenerator.awaitingPlan() ? "request-pending"
                                                : renderer.gesture.current() ? "ui" : "clearance-changed");
                cancelBelt();
            } else if (branches.open())
                branches.positionBranch();
            else if (drag.draggingBelt && !renderer.gesture.endpoint && !renderer.gesture.output()
                    && !renderer.gesture.branch && !renderer.gesture.movingDevice()
                    && (renderer.gesture.slide == Core.input.alt()
                            || renderer.gesture.restricted != (!Core.input.alt() && Core.input.shift())))
                drag.preview(drag.pointerX, drag.pointerY, rotation);
        }
        float sw = Core.scene.getWidth(), sh = Core.scene.getHeight();
        int w = Math.min(placement.panelWidth(), (int) (sw / Scl.scl()) - 8);
        float panelCeiling = placement.leftHudCeiling(Scl.scl(w), sh);
        float tabPad = Math.round(Scl.scl(4f));
        float tabCeiling = placement.leftHudCeiling(tab.getWidth() + tabPad, sh);
        boolean showPlan = renderer.planRequested();
        boolean showOverlay = renderer.visible();
        int h = (int) (panelCeiling / Scl.scl());
        var layout = HeatmapGenerator.layout;
        if (anchor != null && (!anchor.equals(catalog.current()) || !showOverlay && catalog.draft == null)) {
            anchor = null;
            tools.palette = false;
        }
        if (aiming && (anchor == null || renderer.debug.active()))
            aim(false);
        int mode = ((w * 10000 + h) * 128) + (picking ? 1 : 0) + (tools.palette ? 2 : 0) + (anchor != null ? 4 : 0)
                + (renderer.debug.active() ? 8 : 0) + (renderer.debug.paired() ? 16 : 0) + (showPlan ? 32 : 0)
                + (showOverlay ? 64 : 0);
        var rates = layout.evaluation == null ? null : layout.evaluation.displayed;
        // Replacing the widget on each build event restarts its tooltip.
        boolean rebuild = last != layout || rates != lastRates || mode != state;
        if (!rebuild && version != HeatmapGenerator.changeVersion()) {
            version = HeatmapGenerator.changeVersion();
            if (showPlan && layout.plan != null) {
                sidebar.refreshDetails(tools.refresh(layout));
            }
        }
        // The pressed widget owns the release listener until the gesture ends.
        if (rebuild && (selectVein == null || !selectVein.isPressed()) && !Core.input.keyDown(KeyCode.mouseLeft)) {
            lastRates = rates;
            last = layout;
            state = mode;
            version = HeatmapGenerator.changeVersion();
            sidebar.buildPanel(w, h, tools.reset(layout, showPlan), showPlan);
            toolbar.clearChildren();
            if (anchor != null) {
                tools.build(toolbar);
                toolbar.pack();
            }
        }
        slide = Mathf.approach(slide, expanded ? 1 : 0, Time.delta / 13f);
        float fraction = Interp.smoother.apply(slide);
        panel.visible = slide > 0 && h >= 170 + (renderer.debug.paired() ? MiningPanel.caseRowHeight : 0);
        panel.setHeight(Math.round(panelCeiling));
        panel.setPosition(Math.round((fraction - 1) * panel.getWidth()), 0);
        float reveal = 1f - Interp.smoother.apply(Math.min(1f, slide * 2f));
        tab.visible = reveal > 0 && tabCeiling >= tab.getHeight() + tabPad;
        tab.setPosition(Math.round(reveal * (tab.getWidth() + tabPad) - tab.getWidth()),
                Math.round(tabCeiling - tab.getHeight() - reveal * tabPad));
        toolbar.visible = anchor != null && !drag.draggingBelt && !aiming && !renderer.debug.active();
        placement.positionToolbar(toolbar, sw, sh);
        tools.update(layout, sw);
        HeatmapGenerator.inspecting = showPlan && showOverlay && !picking ? catalog.current() : null;
        HeatmapGenerator.hovering = null;
        renderer.mapFocus(null);
        renderer.hoverEdit = renderer.gesture == null ? null : hoverEdit;
        if (!picking && !aiming && renderer.visible() && renderer.gesture == null && !Core.scene.hasMouse()) {
            var tile = Vars.world.tileWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
            if (tile != null)
                renderer.mapFocus(renderer.outputAt(tile.x, tile.y));
            if (tile != null && showPlan && layout.editable() && !renderer.debug.active()
                    && Vars.control.input.block == null) {
                if (hoverLayout != layout || hoverTile != tile.pos()
                        || hoverVersion != HeatmapGenerator.changeVersion()) {
                    hoverLayout = layout;
                    hoverTile = tile.pos();
                    hoverVersion = HeatmapGenerator.changeVersion();
                    hoverEdit = mod.mining.ConveyorEdit.begin(layout, tile.x, tile.y, false);
                }
                renderer.hoverEdit = hoverEdit;
            }
        }
        boolean hover = false;
        if (picking && available() && !Core.scene.hasMouse()) {
            var point = Core.input.mouseWorld();
            var tile = Vars.world.tileWorld(point.x, point.y);
            if (tile != null)
                for (var e : catalog.entries())
                    if (e.tiles.contains(tile.y * Vars.world.width() + tile.x)) {
                        HeatmapGenerator.hovering = e.key;
                        HeatmapGenerator.hoverTile = tile.y * Vars.world.width() + tile.x;
                        hover = true;
                        break;
                    }
        }
        if (aiming) {
            renderer.hover = null;
            if (available() && !Core.scene.hasMouse())
                preview(Core.input.mouseX(), Core.input.mouseY());
            HeatmapGenerator.destinationHover = renderer.hover != null && renderer.legal
                    && renderer.hover.building != null ? renderer.hover : null;
            HeatmapGenerator.destinationExits = renderer.pinnedExits();
        }
        setMiningCursor(hover || renderer.hover != null);
    }

    private final PlannerCursor cursor = new PlannerCursor();

    private void setMiningCursor(boolean hover) {
        cursor.set(hover, aiming);
    }
}
