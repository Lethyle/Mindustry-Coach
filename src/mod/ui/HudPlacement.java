/*
 * Track the hammer in screen space and the released toolbar in world space.
 *
 * Referenced by GameGUI.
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

    private final Table dragShield = new Table();

    private boolean recalling;
    private float targetX, targetY, startX, startY, progress = 1;

    void recall(float x, float y) {
        targetX = x;
        targetY = y;
        recalling = true;
    }

    static void place(arc.scene.Element element, float x, float y) {
        element.setPosition(pixel(element.x, x), pixel(element.y, y));
    }

    private static float pixel(float previous, float target) {
        return previous == Math.round(previous) && Math.abs(target - previous) < .625f ? previous : Math.round(target);
    }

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
                progress = 1;
                recalling = false;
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
        // Fractional UI scaling can leave a one-pixel gap below the status table.
        if (statusBottom < height && statusBottom - ceiling <= 1f)
            ceiling = statusBottom;
        return Math.max(0, ceiling);
    }

    // The toolbar follows the pointer in stage coordinates until release, then uses
    // its world anchor.
    void positionToolbar(Table toolbar, float sw, float sh) {
        if (!toolbar.visible) {
            recalling = false;
            progress = 1;
            return;
        }
        if (recalling) {
            // Wait for the toolbar to pack before clamping a previously hidden panel.
            float halfW = toolbar.getWidth() / 2, halfH = toolbar.getHeight() / 2;
            float x = Mathf.clamp(targetX - halfW, 0, Math.max(0, sw - 2 * halfW));
            float y = Mathf.clamp(targetY - halfH, 0, Math.max(0, sh - 2 * halfH));
            var point = Core.camera.unproject(x + halfW, y + halfH);
            worldX = point.x;
            worldY = point.y;
            moved = true;
            startX = toolbar.x;
            startY = toolbar.y;
            if (startX + 2 * halfW <= 0 || startX >= sw || startY + 2 * halfH <= 0 || startY >= sh) {
                startX = x;
                startY = y - Scl.scl(12);
            }
            progress = 0;
            recalling = false;
        }

        var pt = Core.camera.project(worldX, worldY);
        float x = (holdingToolbar ? dragCenterX : pt.x) - toolbar.getWidth() / 2;
        float y = holdingToolbar ? dragCenterY - toolbar.getHeight() / 2
                : pt.y - (moved ? toolbar.getHeight() / 2 : toolbar.getHeight() + Scl.scl(14));
        if (progress < 1) {
            progress = Math.min(1, progress + Core.graphics.getDeltaTime() / .22f);
            float t = arc.math.Interp.smoother.apply(progress);
            x = Mathf.lerp(startX, x, t);
            y = Mathf.lerp(startY, y, t);
        }
        place(toolbar, x, y);
        toolbar.visible = x < sw && y < sh && x + toolbar.getWidth() > 0 && y + toolbar.getHeight() > 0;
    }
}
