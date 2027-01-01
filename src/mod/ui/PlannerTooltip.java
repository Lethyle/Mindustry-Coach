/*
 * Show one non-interactive caption anchored to the hovered planner control.
 *
 * Referenced by GameGUI, PlanToolbar, BranchControls, MiningPanel and PlanDebug.
 * Uses the HUD root and HudPlacement for screen alignment.
 */
package mod.ui;

import arc.Core;
import arc.func.Cons;
import arc.math.Mathf;
import arc.math.geom.Vec2;
import arc.scene.Element;
import arc.scene.event.Touchable;
import arc.scene.ui.Label;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import mindustry.ui.Styles;

final class PlannerTooltip {
    private static final class Caption {
        final String text;

        Caption(String text) {
            this.text = text;
        }
    }

    static <T extends Element> Cons<T> text(String text) {
        return element -> element.userObject = new Caption(text);
    }

    private final Table root, box = new Table(Styles.black6);
    private final Label label = box.margin(4).add("").get();
    private final Vec2 point = new Vec2();

    PlannerTooltip(Table root) {
        this.root = root;
        box.touchable = Touchable.disabled;
        box.visible = false;
        root.addChild(box);
    }

    // Re-evaluate the hit after the menus move. No enter/exit timers survive
    // a rebuilt button or a camera pan.
    void update(Table panel) {
        box.visible = false;
        if (Core.scene.hasDialog() || !root.visible)
            return;
        var hit = Core.scene.hit(Core.input.mouseX(), Core.input.mouseY(), true);
        show(hit, panel);
    }

    void show(Element control, Table panel) {
        box.visible = false;
        while (control != null && !(control.userObject instanceof Caption))
            control = control.parent;
        if (control == null)
            return;
        Element menu = control;
        while (menu != null && menu.parent != root)
            menu = menu.parent;
        if (menu == null)
            return;
        String text = ((Caption) control.userObject).text;
        if (!text.contentEquals(label.getText())) {
            label.setText(text);
            box.pack();
        }
        // Keep the popup outside floating menus. Sidebar rows anchor individually.
        var bounds = menu == panel ? control : menu;
        control.localToStageCoordinates(point.set(control.getWidth() / 2, 0));
        float center = point.x;
        bounds.localToStageCoordinates(point.setZero());
        float gap = Scl.scl(4);
        float x = centered(center, box.getWidth(), Core.scene.getWidth());
        float y = vertical(point.y, bounds.getHeight(), box.getHeight(), gap, Core.scene.getHeight());
        HudPlacement.place(box, x, y);
        box.visible = true;
        if (root.getChildren().peek() != box)
            box.toFront();
    }

    static float centered(float center, float width, float screen) {
        return Mathf.clamp(center - width / 2, 0, Math.max(0, screen - width));
    }

    static float vertical(float bottom, float height, float caption, float gap, float screen) {
        float below = bottom - caption - gap;
        return Mathf.clamp(below >= 0 ? below : bottom + height + gap, 0, Math.max(0, screen - caption));
    }
}
