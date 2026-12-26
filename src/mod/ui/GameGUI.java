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
    private Table root, panel, tab, toolbar, drillMenu;
    private arc.scene.ui.ImageButton drillButton;
    private boolean miningCursor;
    private arc.Graphics.Cursor pickaxe, previousArrow, previousDrill;
    private String anchor, savedAnchor;

    private void toggleToolbar() {
        palette = false;
        aim(false);
        if (anchor != null) {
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
        if (!key.equals(savedAnchor)) {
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
        setMiningCursor(false);
        renderer.hover = null;
        aiming = on;
        palette = belts = false;
        state = -1;
    }

    private void preview(int x, int y) {
        renderer.hover = null;
        var pt = Core.input.mouseWorld(x, y);
        var tile = Vars.world.tileWorld(pt.x, pt.y);
        if (tile == null)
            return;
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
        renderer.hover = new mod.planning.Delivery(b, u, v, dir);
        renderer.legal = false;
        for (var entry : catalog.entries())
            if (entry.key.equals(anchor)) {
                renderer.legal = renderer.hover.valid(mod.mining.MiningDemand.item(entry.ore), belt());
                break;
            }
    }

    @Override
    public boolean scrolled(float x, float y) {
        if (!aiming || y == 0 || !Core.input.ctrl() || !available() || Core.scene.hasMouse()
                || renderer.hover == null || renderer.hover.building != null)
            return false;
        rotation = Math.floorMod(rotation - (int) Math.signum(y), 4);
        return true;
    }

    private arc.scene.ui.Button selectVein;
    private long version;
    private boolean expanded, picking, held, clicked;
    private Object last;
    private int state = -1;

    public GameGUI() {
        Events.on(mindustry.game.EventType.ClientLoadEvent.class, e -> OverlaySettings.install());
        Events.on(WorldLoadEvent.class, e -> Core.app.post(this::install));
        Events.on(StateChangeEvent.class, e -> {
            if (e.to == mindustry.core.GameState.State.menu)
                Core.app.post(this::remove);
        });
    }

    private void install() {
        if (Vars.state.isMenu())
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
        root.visible(() -> Vars.ui.hudfrag.shown && !Vars.state.isMenu());
        root.update(this::update);
        Vars.ui.hudGroup.addChild(root);
        root.toBack();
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
        if (root == null)
            return;
        draggingToolbar = false;
        setMiningCursor(false);
        if (pickaxe != null) {
            pickaxe.dispose();
            pickaxe = null;
        }
        Core.input.removeProcessor(this);
        renderer.debug.remove();
        root.remove();
        root = null;
        last = null;
    }

    private boolean available() {
        return root != null && Vars.ui.hudfrag.shown && !Vars.state.isMenu() && !Core.scene.hasDialog()
                && !Core.scene.hasKeyboard();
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
        if (aiming && movementInput(key))
            return false;
        if (aiming && key == KeyCode.escape) {
            aim(false);
            return true;
        }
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
        if ((!picking && anchor == null) || !available() || Core.scene.hasMouse(x, y))
            return false;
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
                        HeatmapGenerator.edit(-1, current.exports(), destination);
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
        mod.ui.PlannerNotice.show("Select a mineable vein or change drill type", 2f);
        return true;
    }

    @Override
    public boolean touchUp(int x, int y, int pointer, KeyCode button) {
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
        float rate = Math.max(0, layout.coverage - supplied) * g.unitRate;
        rate = Math.max(0, rate - layout.overload);
        return "[lightgray]Est. [green]+" + FlowLabels.number(rate) + "[]/s[]";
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
            else
                belts++;
        }
        costs.putAll(layout.plan.materials());
        StringBuilder text = new StringBuilder();
        for (var entry : catalog.entries())
            if (entry.key.equals(layout.key()))
                text.append("[accent]").append(entry.name).append("[]    ")
                        .append(anchor == null ? layout.coverage + "/" + layout.total + " ore"
                                : layout.drill.localizedName)
                        .append("\n");
        if (anchor == null && !layout.transport)
            text.append(drills).append(" drills  ");
        text.append(belts).append(" belts");
        if (bridges > 0)
            text.append("  ").append(bridges).append(" bridges");
        if (crossings > 0)
            text.append("  ").append(crossings).append(" junctions");
        if (!costs.isEmpty()) {
            text.append("\n[lightgray]Total[]  ");
            costs.forEach((name, amount) -> text.append(amount).append(" ").append(name.localizedName).append("   "));
        }
        if (layout.editable()) {
            var graph = layout.graph();
            float potential = layout.coverage * layout.input.unitRate;
            text.append("\n[lightgray]Potential[] ").append(rate(potential))
                    .append("\n[lightgray]Estimated out[] ").append(rate(Math.max(0, potential - layout.overload)));
            if (layout.overload > .001f) {
                boolean limited = layout.exports() < layout.minimumExports();
                text.append(limited ? "\n[lightgray]Unused potential " : "\n[orange]Flow restricted ")
                        .append(rate(layout.overload)).append("[]");
            }
            text.append("\n[#68e6bc]Collection[] ").append(graph.collection.size())
                    .append("   [#64bfff]Delivery[] ").append(graph.delivery.size());
            if (layout.destination != null)
                text.append("\n[lightgray]Destination supply assumes demand[]");
        }
        return text.toString().trim();
    }

    private static final arc.graphics.Color flowColor = arc.graphics.Color.valueOf("389a87");

    private static float flow(mod.mining.MiningLayout layout, mod.planning.layout.ProductionGraph.Link e) {
        var estimate = layout.evaluation;
        return estimate == null || estimate.values == null ? e.flow : estimate.values.getOrDefault(e, e.flow);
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
    private arc.scene.ui.Button fewer, more, bridge;

    private void showCosts(java.util.Map<mindustry.type.Item, Integer> values) {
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
            row.add(String.valueOf(entry.getValue())).padLeft(3).padRight(7);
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
        int outputs = layout.editable() ? layout.exports() : 0;
        int minimum = outputs == 0 ? 0 : layout.minimumExports();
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
                        if (Vars.control.input.block instanceof Drill)
                            Vars.control.input.block = null;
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
            }).width(44)
                    .disabled(b -> layout.transport)
                    .tooltip(layout.transport ? "Drills fixed" : "Change drill").get();
            if (floating) {
                var button = row.button(new TextureRegionDrawable(belt().uiIcon), Buttons.icon, 26,
                        () -> {
                            palette = !palette || !belts;

                            belts = true;
                            state = -1;
                        })
                        .width(44).disabled(b -> layout.deliveryOnly).tooltip("Change conveyor").get();
                if (belts)
                    drillButton = button;
            }
            arrow(row, Icon.leftOpen, -1);
            row.table(Styles.black3,
                    number -> number.add(layout.plan == null ? "..."
                            : "[accent]" + (layout.options.indexOf(layout) + 1) + "[] / " + layout.options.size())
                            .width(floating ? 68 : 112).labelAlign(arc.util.Align.center))
                    .height(42);
            arrow(row, Icon.rightOpen, 1);
            bridge = row
                    .button(new TextureRegionDrawable(mindustry.content.Blocks.itemBridge.uiIcon), Buttons.toggle, 26,
                            () -> {
                                catalog.bridges = !catalog.bridges;
                                if (layout.transport)
                                    HeatmapGenerator.refreshSelection();
                                else
                                    catalog.select(catalog.current());
                            })
                    .checked(catalog.bridges).disabled(b -> layout.deliveryOnly).width(44)
                    .tooltip(catalog.bridges ? "Use bridges" : "No new bridges").get();
            if (floating)
                row.button(Icon.effect, Buttons.toggle, 23, () -> {
                    aim(true);
                    String click = movementInput(KeyCode.mouseLeft) ? "Alt+Click" : "Click";
                    mod.ui.PlannerNotice.show(click + " to pick destination   Ctrl+Scroll to rotate   Esc to cancel",
                            3f);
                }).checked(b -> aiming || catalog.delivery != null).width(44).tooltip("Choose destination");
            if (floating)
                row.button(Icon.cancel, Buttons.icon, 16, () -> {
                    anchor = null;
                    palette = false;
                }).width(40);
        }).row();
        if (floating && !layout.deliveryOnly && outputs > 0)
            t.table(row -> {
                row.defaults().height(36).pad(2);
                fewer = row.button("-", Buttons.text,
                        () -> HeatmapGenerator.edit(-1, outputs - 1, layout.destination))
                        .width(38).disabled(b -> outputs <= 1).get();
                row.add("Outputs   [accent]" + outputs + "[] / " + minimum).width(160)
                        .labelAlign(arc.util.Align.center);
                more = row.button("+", Buttons.text,
                        () -> HeatmapGenerator.edit(-1, outputs + 1, layout.destination))
                        .width(38).disabled(b -> outputs >= minimum).get();
            }).row();
        if (floating && !layout.deliveryOnly && catalog.modular)
            t.table(row -> {
                row.button("-", Buttons.text, () -> {
                    catalog.lanes--;
                    HeatmapGenerator.refreshSelection();
                })
                        .size(36).disabled(b -> catalog.lanes <= 1 || layout.transport);
                row.add(catalog.lanes + (catalog.lanes == 1 ? " full belt" : " full belts")).width(210)
                        .labelAlign(arc.util.Align.center);
                row.button("+", Buttons.text, () -> {
                    catalog.lanes++;
                    HeatmapGenerator.refreshSelection();
                })
                        .size(36).disabled(b -> layout.transport || catalog.lanes >= 4);
            }).row();
        if (floating) {
            t.table(Styles.black3, info -> info.add(layout.plan == null ? layout.status
                    : layout.deliveryOnly ? "Delivery   Collection fixed"
                            : layout.transport ? "Transport   " + layout.drills.size() + " fixed drills"
                                    : (layout.lanes > 0 ? layout.coverage + " ore"
                                            : layout.coverage + "/" + layout.total + " ore") + "   [lightgray]"
                                            + layout.drills.size() + " drills")
                    .pad(5).center().ellipsis(true)).width(388).height(30).pad(2).row();

            t.table(Styles.black3, cost -> {
                costBox = cost;
                showCosts(costs);
            }).width(388).height(30).pad(2).row();
        }
        if (floating && !layout.deliveryOnly && outputs > 0 && !layout.graph().delivery.isEmpty()) {
            collectionButton = t.button(layout.transport ? "Queue collection" : "Drills + collection", Buttons.text,
                    () -> queue(false, true))
                    .height(38).width(388)
                    .disabled(b -> !renderer.visible() || picking || HeatmapGenerator.awaitingPlan()).get();
            t.row();
        }
        t.table(actions -> {
            actions.defaults().pad(2);
            if (layout.transport) {
                actions.button(layout.deliveryOnly ? "[accent]Queue delivery" : "[accent]Queue transport", Buttons.text,
                        () -> queue(false))
                        .height(46).width(floating ? 388 : 296)
                        .disabled(b -> layout.plan == null || !renderer.visible() || picking
                                || HeatmapGenerator.awaitingPlan());
                return;
            }
            actions.button("[accent]Queue plan", Buttons.text, () -> queue(false)).height(46)
                    .width(floating ? 192 : 146)
                    .disabled(b -> layout.plan == null || !renderer.visible() || picking
                            || HeatmapGenerator.awaitingPlan())
                    .get();
            drillsButton = actions.button("Drills only", Buttons.text, () -> queue(true)).height(46)
                    .width(floating ? 192 : 146)
                    .disabled(b -> layout.plan == null || !renderer.visible() || picking
                            || HeatmapGenerator.awaitingPlan())
                    .get();
        }).row();
    }

    private static final int caseRowHeight = 46 + 2 * 6;

    private void buildPanel(int w, int h, String summary, boolean showPlan) {
        panel.clearChildren();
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
            });
            header.button(Icon.cancel, Buttons.icon, 19, () -> {
                expanded = false;
                renderer.debug.close();
                if (anchor == null)
                    palette = false;
            }).size(40).padLeft(4);
        }).growX().row();
        panel.image().color(Pal.accent).height(2).growX().padTop(4).row();
        var body = panel.table(t -> {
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
                    t.add("[lightgray]Select ore on the map").left().pad(5).row();
                } else if (showPlan) {
                    if (layout.plan != null && !layout.plan.steps.isEmpty()) {
                        t.table(Styles.black3,
                                label -> label.add("[lightgray]" + layout.strategy + "[]"
                                        + ("   " + increase(layout))).pad(5).left().growX())
                                .growX().row();
                        t.table(Styles.black3, info -> info.add(summary).wrap().width(w - 32).pad(8).left()).growX()
                                .row();
                        if (layout.editable()) {
                            t.label(() -> layout.evaluation != null && !layout.evaluation.finished
                                    ? "[lightgray]Calculating flow..."
                                    : "[lightgray]~ Estimated belt flow").left().row();
                            int number = 0;
                            for (var o : layout.graph().outputs) {
                                if (o.exit.kind < 0)
                                    continue;
                                int index = ++number;
                                if (index > 4) {
                                    t.add("+" + (layout.exports() - 4) + " more outputs").left().row();
                                    break;
                                }
                                t.table(Styles.black3, row -> {
                                    row.add("[lightgray]Out " + index).width(62).left();
                                    row.add(new mindustry.ui.Bar(
                                            () -> "~" + FlowLabels.number(flow(layout, o.exit)) + " / "
                                                    + rate(o.exit.capacity),
                                            () -> renderer.highlighted(o.exit) ? arc.graphics.Color.gold : flowColor,
                                            () -> arc.math.Mathf
                                                    .clamp(flow(layout, o.exit) / Math.max(.001f, o.exit.capacity))))
                                            .height(22).growX();
                                    row.clicked(() -> renderer.pin(o.exit));
                                    row.hovered(() -> renderer.focus(o.exit, true));
                                    row.exited(() -> renderer.focus(o.exit, false));
                                }).padTop(2).growX().row();
                            }
                        }
                    } else
                        t.table(Styles.black3, info -> info.add(layout.status).wrap().width(w - 32).pad(8)).left()
                                .row();

                }
            }
        }).height(h - 112 - (renderer.debug.paired() ? caseRowHeight : 0)).growX().get();
        body.setClip(true);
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
            }).tooltip("Mining sites").size(40);
            row.button(renderer.visible() ? Icon.eyeSmall : Icon.eyeOffSmall, Buttons.icon, renderer::toggle)
                    .tooltip("Toggle overlay").size(40);
            row.button(Icon.gridSmall, Buttons.toggle, this::toggleToolbar)
                    .checked(b -> anchor != null && !renderer.debug.active())
                    .disabled(b -> HeatmapGenerator.layout.plan == null || HeatmapGenerator.layout.key() == null)
                    .tooltip("Toggle plan toolbar").size(40);
            renderer.debug.toggleButton(row);
            row.button("Dismiss", Buttons.text, () -> catalog.dismiss(catalog.current()))
                    .disabled(b -> !showPlan).height(40).growX();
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

    private void update() {
        renderer.debug.updateTooltip();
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
                + (renderer.debug.active() ? 8 : 0) + (renderer.debug.paired() ? 16 : 0)
                + (showPlan ? 32 : 0) + (showOverlay ? 64 : 0);
        if ((last != layout || mode != state || version != HeatmapGenerator.changeVersion())
                && (selectVein == null || !selectVein.isPressed()) && !Core.input.keyDown(KeyCode.mouseLeft)) {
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
        toolbar.visible = anchor != null && !aiming && !renderer.debug.active();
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
        }
        setMiningCursor(hover || renderer.hover != null);
    }

    // White pickaxe with a dark rim. The upper-left point is the click hotspot.
    private arc.Graphics.Cursor createPickaxe() {
        String[] pixels = {
                " ##", "  ####", "    ####", "      ####   ##", "       #### ##",
                "        #####", "         ###", "        #####", "       ### ###",
                "      ###   ##", "     ###     ##", "    ###      ##", "   ###        #",
                "  ###", "  ##"
        };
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
