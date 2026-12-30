/*
 * Build the settings dialog and its responsive controls reference.
 *
 * Referenced by OverlaySettings.
 * Uses CovePreview, OverlaySettings.
 */
package mod.ui;

import mod.ui.preview.CovePreview;
import arc.Core;
import arc.graphics.g2d.*;
import arc.scene.ui.Button;
import arc.scene.ui.layout.Scl;
import arc.util.Align;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.*;
import mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable;
import static mod.ui.OverlaySettings.*;

final class PlannerSettingsUI {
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
                        float aspect = CovePreview.aspect();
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
                                    b.update(() -> b.setChecked(preview.built() == built));
                                }
                            }).padBottom(10).row();
                            right.table(group -> {
                                group.touchable = arc.scene.event.Touchable.enabled;
                                group.update(() -> {
                                    if (!group.hasMouse())
                                        preview.hover(-1);
                                });
                                for (int i = 0; i < styles.length; i++) {
                                    int id = i;
                                    Button b = group.button(styles[i], Styles.togglet, () -> {
                                        preview.show(false);
                                        Core.settings.put(STYLE, styles[id]);
                                    }).size(244, 43).pad(3).get();
                                    b.hovered(() -> preview.hover(id));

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

}
