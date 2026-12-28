/*
 * Keep plan geometry near the terrain and defer perspective labels to the HUD.
 *
 * Referenced by PlacementRenderer, OverlaySettings.
 * Uses Arc Camera and the optional Depthustry OrbitCamera active flag.
 */
package mod.compat;

import arc.Core;
import arc.graphics.g2d.Draw;
import arc.math.Mat;
import java.lang.reflect.Field;
import mindustry.graphics.Layer;

public final class DepthustryView {
    private Class<?> cameraType;
    private Field active;
    private static boolean perspective;

    // The orbit camera expands its culling rectangle towards the horizon.
    // Using that span as a pixel scale makes nearby borders balloon.
    public static boolean terrainStrokes() {
        return perspective;
    }

    private final Mat saved = new Mat();

    // Depthustry keeps its camera installed in 2D. Check the live flag each frame.
    public void begin() {
        perspective = false;
        var camera = Core.camera;
        if (camera == null)
            return;
        try {
            if (cameraType != camera.getClass()) {
                cameraType = camera.getClass();
                active = null;
                if (cameraType.getName().equals("depthustry.core.OrbitCamera")) {
                    active = cameraType.getField("active");
                }
            }
            perspective = active != null && active.getBoolean(camera);
        } catch (ReflectiveOperationException | RuntimeException incompatible) {
            active = null;
        }
    }

    public float layer(float normal) {
        return perspective ? (normal == Layer.overlayUI ? Layer.blockBuilding : Layer.blockOver) : normal;
    }

    public boolean screenLabels() {
        return perspective;
    }

    public void drawScreen(Runnable labels) {
        saved.set(Draw.proj());
        try {
            Draw.proj(0, 0, Core.graphics.getWidth(), Core.graphics.getHeight());
            labels.run();
        } finally {
            Draw.proj(saved);
        }
    }
}
