package mod.ui;

import arc.Core;
import arc.Events;
import arc.input.*;
import arc.scene.event.Touchable;
import arc.scene.ui.layout.*;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.style.TextureRegionDrawable;
import arc.math.Mathf;
import arc.math.Interp;
import arc.util.Time;
import mindustry.graphics.Pal;
import mindustry.world.blocks.production.Drill;
import mindustry.game.EventType.*;
import mod.HeatmapGenerator;
import static mod.HeatmapGenerator.catalog;

public class GameGUI implements InputProcessor {
    // Copy native styles once, leaving foreground and hover feedback untouched.
    private static arc.scene.style.Drawable soften(arc.scene.style.Drawable background) {
        var tint = new arc.graphics.Color(1f, 1f, 1f, .8f);
        if (background instanceof arc.scene.style.NinePatchDrawable patch)
            return patch.tint(tint);
        if (background instanceof TextureRegionDrawable image)
            return image.tint(tint);
        return background;
    }

    private static class Buttons {
        static final arc.scene.ui.ImageButton.ImageButtonStyle icon = new arc.scene.ui.ImageButton.ImageButtonStyle(
                Styles.defaulti);
        static final arc.scene.ui.TextButton.TextButtonStyle text = new arc.scene.ui.TextButton.TextButtonStyle(
                Styles.defaultt);
        static final arc.scene.ui.ImageButton.ImageButtonStyle toggle;
        static {
            icon.up = soften(icon.up);
            text.up = soften(text.up);
            toggle = new arc.scene.ui.ImageButton.ImageButtonStyle(icon);
            toggle.checked = soften(mindustry.gen.Tex.buttonDown);
            toggle.imageCheckedColor = null;
        }
    }

    private final PlacementRenderer renderer = new PlacementRenderer();
    private final PlanBrowser browser = new PlanBrowser(renderer);
    private Table root, panel, tab, toolbar, drillMenu, branchMenu;
    private boolean draggingBelt;
    private int downX, downY;
    private mod.planning.layout.ProductionGraph.Link tappedOutput;

    private final arc.func.Boolp editingLock = () -> renderer.gesture != null && branchMenu == null
            && root != null && !Vars.state.isMenu() && !mod.TileDetection.pvp();
    private mindustry.input.InputHandler lockedInput;

    private void cancelBelt() {
        if (branchMenu != null)
            branchMenu.remove();
        orienting = false;
        branchMenu = null;
        renderer.gesture = renderer.displayed = pressedEdit = null;
        axis = 0;
        wheelDirection = false;
        tappedOutput = null;
        draggingBelt = false;
    }

    private void acceptBelt(mindustry.world.Block device) {
        var edit = renderer.gesture;
        cancelBelt();
        if (edit == null)
            return;
        boolean accepted = HeatmapGenerator.applyEdit(edit.base, edit.finish(device));
        renderer.debug.record(device == null ? "route" : device.name, Core.input.mouseX(), Core.input.mouseY(),
                accepted ? "applied" : "changed-or-blocked");
        if (!accepted)
            PlannerNotice.show("Route changed or blocked", 2f);
    }

    private boolean orienting, wheelDirection;

    private void confirmDirection() {
        orienting = false;
        branchMenu.remove();
        branchMenu = null;
        if (renderer.gesture.branch)
            chooseBranch();
        else
            acceptBelt(null);
    }

    private void chooseDirection() {
        var edit = renderer.gesture;
        var drop = edit.target();
        orienting = true;
        branchMenu = new Table();
        branchMenu.setSize(Scl.scl(144), Scl.scl(144));
        var symbols = new String[] { ">", "^", "<", "v" };
        for (int i = 0; i <= 4; i++) {
            var option = i == 4 ? drop : new mod.planning.Delivery(null, drop.x, drop.y, i);
            arc.scene.ui.Button button = i == 4 ? new arc.scene.ui.Button(Buttons.icon) {
                @Override
                public void draw() {
                    super.draw();
                    float cx = x + getWidth() / 2, cy = y + getHeight() / 2;
                    arc.graphics.g2d.Draw.color(isDisabled() ? arc.graphics.Color.gray : arc.graphics.Color.white);
                    arc.graphics.g2d.Lines.stroke(Scl.scl(2));
                    arc.graphics.g2d.Lines.circle(cx, cy, Scl.scl(9));
                    arc.graphics.g2d.Fill.circle(cx, cy, Scl.scl(4));
                    arc.graphics.g2d.Draw.reset();
                }
            } : new arc.scene.ui.TextButton(symbols[i], Buttons.text);
            button.setDisabled(!edit.preview(option));
            button.setSize(Scl.scl(44), Scl.scl(44));
            button.setPosition(Scl.scl(50), Scl.scl(50));
            branchMenu.addChild(button);
            if (i != 4)
                button.actions(arc.scene.actions.Actions.moveBy(Scl.scl(48) * arc.math.geom.Geometry.d4x(i),
                        Scl.scl(48) * arc.math.geom.Geometry.d4y(i), .13f, arc.math.Interp.pow2Out));
            button.hovered(() -> {
                if (!button.isDisabled())
                    renderer.gesture.preview(option);
            });
            button.clicked(() -> {
                if (!button.isDisabled() && renderer.gesture.preview(option))
                    confirmDirection();
            });
        }
        edit.preview(drop);
        root.addChild(branchMenu);
        positionBranch();
    }

    private boolean filtering;

    private void chooseFilter(mindustry.world.Block block) {
        var menu = new mindustry.ui.dialogs.BaseDialog(block.localizedName);
        int count = 0;
        for (var item : Vars.content.items()) {
            if (!item.unlockedNow() || item.hidden)
                continue;
            menu.cont.button(new TextureRegionDrawable(item.uiIcon), Buttons.icon, 28, () -> {
                menu.hide();
                if (renderer.gesture != null) {
                    renderer.gesture.filter = item;
                    acceptBelt(block);
                }
            }).size(48).tooltip(item.localizedName);
            if (++count % 6 == 0)
                menu.cont.row();
        }
        menu.addCloseButton();
        filtering = true;
        menu.hidden(() -> filtering = false);
        menu.show();
    }

    private void chooseBranch() {
        branchMenu = new Table(Styles.black6);
        branchMenu.margin(4);
        for (var block : renderer.gesture.devices()) {
            String tip = block.localizedName;
            if (block instanceof mindustry.world.blocks.distribution.Sorter)
                tip += "   Choose filter";
            else if (block == mindustry.content.Blocks.overflowGate)
                tip += "   Forward first";
            else if (block == mindustry.content.Blocks.underflowGate)
                tip += "   Sides first";
            branchMenu.button(new TextureRegionDrawable(block.uiIcon), Buttons.icon, 25, () -> {
                if (block instanceof mindustry.world.blocks.distribution.Sorter)
                    chooseFilter(block);
                else
                    acceptBelt(block);
            })
                    .size(42).tooltip(tip);
        }
        branchMenu.button(Icon.cancel, Buttons.icon, 16, this::cancelBelt).size(42).tooltip("Cancel branch");
        branchMenu.pack();
        root.addChild(branchMenu);
        positionBranch();
    }

    private void positionBranch() {
        if (orienting) {
            var drop = renderer.gesture.target();
            var center = Core.camera.project(drop.x * Vars.tilesize, drop.y * Vars.tilesize);
            branchMenu.setPosition(center.x, center.y, arc.util.Align.center);
            return;
        }
        var e = renderer.gesture.origin;
        var pt = Core.camera.project(e.x * Vars.tilesize, e.y * Vars.tilesize);
        float above = pt.y + Scl.scl(24), below = pt.y - Scl.scl(24) - branchMenu.getHeight();
        boolean upward = renderer.gesture.path().get(0)[3] > e.y;
        float y = upward && below >= 0 || above + branchMenu.getHeight() > Core.scene.getHeight() ? below : above;
        branchMenu.setPosition(Mathf.clamp(pt.x - branchMenu.getWidth() / 2, 0,
                Math.max(0, Core.scene.getWidth() - branchMenu.getWidth())), Math.max(0, y));
    }

    private mod.mining.ConveyorEdit pressedEdit;
    private Table hints;
    private int axis, pointerX, pointerY;

    private void dragBelt(int x, int y) {
        pointerX = x;
        pointerY = y;
        if (!draggingBelt && Mathf.len(x - downX, y - downY) < Scl.scl(5))
            return;
        draggingBelt = true;
        var edit = renderer.gesture;
        var dest = Core.scene.hasMouse(x, y) ? null : destinationAt(x, y, edit.endpoint || edit.branch);
        if (!edit.endpoint && !edit.branch && !edit.output() && pressedEdit != null) {
            var start = pressedEdit.origin;
            var corner = pressedEdit.corner();
            int dx = Math.abs(x - downX), dy = Math.abs(y - downY);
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
            if (edit != pressedEdit && edit.origin == link && edit.slide == !waypoint
                    && edit.restricted == strict && java.util.Objects.equals(dest, edit.target()))
                return;
            // Keep the last drawn candidate immutable until another frame replaces it.
            if (edit == pressedEdit || edit == renderer.displayed || edit.origin != link
                    || edit.slide != !waypoint || edit.restricted != strict) {
                edit = mod.mining.ConveyorEdit.begin(pressedEdit.base, link.x, link.y, false);
                if (edit == null) {
                    cancelBelt();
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

    @Override
    public boolean touchDragged(int x, int y, int pointer) {
        if (pointer != 0 || renderer.gesture == null || branchMenu != null)
            return false;
        var previous = renderer.gesture.target();
        dragBelt(x, y);
        if (renderer.gesture != null && !java.util.Objects.equals(previous, renderer.gesture.target()))
            renderer.debug.record("drag", x, y, "preview");
        return true;
    }

    private arc.scene.ui.ImageButton drillButton;
    private boolean miningCursor;
    private arc.Graphics.Cursor pickaxe, previousArrow, previousDrill;
    private String anchor, savedAnchor;

    private void toggleToolbar() {
        palette = false;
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
            // Recover a clipped toolbar only on explicit request.
            var player = Core.camera.project(Vars.player.x, Vars.player.y);
            float sw = Core.scene.getWidth(), sh = Core.scene.getHeight();
            float x = Mathf.clamp(player.x, toolbar.getWidth() / 2, sw - toolbar.getWidth() / 2);
            float y = Mathf.clamp(player.y, toolbar.getHeight() / 2, sh - toolbar.getHeight() / 2);
            var point = Core.camera.unproject(x, y);
            worldX = point.x;
            worldY = point.y;
            moved = true;
        } else if (!key.equals(savedAnchor)) {
            worldX = Core.camera.position.x;
            worldY = Core.camera.position.y;
            moved = true;
        }
        anchor = savedAnchor = key;
    }

    private float worldX, worldY, slide, headerY = .7f;
    private boolean moved;
    private boolean draggingToolbar;
    private float dragCenterX, dragCenterY;
    private boolean palette, belts, aiming;
    private int rotation;
    private arc.Graphics.Cursor activeCursor;

    private mindustry.world.blocks.distribution.Conveyor belt() {
        return catalog.belt == null ? (mindustry.world.blocks.distribution.Conveyor) mindustry.content.Blocks.conveyor
                : catalog.belt;
    }

    private void aim(boolean on) {
        cancelBelt();
        setMiningCursor(false);
        renderer.hover = null;
        HeatmapGenerator.destinationHover = null;
        aiming = on;
        palette = belts = false;
        state = -1;
    }

    private mod.planning.Delivery destinationAt(int x, int y, boolean snap) {
        var pt = Core.input.mouseWorld(x, y);
        var tile = Vars.world.tileWorld(pt.x, pt.y);
        if (tile == null)
            return null;
        if (!snap)
            return new mod.planning.Delivery(null, tile.x, tile.y, 0);
        var b = tile.build;
        int u = tile.x, v = tile.y, dir = rotation;
        if (b != null) {
            float dx = (pt.x - b.x) / Vars.tilesize, dy = (pt.y - b.y) / Vars.tilesize;
            float radius = Math.max(Math.abs(dx), Math.abs(dy));
            if (radius < Math.min(.5f, b.block.size * .2f))
                dir = -1;
            else if (Math.abs(dx) >= Math.abs(dy)) {
                dir = dx > 0 ? 2 : 0;
                u = b.tileX() + b.block.sizeOffset + (dx > 0 ? b.block.size : -1);
            } else {
                dir = dy > 0 ? 3 : 1;
                v = b.tileY() + b.block.sizeOffset + (dy > 0 ? b.block.size : -1);
            }
        }
        if (b == null && dir >= 0) {
            var receiver = Vars.world.build(u + arc.math.geom.Geometry.d4x(dir), v + arc.math.geom.Geometry.d4y(dir));
            if (receiver instanceof mindustry.world.blocks.storage.StorageBlock.StorageBuild
                    || receiver != null && receiver.block instanceof mindustry.world.blocks.production.GenericCrafter)
                b = receiver;
        }
        return new mod.planning.Delivery(b, u, v, dir);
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
        if (draggingBelt && branchMenu == null && y != 0 && Core.input.ctrl() && available()
                && (renderer.gesture.endpoint || renderer.gesture.branch) && !Core.scene.hasMouse()) {
            var current = renderer.gesture.target();
            if (current != null && current.rotation >= 0)
                rotation = current.rotation;
            wheelDirection = true;
            rotation = Math.floorMod(rotation - (int) Math.signum(y), 4);
            dragBelt(Core.input.mouseX(), Core.input.mouseY());
            return true;
        }
        if (!aiming || y == 0 || !Core.input.ctrl() || !available() || Core.scene.hasMouse() || renderer.hover == null
                || renderer.hover.building != null)
            return false;
        rotation = Math.floorMod(rotation - (int) Math.signum(y), 4);
        return true;
    }

    private arc.scene.ui.Button selectVein;
    private long version;
    private boolean expanded, picking, held, clicked;
    private Object last, lastRates;
    private int state = -1;

    public GameGUI() {
        renderer.debug.mode = () -> (picking ? "pick"
                : aiming ? "aim"
                        : renderer.debug.active() ? "debug"
                                : orienting ? "rotate" : filtering ? "filter" : branchMenu != null ? "device" : "plan")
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
        palette = false;
        if (root != null)
            return;
        renderer.debug.installTooltip();
        root = new Table();
        root.setFillParent(true);
        root.touchable = Touchable.childrenOnly;
        panel = new Table(Styles.black3);
        panel.setClip(true);
        panel.touchable = Touchable.childrenOnly;
        headerY = Mathf.clamp(Core.settings.getFloat("coach-hammer-y", .7f));
        tab = new Table();
        tab.button(Icon.hammer, Buttons.icon, 28, () -> expanded = true).size(48).tooltip("Mining planner   Ctrl+P");
        tab.pack();
        draggable(tab);
        toolbar = new Table(Styles.black3);
        toolbar.margin(4);
        toolbar.touchable = Touchable.enabled;
        draggable(toolbar);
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
        hints.update(() -> {
            hints.visible = renderer.visible() && renderer.planRequested() && !renderer.debug.active()
                    && (renderer.gesture != null || renderer.hoverEdit != null) && branchMenu == null
                    && !PlannerNotice.visible() && !Core.scene.hasDialog();
            if (!hints.visible)
                return;
            hints.pack();
            hints.setPosition(Core.scene.getWidth() / 2f, Core.scene.getHeight() - Scl.scl(70), arc.util.Align.top);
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

    private void draggable(Table control) {
        control.addCaptureListener(new InputListener() {
            float startX, startY, originX, originY;
            boolean dragging;
            arc.scene.Element pressed;

            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                if (button != KeyCode.mouseLeft || pointer != 0)
                    return false;
                startX = event.stageX;
                startY = event.stageY;
                originX = control.x + control.getWidth() / 2;
                originY = control.y + control.getHeight() / 2;
                dragging = false;
                pressed = event.targetActor;
                while (pressed != null && pressed != control && !(pressed instanceof arc.scene.ui.Button))
                    pressed = pressed.parent;
                return true;
            }

            @Override
            public void touchDragged(InputEvent event, float x, float y, int pointer) {
                float dx = event.stageX - startX, dy = event.stageY - startY;
                if (!dragging) {
                    if (Mathf.len(dx, dy) < Scl.scl(5))
                        return;
                    dragging = true;
                    // Release only the child button, keeping this gesture's capture.
                    if (pressed != null && pressed != control)
                        Core.scene.cancelTouchFocus(pressed);
                }
                float sh = Core.scene.getHeight();
                if (control == tab) {
                    headerY = Mathf.clamp((originY + dy) / sh);
                } else {
                    draggingToolbar = true;
                    dragCenterX = originX + dx;
                    dragCenterY = originY + dy;
                }
            }

            @Override
            public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button) {
                if (control == tab && dragging)
                    Core.settings.put("coach-hammer-y", headerY);
                if (control != toolbar || !draggingToolbar || pointer != 0 || button != KeyCode.mouseLeft)
                    return;
                draggingToolbar = false;
                var point = Core.camera.unproject(dragCenterX, dragCenterY);
                worldX = point.x;
                worldY = point.y;
                moved = true;
            }
        });
    }

    private void remove() {
        cancelBelt();
        if (root == null)
            return;
        draggingToolbar = false;
        setMiningCursor(false);
        if (pickaxe != null) {
            pickaxe.dispose();
            pickaxe = null;
        }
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
                && !Core.scene.hasDialog()
                && !Core.scene.hasKeyboard();
    }

    private String planStatus() {
        return HeatmapGenerator.awaitingPlan() ? HeatmapGenerator.planningStage() : HeatmapGenerator.layout.status;
    }

    private String pickHint() {
        for (var block : Vars.content.blocks())
            if (block instanceof Drill && mod.mining.MiningDemand.available(block))
                return "Select ore on the map";
        return "No drill available. Check the tech tree and sector rules.";
    }

    private String editHint() {
        var e = renderer.gesture != null ? renderer.gesture : renderer.hoverEdit;
        if (e == null)
            return "";
        if (draggingBelt && e.changesManual())
            return "Changes previous edits     Ctrl+Z to undo";
        if (draggingBelt && e.target() != null && !e.unchanged() && e.path().isEmpty())
            return e.explanation();
        if (e.endpoint)
            return e.researchHint != null ? e.researchHint : "Drag to move destination";
        if (e.output())
            return "Drag diamond to move output     Click to select";
        if (e.branch)
            return "Drag to branch";
        if (draggingBelt && e.target() != null) {
            if (!e.slide)
                return "Routing through cursor     Release Alt to slide";
            if (e.restricted)
                return "Preserving corners     Release Shift to simplify";
            return "Moving segment     Shift to preserve corners     Alt to route through cursor";
        }
        String hint = mod.mining.ConveyorEdit.branchHint();
        return (e.corner() == null ? "Drag to move segment" : "Drag horizontally or vertically")
                + "     Shift to preserve corners\nAlt to route through cursor     "
                + (hint == null ? "Ctrl to branch" : hint);
    }

    private void pick() {
        aim(false);
        renderer.debug.close();
        anchor = null;
        palette = false;
        toolbar.visible = false;
        picking = !picking;
        if (picking)
            expanded = true;
        else
            setMiningCursor(false);
    }

    private boolean movementInput(KeyCode key) {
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
                && Core.input.ctrl()
                && (key == KeyCode.z || key == KeyCode.y))
            return HeatmapGenerator.history(key == KeyCode.y);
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
            palette = false;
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
                                        : HeatmapGenerator.awaitingPlan()
                                                ? "pending"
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
        if (aiming) {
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
                    mod.ui.PlannerNotice.show("Choose a clear output tile or compatible input", 2f);
            } else
                return false;
            return true;
        }
        var layout = HeatmapGenerator.layout;
        if (!picking && renderer.planRequested() && !renderer.debug.active() && renderer.visible() && layout.editable()
                && (button == KeyCode.mouseLeft || button == KeyCode.mouseRight)
                && (!movementInput(button) || Core.input.alt())) {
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
            if (button == KeyCode.mouseLeft && pointer == 0 && tile != null && Vars.control.input.block == null
                    && !HeatmapGenerator.awaitingPlan()) {
                renderer.gesture = mod.mining.ConveyorEdit.begin(layout, tile.x, tile.y, Core.input.ctrl());
                if (renderer.gesture != null) {
                    if (renderer.gesture.branch && mod.mining.ConveyorEdit.branchHint() != null) {
                        PlannerNotice.show(mod.mining.ConveyorEdit.branchHint(), 2f);
                        cancelBelt();
                        clicked = true;
                        return true;
                    }
                    renderer.displayed = null;
                    pressedEdit = renderer.gesture;
                    renderer.gesture.slide = !Core.input.alt();
                    axis = 0;
                    downX = x;
                    downY = y;
                    tappedOutput = renderer.outputAt(tile.x, tile.y);
                    return true;
                }
            }
            if (Vars.control.input.block != null)
                return false;
            for (var o : layout.graph().outputs)
                if (tile != null && o.exit == renderer.outputAt(tile.x, tile.y)) {
                    if (button == KeyCode.mouseRight)
                        disconnect(layout, o.exit);
                    else
                        renderer.pin(o.exit);
                    clicked = button == KeyCode.mouseLeft;
                    return true;
                }
        }
        if (!picking && anchor == null)
            return false;
        if (button == KeyCode.mouseRight) {
            picking = false;
            setMiningCursor(false);
            anchor = null;
            palette = false;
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
                moved = false;
                worldX = point.x;
                worldY = point.y;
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
        if (pointer == 0 && renderer.gesture != null && branchMenu == null && button == KeyCode.mouseLeft) {
            if (!available() || !refreshGesture()) {
                renderer.debug.record("up", x, y, "cancelled");
                cancelBelt();
                return true;
            }
            var edit = renderer.gesture;
            if (edit.endpoint || edit.branch || edit.output())
                dragBelt(x, y);
            else if (draggingBelt) {
                var shown = renderer.displayed;
                if (shown == null || shown == pressedEdit || !shown.current() || edit == pressedEdit
                        || edit.unchanged() || Core.scene.hasMouse(x, y)) {
                    cancelBelt();
                    return true;
                }
                renderer.gesture = edit = shown;
            }
            renderer.debug.record("up", x, y, draggingBelt ? "drop" : "tap");
            if (!draggingBelt) {
                if (tappedOutput != null)
                    renderer.pin(tappedOutput);
                cancelBelt();
            } else if (edit.path().isEmpty()) {
                if (!edit.unchanged())
                    PlannerNotice.show(edit.explanation(), 2f);
                cancelBelt();
            } else if ((edit.endpoint || edit.branch) && edit.target().building == null)
                chooseDirection();
            else if (edit.branch)
                chooseBranch();
            else
                acceptBelt(null);
            return true;
        }
        if (!clicked || button != KeyCode.mouseLeft)
            return false;
        clicked = false;
        return true;
    }

    private final java.util.Map<mindustry.type.Item, Integer> costs = new java.util.LinkedHashMap<>();

    private String increase(mod.mining.MiningLayout layout) {
        var g = layout.input;
        if (g == null || g.unitRate <= 0)
            return "";
        int supplied = 0;
        for (int[] d : layout.drills) {
            int p = (d[1] + g.offset - g.bottom) * g.width + d[0] + g.offset - g.left;
            if (g.connected[p])
                supplied += g.score[p];
        }
        if (Float.isFinite(layout.baseline) && !layout.simulated())
            return "[lightgray]Existing network";
        float rate = Math.max(0,
                outputRate(layout) - (Float.isFinite(layout.baseline) ? layout.baseline : supplied * g.unitRate));
        return (layout.simulated() ? "[lightgray]Sim. " : "[lightgray]Est. ") + "[green]+" + FlowLabels.number(rate)
                + "[]/s[]";
    }

    private static float outputRate(mod.mining.MiningLayout layout) {
        if (!layout.reserved.isEmpty() && layout.connectedCount() == 0)
            return 0;
        if (layout.evaluation == null || layout.evaluation.displayed == null || !layout.editable())
            return Math.max(0, layout.coverage * layout.input.unitRate - layout.overload);
        if (Double.isFinite(layout.evaluation.received))
            return Math.min((float) layout.evaluation.received, layout.coverage * layout.input.unitRate);
        float total = 0;
        if (!layout.terminals.isEmpty() && layout.evaluation.values != null) {
            // A branch taken upstream of the handoff does not pass its output meter.
            var ends = new java.util.HashSet<Integer>();
            for (var a : layout.links)
                if (a[4] != 0)
                    ends.add(arc.math.geom.Point2.pack(a[0], a[1]));
            for (var group : java.util.Arrays.asList(layout.graph().collection, layout.graph().delivery))
                for (var e : group)
                    if (ends.contains(arc.math.geom.Point2.pack(e.x, e.y)))
                        total += layout.evaluation.values.getOrDefault(e, 0f);
            return Math.min(total, layout.coverage * layout.input.unitRate);
        }
        for (var output : layout.graph().outputs)
            if (layout.connected(output.exit))
                total += flow(layout, output.exit);
        return total;
    }

    private String details(mod.mining.MiningLayout layout) {
        int drills = 0, belts = 0, bridges = 0, crossings = 0;
        for (var step : layout.plan.steps) {
            if (step.check(Vars.player.team()) != mod.planning.PlanStep.State.OPEN)
                continue;
            if (step.block instanceof Drill)
                drills++;
            else if (step.block == mindustry.content.Blocks.itemBridge)
                bridges++;
            else if (step.block == mindustry.content.Blocks.junction)
                crossings++;
            else if (step.block instanceof mindustry.world.blocks.distribution.Conveyor)
                belts++;
        }
        costs.putAll(layout.plan.materials());
        StringBuilder text = new StringBuilder();
        for (var entry : catalog.entries())
            if (entry.key.equals(layout.key()))
                text.append("[accent]").append(entry.name).append("[]    ").append(
                        anchor == null ? layout.coverage + "/" + layout.total + " ore" : layout.drill.localizedName)
                        .append("\n");
        if (anchor == null && !layout.transport)
            text.append(drills).append(" drills  ");
        text.append(belts).append(" belts");
        if (bridges > 0)
            text.append("  ").append(bridges).append(" bridges");
        if (crossings > 0)
            text.append("  ").append(crossings).append(" junctions");
        if (!layout.deliveryOnly)
            for (var block : new java.util.LinkedHashSet<>(layout.devices.values()))
                text.append("\n[accent]").append(java.util.Collections.frequency(layout.devices.values(), block))
                        .append(" ").append(block.localizedName).append("[]");
        if (!costs.isEmpty()) {
            text.append("\n[lightgray]Total[]  ");
            costs.forEach((name, amount) -> text.append(amount).append(" ").append(name.localizedName).append("   "));
        }
        if (layout.editable()) {
            var graph = layout.graph();
            float potential = layout.coverage * layout.input.unitRate;
            float output = outputRate(layout);
            float unused = (Math.round(potential * 100) - Math.round(output * 100)) / 100f;
            text.append("\n[lightgray]Potential[] ").append(rate(potential))
                    .append(layout.simulated() ? "\n[lightgray]Simulated out[] " : "\n[lightgray]Estimated out[] ")
                    .append(rate(output));
            if (!layout.reserved.isEmpty())
                text.append("\n[lightgray]Active target[] ")
                        .append(rate(layout.activeTarget()));
            if (unused > 0 && (!layout.simulated() || potential - output > 2f / 120f + .00001f
                    || !layout.reserved.isEmpty())) {
                boolean limited = layout.connectedCount() < layout.minimumExports();
                text.append(limited ? "\n[lightgray]Remaining " : "\n[orange]Flow restricted ").append(rate(unused))
                        .append("[]");
            }
            text.append("\n[#68e6bc]Collection[] ").append(graph.collection.size()).append("   [#64bfff]Delivery[] ")
                    .append(graph.delivery.size());
            if (layout.destination != null || !layout.assignments.isEmpty() || !layout.terminals.isEmpty())
                text.append("\n[lightgray]Destination supply assumes demand[]");
        }

        return text.toString().trim();
    }

    private static final arc.graphics.Color flowColor = arc.graphics.Color.valueOf("389a87");

    private static float flow(mod.mining.MiningLayout layout, mod.planning.layout.ProductionGraph.Link e) {
        var estimate = layout.evaluation;
        return estimate == null || estimate.displayed == null ? e.flow : estimate.displayed.getOrDefault(e, e.flow);
    }

    private static String rate(float value) {
        return FlowLabels.number(value) + "/s";
    }

    private void move(int delta) {
        var current = HeatmapGenerator.layout;
        browser.showOverlay();
        HeatmapGenerator.variant(Math.floorMod(current.options.indexOf(current) + delta, current.options.size()));
    }

    private void arrow(Table row, TextureRegionDrawable icon, int delta) {
        var button = row.button(icon, Buttons.icon, 18, () -> move(delta)).size(42)
                .disabled(b -> HeatmapGenerator.layout.options.size() < 2).get();
        button.margin(0);
        button.getImageCell().pad(0).center();
        button.getImage().setAlign(arc.util.Align.center);
    }

    private String inactive(mod.mining.MiningLayout layout, mod.planning.layout.ProductionGraph.Link e) {
        return layout.forks.containsKey(arc.math.geom.Point2.pack(e.x, e.y)) ? "Merged" : "Available";
    }

    private String outputHint(mod.mining.MiningLayout layout, mod.planning.layout.ProductionGraph.Link e) {
        var d = layout.assignments.getOrDefault(arc.math.geom.Point2.pack(e.x, e.y), layout.destination);
        String target = !layout.connected(e) ? inactive(layout, e)
                : d == null ? "Core"
                        : (d.building == null ? "Tile" : d.building.block.localizedName) + "  " + d.x + ", " + d.y;
        return target + "\nClick to pin, Shift-click to group."
                + (layout.handEdited || layout.deliveryOnly || !layout.connected(e) ? ""
                        : "\nRight-click to disconnect.");
    }

    private void disconnect(mod.mining.MiningLayout layout, mod.planning.layout.ProductionGraph.Link e) {
        if (!layout.handEdited && !layout.deliveryOnly && layout.connected(e) && !aiming)
            HeatmapGenerator.edit(-1, layout.connectedCount() - 1, layout.destination,
                    java.util.Collections.singleton(arc.math.geom.Point2.pack(e.x, e.y)));
    }

    private void queue(boolean drills) {
        queue(drills, false);
    }

    private void queue(boolean drills, boolean collection) {
        palette = false;
        if (browser.queue(drills, collection)) {
            anchor = null;
            expanded = picking = true;
            renderer.debug.close();
        }
    }

    private arc.scene.ui.Button collectionButton, drillsButton;
    private Table costBox;
    private arc.scene.ui.Label planDetails;
    private final java.util.Map<mindustry.type.Item, arc.scene.ui.Label> costLabels = new java.util.LinkedHashMap<>();
    private boolean costDrills, costCollection;
    private arc.scene.ui.Button fewer, more, bridge;

    private void showCosts(java.util.Map<mindustry.type.Item, Integer> values) {
        if (costDrills == renderer.drillsOnly && costCollection == renderer.collectionOnly
                && costLabels.keySet().equals(values.keySet())) {
            values.forEach((item, count) -> costLabels.get(item).setText(count.toString()));
            return;
        }
        costDrills = renderer.drillsOnly;
        costCollection = renderer.collectionOnly;
        costLabels.clear();
        costBox.clearChildren();
        if (values.isEmpty())
            return;
        var row = new Table();
        row.add(renderer.drillsOnly ? "[lightgray]Drills"
                : renderer.collectionOnly
                        ? (HeatmapGenerator.layout.transport ? "[lightgray]Collection"
                                : "[lightgray]Drills + collection")
                        : "[lightgray]Cost")
                .padRight(8);
        for (var entry : values.entrySet()) {
            var item = entry.getKey();
            row.image(item.uiIcon).size(18).tooltip(item.localizedName);
            costLabels.put(item, row.add(String.valueOf(entry.getValue())).padLeft(3).padRight(7).get());
        }
        if (row.getPrefWidth() > Scl.scl(388))
            costBox.pane(row).grow().get().setScrollingDisabled(false, true);
        else
            costBox.add(row);
    }

    private void previewSubset(mod.mining.MiningLayout layout) {
        boolean enabled = toolbar.visible && costBox != null && layout.plan != null && renderer.visible() && !picking;
        boolean drills = enabled && drillsButton != null && drillsButton.isOver();
        boolean collect = enabled && collectionButton != null && collectionButton.isOver();
        if (renderer.drillsOnly == drills && renderer.collectionOnly == collect)
            return;
        renderer.drillsOnly = drills;
        renderer.collectionOnly = collect;
        if (costBox != null && layout.plan != null)
            showCosts(drills || collect ? layout.subset(drills, collect).materials() : costs);
    }

    private void controls(Table t, boolean floating) {
        var layout = HeatmapGenerator.layout;
        var drill = layout.drill == null ? HeatmapGenerator.drillType() : layout.drill;
        int outputs = layout.editable() ? layout.connectedCount() : 0;
        int minimum = layout.editable() ? layout.exports() : 0;
        if (palette && belts) {
            for (var b : new mindustry.world.Block[] { mindustry.content.Blocks.conveyor,
                    mindustry.content.Blocks.titaniumConveyor })
                if (mod.mining.MiningDemand.available(b))
                    drillMenu.button(new TextureRegionDrawable(b.uiIcon), Buttons.toggle, 26, () -> {
                        palette = false;
                        catalog.belt = (mindustry.world.blocks.distribution.Conveyor) b;
                        HeatmapGenerator.refreshSelection();
                    }).checked(b == belt()).size(46).tooltip(b.localizedName);
        } else if (palette && !layout.transport) {
            drillMenu.table(row -> {
                int count = 0;
                for (var b : Vars.content.blocks()) {
                    if (!(b instanceof Drill candidate) || !mod.mining.MiningDemand.available(candidate)
                            || !layout.supports(candidate))
                        continue;
                    if (count++ % 5 == 0 && count > 1)
                        row.row();
                    row.button(new TextureRegionDrawable(b.uiIcon), Buttons.toggle, 26, () -> {
                        palette = false;
                        browser.showOverlay();
                        HeatmapGenerator.chooseDrill((Drill) b);
                    }).checked(b == drill).size(46).tooltip(b.localizedName);
                }
            }).row();
        }
        t.table(row -> {
            row.defaults().pad(2).height(42);
            drillButton = row.button(new TextureRegionDrawable(drill.uiIcon), Buttons.icon, 26, () -> {
                palette = !palette || belts;

                belts = false;
                state = -1;
            }).width(44).disabled(b -> layout.transport).tooltip(layout.transport ? "Drills fixed" : "Change drill")
                    .get();
            if (floating) {
                var button = row.button(new TextureRegionDrawable(belt().uiIcon), Buttons.icon, 26, () -> {
                    palette = !palette || !belts;

                    belts = true;
                    state = -1;
                }).width(44).disabled(b -> layout.deliveryOnly).tooltip("Change conveyor").get();
                if (belts)
                    drillButton = button;
            }
            arrow(row, Icon.leftOpen, -1);
            row.table(Styles.black3,
                    number -> number
                            .add(layout.plan == null ? "-"
                                    : "[accent]" + (layout.options.indexOf(layout) + 1) + "[] / "
                                            + layout.options.size())
                            .width(floating ? 68 : 112).labelAlign(arc.util.Align.center))
                    .height(42);
            arrow(row, Icon.rightOpen, 1);
            bridge = row.button(new TextureRegionDrawable(mindustry.content.Blocks.itemBridge.uiIcon), Buttons.toggle,
                    26, () -> {
                        catalog.bridges = !catalog.bridges;
                        if (layout.transport)
                            HeatmapGenerator.refreshSelection();
                        else
                            catalog.select(catalog.current());
                    }).checked(catalog.bridges).disabled(b -> layout.deliveryOnly).width(44)
                    .tooltip(catalog.bridges ? "Use bridges" : "No new bridges").get();
            if (floating)
                row.button(Icon.effect, Buttons.toggle, 23, () -> {
                    aim(true);
                    String click = movementInput(KeyCode.mouseLeft) ? "Alt+Click" : "Click";
                    int pinned = renderer.pinnedExits().size();
                    String target = pinned > 1 ? "building for " + pinned + " outputs"
                            : pinned == 1 ? "destination for pinned output" : "destination";
                    mod.ui.PlannerNotice.show(click + " to pick " + target + "   Ctrl+Scroll to rotate   Esc to cancel",
                            3f);
                }).checked(b -> aiming || catalog.delivery != null || !layout.assignments.isEmpty()).width(44)
                        .disabled(b -> layout.handEdited)
                        .tooltip(layout.handEdited ? "Drag the last belt to move its destination"
                                : "Choose destination for a pinned output or all connected outputs");
            if (floating)
                row.button(Icon.cancel, Buttons.icon, 16, () -> {
                    anchor = null;
                    palette = false;
                }).width(40);
        }).row();
        if (floating && !layout.deliveryOnly && minimum > 0)
            t.table(row -> {
                row.defaults().height(36).pad(2);
                row.button(Icon.refreshSmall, Buttons.icon, 15, () -> {
                    if (!HeatmapGenerator.resetPlan())
                        PlannerNotice.show("Original layout no longer fits", 2f);
                }).size(36).disabled(b -> !HeatmapGenerator.canReset()).tooltip("Reset plan   Ctrl+Z to undo");
                fewer = row.button("-", Buttons.text, () -> HeatmapGenerator.edit(-1, outputs - 1, layout.destination))
                        .width(38).disabled(b -> layout.handEdited || outputs <= 0).get();
                row.add("Connected   [accent]" + outputs + "[] / " + minimum).width(194)
                        .labelAlign(arc.util.Align.center);
                more = row.button("+", Buttons.text, () -> HeatmapGenerator.edit(-1, outputs + 1, layout.destination))
                        .width(38).disabled(b -> layout.handEdited || outputs >= minimum).get();
                row.add().size(36);
            }).row();
        if (floating && !layout.deliveryOnly && catalog.modular)
            t.table(row -> {
                row.button("-", Buttons.text, () -> {
                    catalog.lanes--;
                    HeatmapGenerator.refreshSelection();
                }).size(36).disabled(b -> catalog.lanes <= 1 || layout.transport);
                row.add(catalog.lanes + (catalog.lanes == 1 ? " full belt" : " full belts")).width(210)
                        .labelAlign(arc.util.Align.center);
                row.button("+", Buttons.text, () -> {
                    catalog.lanes++;
                    HeatmapGenerator.refreshSelection();
                }).size(36).disabled(b -> layout.transport || catalog.lanes >= 4);
            }).row();
        if (floating) {
            if (layout.plan != null) {
                String summary = layout.deliveryOnly ? "Delivery   Collection fixed"
                        : layout.transport ? "Transport   " + layout.drills.size() + " fixed drills"
                                : (layout.lanes > 0 ? layout.coverage : layout.coverage + "/" + layout.total)
                                        + " ore   [lightgray]" + layout.drills.size() + " drills";
                t.table(Styles.black3, info -> info.add(summary).growX().labelAlign(arc.util.Align.center)
                        .pad(5).ellipsis(true)).width(388).height(30).pad(2).row();
            }

            t.table(Styles.black3, cost -> {
                costBox = cost;
                costLabels.clear();
                showCosts(costs);
            }).width(388).height(30).pad(2).row();
        }
        if (floating && !layout.deliveryOnly && outputs > 0 && !layout.graph().delivery.isEmpty()) {
            collectionButton = t
                    .button(layout.transport ? "Queue collection" : "Drills + collection", Buttons.text,
                            () -> queue(false, true))
                    .height(38).width(388)
                    .disabled(b -> !renderer.visible() || picking || HeatmapGenerator.awaitingPlan()).get();
            t.row();
        }
        t.table(actions -> {
            actions.defaults().pad(2);
            if (layout.transport) {
                boolean paused = minimum > 0 && outputs == 0;
                actions.button(layout.deliveryOnly ? paused ? "Choose destination" : "[accent]Queue delivery"
                        : paused ? "[accent]Queue collection" : "[accent]Queue transport", Buttons.text, () -> {
                            if (layout.deliveryOnly && paused)
                                aim(true);
                            else
                                queue(false, paused);
                        }).height(46).width(floating ? 388 : 296).disabled(b -> layout.plan == null
                                || !renderer.visible() || picking || HeatmapGenerator.awaitingPlan());
                return;
            }
            actions.button(minimum > 0 && outputs == 0 ? "[accent]Queue collection" : "[accent]Queue plan",
                    Buttons.text, () -> queue(false, minimum > 0 && outputs == 0)).height(46)
                    .width(floating ? 192 : 146).disabled(b -> layout.plan == null || !renderer.visible() || picking
                            || HeatmapGenerator.awaitingPlan())
                    .get();
            drillsButton = actions.button("Drills only", Buttons.text, () -> queue(true)).height(46)
                    .width(floating ? 192 : 146).disabled(b -> layout.plan == null || !renderer.visible() || picking
                            || HeatmapGenerator.awaitingPlan())
                    .get();
        }).row();
    }

    private static final int caseRowHeight = 46 + 2 * 6;

    private void buildPanel(int w, int h, String summary, boolean showPlan) {
        panel.clearChildren();
        planDetails = null;
        panel.margin(8);
        panel.table(header -> {

            var grip = header.table(Styles.black3, t -> {
                t.image(Icon.hammerSmall).size(20).padLeft(10);
                t.add("[accent]Mining planner").left().growX().padLeft(10);
            }).growX().height(40).get();
            grip.touchable = Touchable.enabled;
            grip.addListener(new InputListener() {
                float offset;

                public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                    offset = event.stageY - panel.y - panel.getHeight() + Scl.scl(28);
                    return button == KeyCode.mouseLeft;
                }

                public void touchDragged(InputEvent event, float x, float y, int pointer) {
                    headerY = Mathf.clamp(event.stageY - offset, panel.getHeight() - Scl.scl(28),
                            Core.scene.getHeight() - Scl.scl(28)) / Core.scene.getHeight();
                }

                public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button) {
                    Core.settings.put("coach-hammer-y", headerY);
                }
            });
            header.button(Icon.cancel, Buttons.icon, 19, () -> {
                expanded = false;
                renderer.debug.close();
                if (anchor == null)
                    palette = false;
            }).size(40).padLeft(4);
        }).growX().row();
        panel.image().color(Pal.accent).height(2).growX().padTop(4).row();
        var body = panel.pane(t -> {
            t.top().defaults().padTop(5);
            if (renderer.debug.active()) {
                t.table(row -> renderer.debug.navigation(row, w - 24)).row();
            } else {
                selectVein = t
                        .button(picking ? "[accent]Click a vein   []Esc to cancel" : "Select vein   [lightgray]Ctrl+P",
                                Icon.hammerSmall, Buttons.text, this::pick)
                        .growX().height(40).get();
                t.row();
                var layout = HeatmapGenerator.layout;
                if (picking) {
                    t.label(this::pickHint).wrap().width(w - 32).left().pad(5).row();
                } else if (showPlan) {
                    if (layout.plan != null && (!layout.plan.steps.isEmpty() || layout.deliveryOnly)) {
                        t.table(Styles.black3,
                                label -> label
                                        .add("[lightgray]"
                                                + (layout.options.size() > 1 && layout.options.get(0) == layout
                                                        ? "Recommended"
                                                        : "Recommended".equals(layout.strategy)
                                                                && layout.options.size() > 1 ? "Original layout"
                                                                        : layout.strategy)
                                                + "[]" + ("   " + increase(layout)))
                                        .pad(5).left().growX())
                                .growX().row();
                        t.table(Styles.black3,
                                info -> planDetails = info.add(summary).wrap().width(w - 32).pad(8).left().get())
                                .growX()
                                .row();
                        if (layout.editable()) {
                            t.label(() -> layout.evaluation != null && !layout.evaluation.finished
                                    ? "[lightgray]Calculating flow..."
                                    : layout.simulated() ? "[lightgray]Simulated belt flow"
                                            : "[lightgray]~ Estimated belt flow")
                                    .left().row();
                            int number = 0;
                            for (var o : layout.graph().outputs) {
                                if (o.exit.kind < 0)
                                    continue;
                                int index = ++number;
                                t.table(Styles.black3, row -> {
                                    row.add("[lightgray]Out " + index).width(62).left();
                                    row.add(new mindustry.ui.Bar(
                                            () -> !layout.connected(o.exit) ? inactive(layout, o.exit)
                                                    : FlowLabels.reading(layout, o.exit, flow(layout, o.exit)) + " / "
                                                            + rate(o.exit.capacity),
                                            () -> renderer.highlighted(o.exit) ? arc.graphics.Color.gold : flowColor,
                                            () -> !layout.connected(o.exit) ? 0f
                                                    : arc.math.Mathf.clamp(
                                                            flow(layout, o.exit) / Math.max(.001f, o.exit.capacity))))
                                            .height(22).growX();
                                    row.clicked(() -> renderer.pin(o.exit));
                                    row.clicked(KeyCode.mouseRight, () -> disconnect(layout, o.exit));
                                    row.hovered(() -> renderer.focus(o.exit, true));
                                    row.exited(() -> renderer.focus(o.exit, false));
                                }).tooltip(outputHint(layout, o.exit)).padTop(2).growX().row();
                            }
                        }
                    } else
                        t.table(Styles.black3, info -> info.label(this::planStatus).wrap().width(w - 32).pad(8)).left()
                                .row();

                }
            }
        }).height(h - 112 - (renderer.debug.paired() ? caseRowHeight : 0)).growX().get();
        body.setScrollingDisabled(true, false);
        body.setFadeScrollBars(true);
        panel.row();
        // Case actions remain available after closing the trace viewer.
        if (renderer.debug.paired())
            panel.table(renderer.debug::pairControls).height(46).padTop(6).padBottom(6).growX().row();
        panel.image().color(arc.graphics.Color.gray).height(1).growX().row();
        panel.table(row -> {
            row.defaults().pad(2);
            row.button(Icon.listSmall, Buttons.icon, () -> {
                anchor = null;
                picking = false;
                browser.open();
            }).tooltip("Browse mining sites").size(40);
            row.button(renderer.visible() ? Icon.eyeSmall : Icon.eyeOffSmall, Buttons.icon, renderer::toggle)
                    .tooltip(renderer.visible() ? "Hide the plan overlay" : "Show the plan overlay").size(40);
            renderer.debug.toggleButton(row, Buttons.toggle);
            row.button("Tools", mindustry.ui.Styles.togglet, this::toggleToolbar)
                    .checked(b -> anchor != null && !renderer.debug.active())
                    .disabled(b -> HeatmapGenerator.layout.plan == null || HeatmapGenerator.layout.key() == null)
                    .tooltip("Show or hide editing tools.\nBring offscreen tools back to your unit.")
                    .minWidth(0).height(40).growX();
            row.button("Dismiss", Buttons.text, () -> catalog.dismiss(catalog.current())).disabled(b -> !showPlan)
                    .tooltip("Dismiss this recommendation").minWidth(0).height(40).growX();
        }).growX().row();
        panel.setSize(Scl.scl(w), Scl.scl(h));
        panel.invalidateHierarchy();
    }

    private static final String[] leftHudWidgets = { "statustable", "infotable", "editor", "mobile buttons",
            "fps/ping" };

    private float leftHudCeiling(float width, float height) {
        float ceiling = height;
        for (String name : leftHudWidgets) {
            arc.scene.Element widget = Vars.ui.hudGroup.findVisible(name);
            if (widget == null || widget.getWidth() <= 0 || widget.getHeight() <= 0)
                continue;
            var corner = widget.localToStageCoordinates(arc.util.Tmp.v1.setZero());
            if (corner.x < width && corner.x + widget.getWidth() > 0 && corner.y < height)
                ceiling = Math.min(ceiling, corner.y - Scl.scl(8));
        }
        return Math.max(0, ceiling);
    }

    // Tile changes elsewhere must not discard a drag. Rebuild clearance from
    // the live world, but never carry an edit across a change of draft.
    private mod.mining.MiningLayout hoverLayout;
    private mod.mining.ConveyorEdit hoverEdit;
    private long hoverVersion;
    private int hoverTile;

    private boolean refreshGesture() {
        var old = renderer.gesture;
        if (old.current())
            return true;
        if (old.base != HeatmapGenerator.layout || HeatmapGenerator.awaitingPlan())
            return false;
        var start = pressedEdit == null ? old.pressed : pressedEdit.pressed;
        var next = mod.mining.ConveyorEdit.begin(old.base, start.x, start.y, old.branch);
        if (next == null)
            return false;
        pressedEdit = next;
        renderer.displayed = null;
        if (!old.endpoint && !old.branch && !old.output()) {
            renderer.gesture = next;
            if (draggingBelt)
                dragBelt(pointerX, pointerY);
            return renderer.gesture != null;
        }
        next.slide = old.slide;
        if (old.target() != null && !next.preview(old.target()) && branchMenu != null)
            return false;
        next.filter = old.filter;
        renderer.gesture = next;
        return true;
    }

    private void update() {
        renderer.debug.updateTooltip();
        if (renderer.gesture != null) {
            if (!refreshGesture() || !filtering && !available() || !renderer.visible()
                    || renderer.debug.active()) {
                renderer.debug.record("cancel", Core.input.mouseX(), Core.input.mouseY(),
                        renderer.gesture != null && renderer.gesture.current() ? "ui" : "world-or-plan");
                cancelBelt();
            } else if (branchMenu != null)
                positionBranch();
            else if (draggingBelt && !renderer.gesture.endpoint && !renderer.gesture.output()
                    && !renderer.gesture.branch
                    && (renderer.gesture.slide == Core.input.alt()
                            || renderer.gesture.restricted != (!Core.input.alt() && Core.input.shift())))
                dragBelt(pointerX, pointerY);
        }
        float sw = Core.scene.getWidth(), sh = Core.scene.getHeight();
        int w = Math.min(336, (int) (sw / Scl.scl()) - 8);
        float panelCeiling = leftHudCeiling(Scl.scl(w), sh);
        float tabCeiling = leftHudCeiling(tab.getWidth(), sh);
        boolean showPlan = renderer.planRequested();
        boolean showOverlay = renderer.visible();
        int preferred = renderer.debug.active() ? 486 : 574;
        if (renderer.debug.paired())
            preferred += caseRowHeight;
        int h = Math.min(preferred, Math.min((int) (sh / Scl.scl()) - 12, (int) (panelCeiling / Scl.scl())));
        var layout = HeatmapGenerator.layout;
        if (anchor != null && (!anchor.equals(catalog.current()) || !showOverlay && catalog.draft == null)) {
            anchor = null;
            palette = false;
        }
        if (aiming && (anchor == null || renderer.debug.active()))
            aim(false);
        int mode = ((w * 10000 + h) * 128) + (picking ? 1 : 0) + (palette ? 2 : 0) + (anchor != null ? 4 : 0)
                + (renderer.debug.active() ? 8 : 0) + (renderer.debug.paired() ? 16 : 0) + (showPlan ? 32 : 0)
                + (showOverlay ? 64 : 0);
        var rates = layout.evaluation == null ? null : layout.evaluation.displayed;
        // Building changes update remaining counts. Replacing the widget under
        // the cursor restarts its tooltip on every construction event.
        boolean rebuild = last != layout || rates != lastRates || mode != state;
        if (!rebuild && version != HeatmapGenerator.changeVersion()) {
            version = HeatmapGenerator.changeVersion();
            if (showPlan && layout.plan != null) {
                costs.clear();
                String summary = details(layout);
                if (planDetails != null)
                    planDetails.setText(summary);
                if (costBox != null)
                    showCosts(renderer.drillsOnly || renderer.collectionOnly
                            ? layout.subset(renderer.drillsOnly, renderer.collectionOnly).materials()
                            : costs);
            }
        }
        if (rebuild
                && (selectVein == null || !selectVein.isPressed()) && !Core.input.keyDown(KeyCode.mouseLeft)) {
            lastRates = rates;
            last = layout;
            state = mode;
            version = HeatmapGenerator.changeVersion();
            costs.clear();
            fewer = more = bridge = null;
            collectionButton = drillsButton = null;
            costBox = null;
            renderer.drillsOnly = renderer.collectionOnly = false;
            drillMenu.clearChildren();
            drillButton = null;
            String summary = showPlan && layout.plan != null ? details(layout) : "";
            buildPanel(w, h, summary, showPlan);
            toolbar.clearChildren();
            if (anchor != null) {
                controls(toolbar, true);
                toolbar.pack();
            }
        }
        slide = Mathf.approach(slide, expanded ? 1 : 0, Time.delta / 11f);
        float fraction = Interp.smooth.apply(slide);
        float cy = headerY * sh;
        float bottom = Mathf.clamp(cy + Scl.scl(28) - panel.getHeight(), 0,
                Math.max(0, panelCeiling - panel.getHeight()));
        panel.visible = slide > 0 && h >= 112 + (renderer.debug.paired() ? caseRowHeight : 0);
        panel.setPosition((fraction - 1) * panel.getWidth(), bottom);
        tab.visible = slide < 1 && tabCeiling >= tab.getHeight();
        tab.setPosition(-fraction * tab.getWidth(),
                Mathf.clamp(cy - tab.getHeight() / 2, 0, Math.max(0, tabCeiling - tab.getHeight())));
        toolbar.visible = anchor != null && !draggingBelt && !aiming && !renderer.debug.active();
        if (toolbar.visible) {
            var pt = Core.camera.project(worldX, worldY);
            float x = (draggingToolbar ? dragCenterX : pt.x) - toolbar.getWidth() / 2;
            float y = draggingToolbar ? dragCenterY - toolbar.getHeight() / 2
                    : pt.y - (moved ? toolbar.getHeight() / 2 : toolbar.getHeight() + Scl.scl(14));
            toolbar.setPosition(x, y);
            toolbar.visible = x < sw && y < sh && x + toolbar.getWidth() > 0 && y + toolbar.getHeight() > 0;
        }
        HeatmapGenerator.hint = !toolbar.visible ? null
                : bridge != null && bridge.isOver() ? "bridge"
                        : fewer != null && (fewer.isOver() || more.isOver()) ? "outputs"
                                : belts && palette ? "belt" : null;
        previewSubset(layout);
        drillMenu.visible = palette && drillButton != null && (belts || !layout.transport)
                && (anchor != null ? toolbar.visible : panel.visible);
        if (drillMenu.visible) {
            drillMenu.pack();
            var point = drillButton.localToStageCoordinates(arc.util.Tmp.v1.setZero());
            drillMenu.setPosition(Mathf.clamp(point.x, 0, sw - drillMenu.getWidth()),
                    point.y + drillButton.getHeight() + Scl.scl(6));
        }
        HeatmapGenerator.inspecting = showPlan && showOverlay && !picking ? catalog.current() : null;
        HeatmapGenerator.hovering = null;
        renderer.mapFocus(null);
        renderer.hoverEdit = null;
        if (!picking && !aiming && renderer.visible() && renderer.gesture == null && !Core.scene.hasMouse()) {
            var tile = Vars.world.tileWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
            if (tile != null)
                renderer.mapFocus(renderer.outputAt(tile.x, tile.y));
            if (tile != null && showPlan && layout.editable() && !renderer.debug.active()
                    && Vars.control.input.block == null && !Core.input.ctrl()) {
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

    // White pickaxe with a dark rim. The upper-left point is the click hotspot.
    private arc.Graphics.Cursor createPickaxe() {
        String[] pixels = { " ##", "  ####", "    ####", "      ####   ##", "       #### ##", "        #####",
                "         ###", "        #####", "       ### ###", "      ###   ##", "     ###     ##",
                "    ###      ##", "   ###        #", "  ###", "  ##" };
        int scale = Math.max(1, Math.round(Scl.scl(2)));
        var icon = new arc.graphics.Pixmap(18 * scale, 18 * scale);
        for (int y = 0; y < pixels.length; y++)
            for (int x = 0; x < pixels[y].length(); x++)
                if (pixels[y].charAt(x) == '#')
                    icon.fillRect((x + 1) * scale, (y + 1) * scale, scale, scale, arc.graphics.Color.white.rgba());
        var outlined = icon.outline(arc.graphics.Color.black, scale);
        try {
            return Core.graphics.newCursor(outlined, 2 * scale, scale);
        } finally {
            outlined.dispose();
            icon.dispose();
        }
    }

    private void setMiningCursor(boolean hover) {
        if (hover == miningCursor || Vars.mobile)
            return;
        var arrow = arc.Graphics.Cursor.SystemCursor.arrow;
        // DesktopInput requests either the arrow or the drill each tick. Make
        // both resolve to the same hardware cursor for this hover only.
        if (hover) {
            if (pickaxe == null)
                pickaxe = createPickaxe();
            previousArrow = arc.util.Reflect.get(arrow, "cursor");
            previousDrill = Vars.ui.drillCursor;
            activeCursor = aiming ? Vars.ui.targetCursor : pickaxe;
            arrow.set(activeCursor);
            Vars.ui.drillCursor = activeCursor;
            Core.graphics.cursor(activeCursor);
        } else {
            if (arc.util.Reflect.get(arrow, "cursor") == activeCursor)
                arrow.set(previousArrow);
            if (Vars.ui.drillCursor == activeCursor)
                Vars.ui.drillCursor = previousDrill;
            // Arc caches the last cursor by identity, including the arrow enum.
            Core.graphics.cursor(activeCursor);
            Core.graphics.restoreCursor();
        }
        miningCursor = hover;
    }
}
