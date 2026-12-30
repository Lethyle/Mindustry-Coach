/*
 * Render isolated UI frames and reject blank screenshots.
 *
 * Referenced by PreviewCheck.
 * Uses Arc framebuffers.
 */
package previewcheck;

import arc.graphics.Color;
import arc.graphics.PixmapIO;
import arc.graphics.g2d.Draw;
import arc.graphics.gl.FrameBuffer;
import arc.math.Mat;
import arc.scene.Element;
import arc.util.ScreenUtils;
import mindustry.Vars;

/**
 * Desktop probes only. Call on the game thread between frames, never inside
 * draw().
 */
final class UiCapture {
    private UiCapture() {
    }

    static boolean panel(String file, Element panel) {
        if (!panel.visible)
            throw new IllegalStateException("Hidden panel: " + file);
        return capture(file, (int) panel.getWidth(), (int) panel.getHeight(), () -> {
            Draw.proj(0, 0, panel.getWidth(), panel.getHeight());
            panel.draw();
        });
    }

    private static boolean capture(String file, int w, int h, Runnable render) {

        var projection = new Mat(Draw.proj());
        Draw.flush();
        var fb = new FrameBuffer(w, h);
        try {
            fb.begin(Color.black);
            try {
                render.run();
                Draw.flush();
                var pixels = ScreenUtils.getFrameBufferPixmap(0, 0, w, h, true);
                try {
                    // Loading and error text also produce nonblank frames. Require color across the
                    // scene.
                    int filled = 0;
                    for (int y = 0; y < h; y += 8)
                        for (int x = 0; x < w; x += 8)
                            if ((pixels.getRaw(x, y) >>> 8) != 0)
                                filled++;
                    if (filled < w * h / 128)
                        return false;
                    PixmapIO.writePng(Vars.dataDirectory.child(file), pixels);
                    System.out.println("CAPTURE " + file + " " + w + "x" + h);
                    return true;
                } finally {
                    pixels.dispose();
                }
            } finally {
                fb.end();
                Draw.proj(projection);
            }
        } finally {
            fb.dispose();
        }
    }
}
