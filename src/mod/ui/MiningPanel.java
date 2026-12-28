/*
 * Build the left panel and refresh its summary without replacing widgets under the pointer.
 *
 * Referenced by GameGUI.
 * Uses PlanDetails, PlannerButtons, GameGUI.
 */
package mod.ui;

import arc.Core;
import arc.input.*;
import arc.scene.event.Touchable;
import arc.scene.ui.layout.*;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.math.Mathf;
import mindustry.graphics.Pal;
import mod.HeatmapGenerator;
import static mod.HeatmapGenerator.catalog;

final class MiningPanel {
    private final GameGUI hud;

    MiningPanel(GameGUI hud) {
        this.hud = hud;
    }

    private arc.scene.ui.Label planDetails;
    private static final arc.graphics.Color flowColor = arc.graphics.Color.valueOf("389a87");

    private String inactive(mod.mining.MiningLayout layout, mod.planning.layout.ProductionGraph.Link e) {
        return layout.forks.containsKey(arc.math.geom.Point2.pack(e.x, e.y)) ? "Merged" : "Available";
    }

    private String outputHint(mod.mining.MiningLayout layout, mod.planning.layout.ProductionGraph.Link e) {
        var d = layout.assignments.getOrDefault(arc.math.geom.Point2.pack(e.x, e.y), layout.destination);
        String target = !layout.connected(e) ? inactive(layout, e)
                : d == null ? "Core"
                        : (d.building == null ? "Tile" : d.building.block.localizedName) + "  " + d.x + ", " + d.y;
        return target + "\nClick to pin, Shift-click to group."
                + (layout.handEdited || layout.deliveryOnly || !layout.connected(e) ? ""
                        : "\nRight-click to disconnect.");
    }

    static final int caseRowHeight = 46 + 2 * 6;

    void buildPanel(int w, int h, String summary, boolean showPlan) {
        Table panel = hud.panel;
        panel.clearChildren();
        planDetails = null;
        panel.margin(8);
        panel.table(header -> {

            var grip = header.table(Styles.black3, t -> {
                t.image(Icon.hammerSmall).size(20).padLeft(10);
                t.add("[accent]Mining planner").left().growX().padLeft(10);
            }).growX().height(40).get();
            grip.touchable = Touchable.enabled;
            grip.addListener(new InputListener() {
                float offset;

                public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                    offset = event.stageY - panel.y - panel.getHeight() + Scl.scl(28);
                    return button == KeyCode.mouseLeft;
                }

                public void touchDragged(InputEvent event, float x, float y, int pointer) {
                    hud.placement.headerY = Mathf.clamp(event.stageY - offset, panel.getHeight() - Scl.scl(28),
                            Core.scene.getHeight() - Scl.scl(28)) / Core.scene.getHeight();
                }

                public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button) {
                    Core.settings.put("coach-hammer-y", hud.placement.headerY);
                }
            });
            header.button(Icon.cancel, PlannerButtons.icon, 19, () -> {
                hud.expanded = false;
                hud.renderer.debug.close();
                if (hud.anchor == null)
                    hud.tools.palette = false;
            }).size(40).padLeft(4);
        }).growX().row();
        panel.image().color(Pal.accent).height(2).growX().padTop(4).row();
        var body = panel.pane(t -> {
            t.top().defaults().padTop(5);
            if (hud.renderer.debug.active()) {
                t.table(row -> hud.renderer.debug.navigation(row, w - 24)).row();
            } else {
                hud.selectVein = t
                        .button(hud.picking ? "[accent]Click a vein   []Esc to cancel"
                                : "Select vein   [lightgray]Ctrl+P", Icon.hammerSmall, PlannerButtons.text, hud::pick)
                        .growX().height(40).get();
                t.row();
                var layout = HeatmapGenerator.layout;
                if (hud.picking) {
                    t.label(hud::pickHint).wrap().width(w - 32).left().pad(5).row();
                } else if (showPlan) {
                    if (layout.plan != null && (!layout.plan.steps.isEmpty() || layout.deliveryOnly)) {
                        t.table(Styles.black3,
                                label -> label
                                        .add("[lightgray]"
                                                + (layout.options.size() > 1 && layout.options.get(0) == layout
                                                        ? "Recommended"
                                                        : "Recommended".equals(layout.strategy)
                                                                && layout.options.size() > 1 ? "Original layout"
                                                                        : layout.strategy)
                                                + "[]" + ("   " + PlanDetails.increase(layout)))
                                        .pad(5).left().growX())
                                .growX().row();
                        t.table(Styles.black3,
                                info -> planDetails = info.add(summary).wrap().width(w - 32).pad(8).left().get())
                                .growX().row();
                        if (layout.editable()) {
                            t.label(() -> layout.evaluation != null && !layout.evaluation.finished
                                    ? "[lightgray]Calculating flow..."
                                    : layout.simulated() ? "[lightgray]Simulated belt flow"
                                            : "[lightgray]~ Estimated belt flow")
                                    .left().row();
                            int number = 0;
                            for (var o : layout.graph().outputs) {
                                if (o.exit.kind < 0)
                                    continue;
                                int index = ++number;
                                t.table(Styles.black3, row -> {
                                    row.add("[lightgray]Out " + index).width(62).left();
                                    row.add(new mindustry.ui.Bar(
                                            () -> !layout.connected(o.exit) ? inactive(layout, o.exit)
                                                    : FlowLabels.reading(layout, o.exit,
                                                            PlanDetails.flow(layout, o.exit)) + " / "
                                                            + PlanDetails.rate(o.exit.capacity),
                                            () -> hud.renderer.highlighted(o.exit) ? arc.graphics.Color.gold
                                                    : flowColor,
                                            () -> !layout.connected(o.exit) ? 0f
                                                    : arc.math.Mathf.clamp(PlanDetails.flow(layout, o.exit)
                                                            / Math.max(.001f, o.exit.capacity))))
                                            .height(22).growX();
                                    row.clicked(() -> hud.renderer.pin(o.exit));
                                    row.clicked(KeyCode.mouseRight, () -> hud.disconnect(layout, o.exit));
                                    row.hovered(() -> hud.renderer.focus(o.exit, true));
                                    row.exited(() -> hud.renderer.focus(o.exit, false));
                                }).tooltip(outputHint(layout, o.exit)).padTop(2).growX().row();
                            }
                        }
                    } else
                        t.table(Styles.black3, info -> info.label(hud::planStatus).wrap().width(w - 32).pad(8)).left()
                                .row();

                }
            }
        }).height(h - 112 - (hud.renderer.debug.paired() ? caseRowHeight : 0)).growX().get();
        body.setScrollingDisabled(true, false);
        body.setFadeScrollBars(true);
        panel.row();
        // Case actions remain available after closing the trace viewer.
        if (hud.renderer.debug.paired())
            panel.table(hud.renderer.debug::pairControls).height(46).padTop(6).padBottom(6).growX().row();
        panel.image().color(arc.graphics.Color.gray).height(1).growX().row();
        panel.table(row -> {
            row.defaults().pad(2);
            row.button(Icon.listSmall, PlannerButtons.icon, () -> {
                hud.anchor = null;
                hud.picking = false;
                hud.browser.open();
            }).tooltip("Browse mining sites").size(40);
            row.button(hud.renderer.visible() ? Icon.eyeSmall : Icon.eyeOffSmall, PlannerButtons.icon,
                    hud.renderer::toggle)
                    .tooltip(hud.renderer.visible() ? "Hide the plan overlay" : "Show the plan overlay").size(40);
            hud.renderer.debug.toggleButton(row, PlannerButtons.toggle);
            row.button("Tools", mindustry.ui.Styles.togglet, hud::toggleToolbar)
                    .checked(b -> hud.anchor != null && !hud.renderer.debug.active())
                    .disabled(b -> HeatmapGenerator.layout.plan == null || HeatmapGenerator.layout.key() == null)
                    .tooltip("Show or hide editing tools.\nBring offscreen tools back to your unit.").minWidth(0)
                    .height(40).growX();
            row.button("Dismiss", PlannerButtons.text, () -> catalog.dismiss(catalog.current()))
                    .disabled(b -> !showPlan).tooltip("Dismiss this recommendation").minWidth(0).height(40).growX();
        }).growX().row();
        panel.setSize(Scl.scl(w), Scl.scl(h));
        panel.invalidateHierarchy();
    }

    void refreshDetails(String summary) {
        if (planDetails != null)
            planDetails.setText(summary);
    }
}
