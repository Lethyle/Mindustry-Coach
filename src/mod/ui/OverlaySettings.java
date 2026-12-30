/*
 * Store player choices for overlay appearance and rate visibility.
 *
 * Referenced by PlacementRenderer, FlowLabels, GameGUI.
 * Uses CovePreview, PlannerSprite.
 */
package mod.ui;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.*;

import arc.scene.ui.Button;
import arc.scene.ui.layout.Scl;
import arc.util.Align;
import mindustry.Vars;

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
            CovePreview preview = new CovePreview();
            Vars.ui.settings.shown(preview::shown);
            Vars.ui.settings.hidden(preview::hidden);
            arc.Events.on(mindustry.game.EventType.DisposeEvent.class, event -> preview.dispose());
            arc.util.Time.runTask(60f, preview::preload);
            t.pref(new SettingsTable.Setting(STYLE) {
                public void add(SettingsTable table) {
                    table.table(layout -> {
                        float aspect = CoveSimulation.aspect();
                        int width = Core.graphics.getWidth(), height = Core.graphics.getHeight();
                        float scale = Scl.scl();
                        layout.update(() -> {
                            if (width != Core.graphics.getWidth() || height != Core.graphics.getHeight()
                                    || scale != Scl.scl())
                                table.rebuild();
                        });
                        float available = width / scale - 92;
                        boolean stack = available < 740;
                        float w = Math.min(stack ? available : available - 290,
                                Math.max(420, (height / scale - 410) * aspect));
                        layout.table(left -> {
                            left.add(preview).size(w, w / aspect).pad(7).row();
                        });
                        if (stack)
                            layout.row();
                        layout.table(right -> {
                            right.add("[accent]Planning overlay").padBottom(8).row();
                            right.table(tabs -> {
                                for (int i = 0; i < 2; i++) {
                                    boolean built = i == 1;
                                    var b = tabs
                                            .button(built ? "Built" : "Plan", Styles.togglet, () -> preview.show(built))
                                            .size(119, 43).pad(3).get();
                                    b.update(() -> b.setChecked(preview.built == built));
                                }
                            }).padBottom(10).row();
                            right.table(group -> {
                                group.touchable = arc.scene.event.Touchable.enabled;
                                group.update(() -> {
                                    if (!group.hasMouse())
                                        preview.hover = -1;
                                });
                                for (int i = 0; i < styles.length; i++) {
                                    int id = i;
                                    Button b = group.button(styles[i], Styles.togglet, () -> {
                                        preview.show(false);
                                        Core.settings.put(STYLE, styles[id]);
                                    }).size(244, 43).pad(3).get();
                                    b.hovered(() -> preview.hover = id);

                                    b.update(() -> b.setChecked(style() == id));
                                    group.row();
                                }

                            }).row();
                            right.check("High contrast", contrast(), enabled -> {
                                preview.show(false);
                                Core.settings.put(CONTRAST, enabled);
                            }).pad(10).row();
                            right.add("[accent]Flow values").padTop(6).row();
                            right.table(row -> {
                                row.button(Icon.left, () -> {
                                    preview.show(false);
                                    cycle(-1);
                                }).size(40);
                                row.label(() -> modes[mode()]).width(172).labelAlign(Align.center);
                                row.button(Icon.right, () -> {
                                    preview.show(false);
                                    cycle(1);
                                }).size(40);
                            }).pad(5).row();
                            right.label(() -> "[lightgray]" + descriptions[mode()]).wrap().width(245)
                                    .labelAlign(Align.center).height(54).row();
                            // Mindustry appends the reset button after building the category.
                            right.table(slot -> slot.update(() -> {
                                if (slot.getChildren().isEmpty() && table.getChildren().peek() instanceof Button reset)
                                    slot.add(reset).width(244).margin(14);
                            })).padTop(10);

                        }).padLeft(stack ? 0 : 24);
                    }).padBottom(12).row();
                    table.add("[accent]Controls").padBottom(6).row();
                    float available = Core.graphics.getWidth() / Scl.scl() - 92;
                    int columns = available >= 1570 ? 4 : available >= 830 ? 2 : 1;
                    table.table(keys -> {
                        for (int i = 0; i < controls.length; i++) {
                            int col = i % columns;
                            if (i > 0 && col == 0)
                                keys.row();
                            ControlGroup section = controls[i];
                            keys.table(group -> {
                                group.add("[accent]" + section.title).colspan(2).left().padBottom(5).row();
                                for (String[] row : section.rows) {
                                    group.add(row[0]).left().padRight(16).padTop(3).padBottom(3);
                                    group.add("[lightgray]" + row[1]).left().row();
                                }
                            }).top().left().pad(6, col == 0 ? 0 : 52, 12, 0);
                        }
                    }).row();
                }
            });
            // Keep the native category reset aware of the controls in the shared layout.
            for (String key : new String[] { CONTRAST, FLOW })
                t.pref(new SettingsTable.Setting(key) {
                    public void add(SettingsTable table) {
                    }
                });
        });
    }

    private static final class ControlGroup {
        final String title;
        final String[][] rows;

        ControlGroup(String title, String[][] rows) {
            this.title = title;
            this.rows = rows;
        }
    }

    private static final ControlGroup[] controls = {
            new ControlGroup("Planner basics",
                    new String[][] { { "Select vein", "Ctrl+P" }, { "Recall toolbar", "Backtick" },
                            { "Cancel drag", "Esc" }, { "Undo edit", "Ctrl+Z" }, { "Redo edit", "Ctrl+Y" } }),
            new ControlGroup("Conveyors",
                    new String[][] { { "Move segment", "Drag belt" }, { "Keep corners", "Shift+drag" },
                            { "Route via tile", "Alt+drag" }, { "Move bridge", "Drag bridge end" },
                            { "Restore belt if isolated", "Click junction" } }),
            new ControlGroup("Branches",
                    new String[][] { { "Add branch", "Ctrl+drag" }, { "Pick branch block", "Ctrl+click" },
                            { "Change block or filter", "Click branch" }, { "Remove branch", "Right-click end" } }),
            new ControlGroup("Outputs and flow",
                    new String[][] { { "Move output", "Drag diamond" }, { "Move destination", "Drag square" },
                            { "Pin flow", "Click output" }, { "Group outputs", "Shift+click" } }) };

    static void cycle(int d) {
        Core.settings.put(FLOW, modes[Math.floorMod(mode() + d, modes.length)]);
    }

    // Mask bits E,N,W,S. Only connected faces open the perimeter.
    static float stroke(float width) {
        if (mod.compat.DepthustryView.terrainStrokes())
            return width;
        return Math.max(width, Math.min(Vars.tilesize * .19f, 1.25f * Core.camera.width / Core.graphics.getWidth()));
    }

    static void junction(int style, float x, float y, float s, int mask, Color route, Color mark, float alpha) {
        int tint = Draw.getColor().rgba8888();
        if (style != 0)
            channel(style, x, y, s, mask, 0, route, alpha, false);
        Draw.color(mark, alpha);
        PlannerSprite.junction.draw(x, y, s * .68f, 0, style);
        Draw.color(tint);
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

}
