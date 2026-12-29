/*
 * Track the hammer in screen space and the released toolbar in world space.
 *
 * Referenced by GameGUI, MiningPanel.
 * Uses Arc input events and the native Mindustry HUD.
 */
package mod.ui;

import arc.Core;
import arc.input.*;
import arc.scene.ui.layout.*;
import mindustry.Vars;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.math.Mathf;

final class HudPlacement {
    float worldX, worldY;
    boolean moved, holdingToolbar;
    private boolean draggingToolbar;
    private float dragCenterX, dragCenterY;

    // Arc retains touch focus for dragging but independently hit-tests hover.
    // Intercept those hits above the HUD only after crossing the drag threshold.
    private final Table dragShield = new Table();

    void endToolbarDrag() {
        holdingToolbar = draggingToolbar = false;
        dragShield.remove();
    }

    int panelWidth() {
        var status = Vars.ui.hudGroup.findVisible("statustable");
        return status != null && status.getWidth() > 0 ? Math.round(status.getWidth() / Scl.scl()) : 329;
    }

    void bind(Table control) {
        control.addCaptureListener(new InputListener() {
            float startX, startY, originX, originY;
            arc.scene.Element pressed;

            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                if (button != KeyCode.mouseLeft || pointer != 0)
                    return false;
                startX = event.stageX;
                startY = event.stageY;
                originX = control.x + control.getWidth() / 2;
                originY = control.y + control.getHeight() / 2;
                // Keep the grab point still even before the first drag event.
                holdingToolbar = true;
                dragCenterX = originX;
                dragCenterY = originY;
                draggingToolbar = false;
                pressed = event.targetActor;
                while (pressed != null && pressed != control && !(pressed instanceof arc.scene.ui.Button))
                    pressed = pressed.parent;
                return true;
            }

            @Override
            public void touchDragged(InputEvent event, float x, float y, int pointer) {
                float dx = event.stageX - startX, dy = event.stageY - startY;
                if (!holdingToolbar)
                    return;
                if (!draggingToolbar) {
                    if (Mathf.len(dx, dy) < Scl.scl(5))
                        return;

                    dragShield.touchable = arc.scene.event.Touchable.enabled;
                    dragShield.setFillParent(true);
                    dragShield.setSize(Core.scene.getWidth(), Core.scene.getHeight());
                    Vars.ui.hudGroup.addChild(dragShield);
                    // Release only the child button, keeping this gesture's capture.
                    if (pressed != null && pressed != control)
                        Core.scene.cancelTouchFocus(pressed);
                }
                draggingToolbar = true;
                dragCenterX = originX + dx;
                dragCenterY = originY + dy;
            }

            @Override
            public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button) {
                if (pointer != 0 || button != KeyCode.mouseLeft)
                    return;
                holdingToolbar = false;
                if (!draggingToolbar)
                    return;
                endToolbarDrag();
                var point = Core.camera.unproject(dragCenterX, dragCenterY);
                worldX = point.x;
                worldY = point.y;
                moved = true;
            }
        });
    }

    private static final String[] leftHudWidgets = { "statustable", "infotable", "editor", "mobile buttons",
            "fps/ping" };

    float leftHudCeiling(float width, float height) {
        float ceiling = height, statusBottom = height;
        for (String name : leftHudWidgets) {
            arc.scene.Element widget = Vars.ui.hudGroup.findVisible(name);
            if (widget == null || widget.getWidth() <= 0 || widget.getHeight() <= 0)
                continue;
            var corner = widget.localToStageCoordinates(arc.util.Tmp.v1.setZero());
            if (corner.x < width && corner.x + widget.getWidth() > 0 && corner.y < height) {
                ceiling = Math.min(ceiling, corner.y);
                if ("statustable".equals(name))
                    statusBottom = corner.y;
            }
        }
        // Fractional UI scales can leave one empty pixel beneath the status
        // table. Align to its actual edge unless a lower HUD row needs room.
        if (statusBottom < height && statusBottom - ceiling <= 1f)
            ceiling = statusBottom;
        return Math.max(0, ceiling);
    }

    // While held, follow the pointer in stage coordinates. On release the world
    // anchor takes over, so camera motion keeps the toolbar beside its plan.
    void positionToolbar(Table toolbar, float sw, float sh) {
        if (toolbar.visible) {
            var pt = Core.camera.project(worldX, worldY);
            float x = (holdingToolbar ? dragCenterX : pt.x) - toolbar.getWidth() / 2;
            float y = holdingToolbar ? dragCenterY - toolbar.getHeight() / 2
                    : pt.y - (moved ? toolbar.getHeight() / 2 : toolbar.getHeight() + Scl.scl(14));
            toolbar.setPosition(x, y);
            toolbar.visible = x < sw && y < sh && x + toolbar.getWidth() > 0 && y + toolbar.getHeight() > 0;
        }
    }
}
