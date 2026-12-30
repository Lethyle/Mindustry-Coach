/*
 * Present outlet direction, device and sorter choices for the active belt gesture.
 *
 * Referenced by GameGUI.
 * Uses PlannerButtons, PlacementRenderer.
 */
package mod.ui;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Lines;
import arc.math.geom.Geometry;
import arc.scene.ui.layout.*;
import arc.scene.style.TextureRegionDrawable;
import arc.math.Mathf;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Styles;

final class BranchControls {
    private final PlacementRenderer renderer;
    private final java.util.function.Supplier<Table> root;
    private final java.util.function.Consumer<mindustry.world.Block> accept;
    private final Runnable cancel;
    private Table branchMenu;
    private int dropX, dropY;
    boolean orienting, selectingDevice;

    BranchControls(PlacementRenderer renderer, java.util.function.Supplier<Table> root,
            java.util.function.Consumer<mindustry.world.Block> accept, Runnable cancel) {
        this.renderer = renderer;
        this.root = root;
        this.accept = accept;
        this.cancel = cancel;
    }

    boolean open() {
        return branchMenu != null;
    }

    void close() {
        if (open())
            branchMenu.remove();
        branchMenu = null;
        orienting = false;
        selectingDevice = false;
    }

    private void confirmDirection() {
        orienting = false;
        branchMenu.remove();
        branchMenu = null;
        if (renderer.gesture.branch)
            chooseBranch();
        else
            accept.accept(null);
    }

    private static final class DirectionButton extends arc.scene.ui.Button {
        private final int direction;

        DirectionButton(int direction) {
            super(PlannerButtons.icon);
            this.direction = direction;
        }

        @Override
        public void draw() {
            float cx = x + getWidth() / 2, cy = y + getHeight() / 2;
            float radius = getWidth() / 2, edge = Math.round(Scl.scl(4)), cut = Math.round(Scl.scl(9));
            float inner = radius - edge, flat = radius - cut, inside = flat - edge * .414214f;
            float grey = 69f / 255f;
            for (int i = 0; i < 4; i++) {
                int dx = Geometry.d4x(i), dy = Geometry.d4y(i);
                float ax = cx + dx * inner, ay = cy + dy * inner;
                float bx = cx + dx * radius, by = cy + dy * radius;
                Draw.color(0f, 0f, 0f, .6f);
                Fill.tri(cx, cy, ax + dy * inside, ay - dx * inside, ax - dy * inside, ay + dx * inside);
                Fill.tri(cx, cy, ax - dy * inside, ay + dx * inside, cx + dx * inside - dy * inner,
                        cy + dy * inside + dx * inner);
                Draw.color(grey, grey, grey, 1f);
                Fill.quad(ax + dy * inside, ay - dx * inside, ax - dy * inside, ay + dx * inside, bx - dy * flat,
                        by + dx * flat, bx + dy * flat, by - dx * flat);
                Fill.quad(ax - dy * inside, ay + dx * inside, cx + dx * inside - dy * inner,
                        cy + dy * inside + dx * inner, cx + dx * flat - dy * radius, cy + dy * flat + dx * radius,
                        bx - dy * flat, by + dx * flat);
            }
            Draw.color(isDisabled() ? Color.gray : isOver() || isPressed() ? Color.gold : Color.white);
            Lines.stroke(Scl.scl(2));
            if (direction == 4) {
                Lines.circle(cx, cy, Scl.scl(9));
                Fill.circle(cx, cy, Scl.scl(4));
            } else {
                float dx = Geometry.d4x(direction), dy = Geometry.d4y(direction);
                float tip = Scl.scl(4), wing = Scl.scl(7);
                for (int side = -1; side <= 1; side += 2)
                    Lines.line(cx - dx * tip - side * dy * wing, cy - dy * tip + side * dx * wing, cx + dx * tip,
                            cy + dy * tip);
            }
            Draw.reset();
        }
    }

    void chooseDirection() {
        var edit = renderer.gesture;
        var drop = edit.target();
        dropX = drop.x;
        dropY = drop.y;
        orienting = true;
        branchMenu = new Table();
        branchMenu.setSize(Scl.scl(144), Scl.scl(144));

        for (int i = 0; i <= 4; i++) {
            var option = i == 4 ? drop : edit.facing(DestinationPicker.facing(drop.x, drop.y, i));
            var button = new DirectionButton(i);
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
        // Direction probes share the gesture preview. The release tile remains the
        // commit target.
        edit.preview(drop);
        root.get().addChild(branchMenu);
        positionBranch();
    }

    boolean filtering;

    private void chooseFilter(mindustry.world.Block block) {
        var menu = new mindustry.ui.dialogs.BaseDialog(block.localizedName);
        int count = 0;
        for (var item : Vars.content.items()) {
            if (!item.unlockedNow() || item.hidden)
                continue;
            menu.cont.button(new TextureRegionDrawable(item.uiIcon), PlannerButtons.icon, 28, () -> {
                menu.hide();
                if (renderer.gesture != null) {
                    renderer.gesture.filter = item;
                    accept.accept(block);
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

    void chooseBranch() {
        var edit = renderer.gesture;
        int tile = arc.math.geom.Point2.pack(edit.origin.x, edit.origin.y);
        var existing = edit.base.devices.get(tile);
        if (existing != null) {
            edit.filter = edit.base.filters.get(tile);
            accept.accept(existing);
            return;
        }
        showDevices();
    }

    void chooseDevice() {
        selectingDevice = true;
        showDevices();
    }

    private void showDevices() {
        branchMenu = new Table(PlannerButtons.frame);
        branchMenu.margin(7);
        branchMenu.defaults().pad(2);
        var names = new java.util.LinkedHashMap<arc.scene.ui.Button, String>();
        for (var block : renderer.gesture.devices()) {
            var button = branchMenu.button(new TextureRegionDrawable(block.uiIcon), PlannerButtons.icon, 25, () -> {
                if (block instanceof mindustry.world.blocks.distribution.Sorter)
                    chooseFilter(block);
                else
                    accept.accept(block);
            }).size(42).get();
            names.put(button, block.localizedName);
        }
        names.put(branchMenu.button(Icon.cancel, PlannerButtons.icon, 16, cancel).size(42).get(), "Cancel branch");
        branchMenu.pack();
        addCaption(branchMenu, names);
        root.get().addChild(branchMenu);
        positionBranch();
    }

    private static void addCaption(Table menu, java.util.Map<arc.scene.ui.Button, String> names) {
        var box = new Table(Styles.black6);
        box.touchable = arc.scene.event.Touchable.disabled;
        box.visible = false;
        var label = box.margin(4).add("").get();
        menu.addChild(box);
        menu.update(() -> {
            for (var entry : names.entrySet()) {
                var button = entry.getKey();
                if (!button.isOver())
                    continue;
                if (!entry.getValue().contentEquals(label.getText())) {
                    label.setText(entry.getValue());
                    box.pack();
                }
                float x = button.x + (button.getWidth() - box.getWidth()) / 2;
                float gap = Scl.scl(4);
                float y = menu.y >= box.getHeight() + gap ? -box.getHeight() - gap : menu.getHeight() + gap;
                HudPlacement.place(box,
                        Mathf.clamp(x, -menu.x, Math.max(0, Core.scene.getWidth() - box.getWidth()) - menu.x), y);
                box.visible = true;
                return;
            }
            box.visible = false;
        });
    }

    void positionBranch() {
        if (orienting) {
            var center = Core.camera.project(dropX * Vars.tilesize, dropY * Vars.tilesize);
            HudPlacement.place(branchMenu, center.x - branchMenu.getWidth() / 2, center.y - branchMenu.getHeight() / 2);
            return;
        }
        var e = renderer.gesture.origin;
        var pt = Core.camera.project(e.x * Vars.tilesize, e.y * Vars.tilesize);
        float above = pt.y + Scl.scl(24), below = pt.y - Scl.scl(24) - branchMenu.getHeight();
        boolean upward = !selectingDevice && renderer.gesture.path().get(0)[3] > e.y;
        float y = upward && below >= 0 || above + branchMenu.getHeight() > Core.scene.getHeight() ? below : above;
        HudPlacement.place(branchMenu, Mathf.clamp(pt.x - branchMenu.getWidth() / 2, 0,
                Math.max(0, Core.scene.getWidth() - branchMenu.getWidth())), Math.max(0, y));
    }

}
