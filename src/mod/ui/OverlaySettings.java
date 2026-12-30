/*
 * Store player choices for overlay appearance and rate visibility.
 *
 * Referenced by PlacementRenderer, FlowLabels, GameGUI.
 */
package mod.ui;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.*;
import arc.scene.Element;
import arc.scene.ui.Button;
import arc.scene.ui.layout.Scl;
import arc.util.Align;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.gen.Icon;
import mindustry.ui.*;
import mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable;

public final class OverlaySettings {
    private static final String CONTRAST = "coach-high-contrast";
    private static final float borderOpacity = .38f;
    static final Color ink = Color.valueOf("25272d");
    static final float symbolScale = 1.15f;

    static boolean contrast() {
        return Core.settings.getBool(CONTRAST, true);
    }

    private static final String STYLE = "coach-overlay-style", FLOW = "coach-flow-mode";
    private static final String[] styles = { "Legacy", "Outlined", "Tinted", "Minimal" };
    private static final String[] modes = { "Hidden", "Outputs only", "Junctions", "Important values", "Detailed" };
    private static final String[] descriptions = { "Hide rates on the map.", "Show exports and arrivals.",
            "Show merges, crossings and outputs.", "Include restrictions and changes in supply.",
            "Repeat rates along longer runs." };

    static int style() {
        return index(STYLE, styles);
    }

    static int mode() {
        return index(FLOW, modes);
    }

    private static int index(String key, String[] values) {
        String value = Core.settings.getString(key, values[2]);
        for (int i = 0; i < values.length; i++)
            if (values[i].equals(value))
                return i;
        return 2;
    }

    static void install() {
        Vars.ui.settings.addCategory("Mindustry Coach", Icon.hammer, t -> {
            t.pref(new SettingsTable.Setting(STYLE) {
                public void add(SettingsTable table) {
                    table.table(cards -> {
                        cards.add("[accent]Planning overlay").colspan(2).padBottom(10).row();
                        float w = Math.min(236, (Core.graphics.getWidth() / Scl.scl() - 92) / 2);
                        for (int i = 0; i < 4; i++) {
                            int id = i;
                            Button b = new Button(Styles.togglet);
                            b.add(new Sample(i)).size(w, w * .48f).row();
                            b.label(() -> style() == id ? "[accent]" + styles[id] : styles[id]).pad(5);
                            b.clicked(() -> Core.settings.put(STYLE, styles[id]));
                            b.update(() -> b.setChecked(style() == id));
                            cards.add(b).pad(3);
                            if (i % 2 == 1)
                                cards.row();
                        }
                    }).row();
                }
            });
            t.pref(new SettingsTable.Setting(CONTRAST) {
                public void add(SettingsTable table) {
                    table.check("High contrast", contrast(), enabled -> Core.settings.put(CONTRAST, enabled)).padTop(10)
                            .row();
                }
            });
            t.pref(new SettingsTable.Setting(FLOW) {
                public void add(SettingsTable table) {
                    table.add("[accent]Flow values").padTop(14).row();
                    table.table(row -> {
                        row.button(Icon.left, () -> cycle(-1)).size(42);
                        row.label(() -> modes[mode()]).width(190).labelAlign(Align.center);
                        row.button(Icon.right, () -> cycle(1)).size(42);
                    }).pad(5).row();
                    table.label(() -> "[lightgray]" + descriptions[mode()]).wrap().width(300).labelAlign(Align.center)
                            .padBottom(12).row();
                }
            });
        });
    }

    static void cycle(int d) {
        Core.settings.put(FLOW, modes[Math.floorMod(mode() + d, modes.length)]);
    }

    // Mask bits E,N,W,S. Only connected faces open the perimeter.
    static float stroke(float width) {
        if (mod.compat.DepthustryView.terrainStrokes())
            return width;
        return Math.max(width, Math.min(Vars.tilesize * .19f, 1.25f * Core.camera.width / Core.graphics.getWidth()));
    }

    static void channel(int style, float x, float y, float s, int mask, int dir, Color color, float alpha,
            boolean mark) {
        float r = .42f * s;
        if (style == 2) {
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
        float width = stroke(s * (style == 3 ? .05f : .058f));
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

    static void square(float x, float y, float radius, float tile) {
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

    private static final class Sample extends Element {
        final int id;

        Sample(int id) {
            this.id = id;
            touchable = arc.scene.event.Touchable.disabled;
        }

        public void draw() {
            float s = width / 10;
            for (int i = 0; i < 10; i++)
                for (int j = 0; j < 5; j++) {
                    Draw.color(Color.white, parentAlpha);
                    Draw.rect((i < 5 ? Blocks.stone : Blocks.snow).region, x + (i + .5f) * s, y + (j + .5f) * s, s, s);
                }
            int m = mode();
            for (int i = 1; i <= 8; i++) {
                belt(i, 2, i == 4 ? 7 : 5, 0, s, i > 4, m > 0 && i == 7 ? "3.60" : m >= 2 && i == 2 ? "2.40" : null);
                if (i <= 4)
                    belt(i, 3, i == 4 ? 12 : 5, i == 4 ? 3 : 0, s, false, m >= 2 && i == 2 ? "1.20" : null);
            }
            Draw.reset();
        }

        void belt(int i, int j, int mask, int dir, float s, boolean delivery, String text) {
            float a = x + (i + .5f) * s, b = y + (j + .5f) * s;
            Color c = delivery ? Color.cyan : Color.valueOf("32cd9c");
            if (id == 0) {
                Draw.color(c, parentAlpha);
                Lines.stroke(.07f * s);
                line(a - s * .5f, b, a + (dir == 0 ? s * .5f : 0), b, s);
                if (dir == 3)
                    line(a, b, a, b - s * .5f, s);
            } else
                channel(id, a, b, s, mask, dir, c, parentAlpha, text == null && (id != 3 || i % 3 == 1));
            if (text != null)
                Fonts.outline.draw(text, a, b, Color.white, .65f, false, Align.center);
        }
    }
}
