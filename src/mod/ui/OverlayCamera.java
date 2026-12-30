/*
 * Stabilize the projected plan while the game camera settles.
 *
 * Referenced by PlacementRenderer.
 * Uses BuildPlan, OverlayDrawing.
 */
package mod.ui;

import static mod.ui.OverlayDrawing.*;
import arc.graphics.g2d.Draw;
import mindustry.Vars;
import mod.compat.DepthustryView;

final class OverlayCamera {
    float offsetX, offsetY, zoomRatio = 1f;
    private double stableScale;

    // Apply one translation to all submitted vertices
    void align(float x, float y) {
        zoomRatio = 1f;
        offsetX = offsetY = 0;
        if (DepthustryView.terrainStrokes() || Vars.renderer.pixelate)
            return;
        float[] p = Draw.proj().val;
        // Ignore the tail of zoom interpolation below a quarter pixel at the viewport
        // edge.
        double scale = p[arc.math.Mat.M00] * arc.Core.graphics.getBackBufferWidth() * .5;
        if (scale <= 0)
            return;
        var camera = arc.Core.camera;
        double extent = Math.max(Math.abs(camera.position.x - x) + camera.width * .5,
                Math.abs(camera.position.y - y) + camera.height * .5);
        if (stableScale == 0 || Math.abs(scale - stableScale) * extent > .25)
            stableScale = scale;
        zoomRatio = (float) (stableScale / scale);
        offsetX = (1 - zoomRatio) * x
                + correction(x, p[arc.math.Mat.M00], p[arc.math.Mat.M02], arc.Core.graphics.getBackBufferWidth());
        offsetY = (1 - zoomRatio) * y
                + correction(y, p[arc.math.Mat.M11], p[arc.math.Mat.M12], arc.Core.graphics.getBackBufferHeight());
    }

    private static float correction(float anchor, float scale, float translation, int pixels) {
        if (scale == 0 || pixels == 0)
            return 0;
        double screen = ((double) anchor * scale + translation + 1) * pixels * .5;
        return (float) ((Math.round(screen) - screen) * 2 / (scale * pixels));
    }
}
