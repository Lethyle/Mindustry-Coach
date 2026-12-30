/*
 * Draw the shared conveyor, drill and junction primitives.
 *
 * Referenced by OverlaySettings.
 * Uses OverlaySettings, PlannerSprite.
 */
package mod.ui;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.*;
import mindustry.Vars;
import mindustry.ui.*;
import static mod.ui.OverlaySettings.*;

public final class OverlayDrawing {
    private static final float borderOpacity = .38f;
    static final Color ink = Color.valueOf("25272d");
    public static final float symbolScale = 1.15f;

    // Mask bits E,N,W,S. Only connected faces open the perimeter.
    static float stroke(float width) {
        if (mod.compat.DepthustryView.terrainStrokes())
            return width;
        return Math.max(width, Math.min(Vars.tilesize * .19f, 1.25f * Core.camera.width / Core.graphics.getWidth()));
    }

    public static void junction(int style, float x, float y, float s, int mask, Color route, Color mark, float alpha) {
        int tint = Draw.getColor().rgba8888();
        if (style != OverlaySettings.LEGACY)
            channel(style, x, y, s, mask, 0, route, alpha, false);
        Draw.color(mark, alpha);
        PlannerSprite.junction.draw(x, y, s * .68f, 0, style);
        Draw.color(tint);
    }

    public static void channel(int style, float x, float y, float s, int mask, int dir, Color color, float alpha,
            boolean mark) {
        float r = .42f * s;
        if (style == OverlaySettings.TINTED) {
            // Keep the original inset on exposed edges. Connected faces meet at the tile
            // boundary.
            float half = .5f * s, inset = .49f * s;
            float left = x - ((mask & 4) != 0 ? half : inset), right = x + ((mask & 1) != 0 ? half : inset);
            float bottom = y - ((mask & 8) != 0 ? half : inset), top = y + ((mask & 2) != 0 ? half : inset);
            Draw.color(Color.black, alpha * .07f);
            Fill.quad(left, bottom, left, top, right, top, right, bottom);
            Draw.color(color, alpha * .04f);
            Fill.quad(left, bottom, left, top, right, top, right, bottom);
        }
        Draw.color(color, alpha);
        float width = stroke(s * (style == OverlaySettings.MINIMAL ? .05f : .058f));
        // A fractional screen stroke can rasterize a pixel wider on the opposite edge.
        if (!mod.compat.DepthustryView.terrainStrokes()) {
            float scale = Math.abs(Draw.proj().val[arc.math.Mat.M00]) * Core.graphics.getBackBufferWidth() * .5f;
            if (scale > 0f)
                width = Math.min(s * .16f, Math.max(1, Math.round(width * scale)) / scale);
        }
        if (contrast()) {
            Draw.color(ink, alpha * borderOpacity);
            float edge = rim(s);
            perimeter(x, y, s, mask, r + (width + edge) * .5f, edge);
            Draw.color(color, alpha);
        }
        perimeter(x, y, s, mask, r, width);
        Lines.stroke(width);
        if (mark)
            PlannerSprite.arrow.draw(x, y, s, dir, style);
    }

    private static float rim(float s) {
        float scale = Math.abs(Draw.proj().val[arc.math.Mat.M00]) * Core.graphics.getBackBufferWidth() * .5f;
        return scale > 0 && !mod.compat.DepthustryView.terrainStrokes() ? Math.min(.03f * s, 1f / scale) : .016f * s;
    }

    public static void square(float x, float y, float radius, float tile) {
        if (contrast()) {
            float stroke = Lines.getStroke();
            int tint = Draw.getColor().rgba8888();
            float edge = Math.min(rim(tile), Math.max(0, tile * .06f - stroke / 2));
            Draw.color(ink, Draw.getColor().a * .28f);
            Lines.stroke(edge);
            Lines.square(x, y, radius + (stroke + edge) * .5f);
            Draw.color(tint);
            Lines.stroke(stroke);
        }
        Lines.square(x, y, radius);
    }

    static void line(float x, float y, float tx, float ty, float tile) {
        if (contrast()) {
            float stroke = Lines.getStroke();
            int tint = Draw.getColor().rgba8888();
            Draw.color(ink, Draw.getColor().a * borderOpacity);
            Lines.stroke(stroke + 2 * rim(tile));
            Lines.line(x, y, tx, ty, false);
            Draw.color(tint);
            Lines.stroke(stroke);
        }
        Lines.line(x, y, tx, ty, false);
    }

    private static void perimeter(float x, float y, float s, int mask, float r, float width) {
        float inner = r - width * .5f, outer = Math.min(s * .5f, r + width * .5f);
        // Overlapping translucent strokes darken corner joins.
        for (int i = 0; i < 4; i++) {
            int dx = arc.math.geom.Geometry.d4x(i), dy = arc.math.geom.Geometry.d4y(i);
            boolean open = (mask & (1 << i)) != 0;
            boolean nextOpen = (mask & (1 << ((i + 1) & 3))) != 0;
            float end = open && !nextOpen ? s * .5f : outer;
            float next = nextOpen ? s * .5f : outer;
            float start = open ? inner : -inner;
            if (open && nextOpen) {
                float half = s * .5f;
                Fill.quad(x + dx * outer - dy * inner, y + dy * outer + dx * inner, x + dx * outer - dy * outer,
                        y + dy * outer + dx * outer, x + dx * half - dy * outer, y + dy * half + dx * outer,
                        x + dx * half - dy * inner, y + dy * half + dx * inner);
            }
            Fill.quad(x + dx * inner - dy * start, y + dy * inner + dx * start, x + dx * inner - dy * next,
                    y + dy * inner + dx * next, x + dx * end - dy * next, y + dy * end + dx * next,
                    x + dx * end - dy * start, y + dy * end + dx * start);
        }
    }

    // Tile.relativeTo only handles adjacent tiles.
    static int direction(int x, int y, int tx, int ty) {
        return mindustry.world.Tile.relativeTo(x, y, x + Integer.signum(tx - x), y + Integer.signum(ty - y));
    }

    public static void legacyArrow(int x, int y, int tx, int ty, float s, float offsetX, float offsetY, float start,
            float end) {
        float ux = Integer.signum(tx - x), uy = Integer.signum(ty - y);
        float length = Math.abs(tx - x) + Math.abs(ty - y) - start - end;
        if (length <= 0)
            return;
        float sx = (x + ux * start) * s + offsetX, sy = (y + uy * start) * s + offsetY;
        OverlayDrawing.line(sx, sy, (tx - ux * end) * s + offsetX, (ty - uy * end) * s + offsetY, s);
        if (start == 0f)
            Fill.square(sx, sy, Lines.getStroke() * .5f);
        if (length < .5f)
            return;
        float head = Math.min(.16f, length * .23f) * s;
        float mx = sx + ux * length * .53f * s, my = sy + uy * length * .53f * s;
        PlannerSprite.triangle.draw(mx, my, head / .4f, direction(x, y, tx, ty));
    }
}
