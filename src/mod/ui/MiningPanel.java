/*
 * Build the left panel and refresh its summary without replacing widgets under the pointer.
 *
 * Referenced by GameGUI.
 * Uses DestinationFlow, PlanDetails, PlannerButtons, GameGUI.
 */
package mod.ui;

import arc.input.*;
import arc.scene.ui.layout.*;
import mindustry.gen.Icon;
import arc.math.Mathf;
import mindustry.graphics.Pal;
import mod.HeatmapGenerator;
import static mod.HeatmapGenerator.catalog;

final class MiningPanel {
    private final GameGUI hud;

    MiningPanel(GameGUI hud) {
        this.hud = hud;
    }

    private Table construction;
    private arc.scene.Element footerButton;

    float dividerY(float edge) {
        float bottom = footerButton.parent.y + footerButton.y;
        return Math.round(bottom + footerButton.getHeight() + (bottom - edge));
    }

    private Cell<arc.scene.ui.ScrollPane> content;
    private mod.mining.MiningLayout displayed;

    private void section(Table t, String name) {
        t.table(row -> {
            row.add("[accent]" + name).left();
            row.image().color(Pal.accent).height(1).padLeft(10).growX();
        }).padTop(16).padBottom(4).growX().row();
    }

    private Table stat(Table t, String name, String value) {
        return t.table(row -> {
            row.add("[lightgray]" + name).growX().left();
            row.add(value).right();
        }).growX().padTop(4).get();
    }

    private void production(Table t, PlanDetails info) {
        var layout = info.layout;
        if (layout.forecast.hasTurrets()) {
            t.table(row -> {
                row.add("[accent]Production").left();
                row.image().color(Pal.accent).height(1).padLeft(10).padRight(8).growX();
                row.button(layout.forecast.mode.name(), PlannerButtons.text, layout.forecast::cycle).size(88, 36)
                        .with(PlannerTooltip.text("Cycle Live, Idle and Peak firing.\nBars show sustained delivery."));
            }).growX().padTop(10).padBottom(4).row();
        } else
            section(t, "Production");
        var amount = PlanDetails.rate(info.output);
        t.add(new mindustry.ui.Bar(() -> (layout.simulated() ? "Simulated " : "Est. ") + amount, () -> flowColor,
                () -> Mathf.clamp(info.output / Math.max(.001f, info.potential)))).height(25).growX().row();
        stat(t, "Drill potential", PlanDetails.rate(info.potential));
        t.row();
        float lost = (Math.round(info.potential * 100) - Math.round(info.output * 100)) / 100f;
        if (lost > (layout.simulated() && layout.reserved.isEmpty() ? 2f / 120f : 0)) {
            stat(t, "Undelivered", "[orange]" + PlanDetails.rate(lost));
            t.row();
        }
        if (!layout.reserved.isEmpty()) {
            stat(t, "Active target", PlanDetails.rate(layout.activeTarget()));
            t.row();
        }
        int missing = layout.handEdited ? layout.graph().missingPickups(false) : 0;
        if (missing > 0)
            t.add("[orange]" + missing + (missing == 1 ? " drill has no outlet" : " drills have no outlet")).left()
                    .row();
        if (layout.zeroDelivery())
            t.add("[orange]No items reached the destination during simulation. Check the route and spare capacity.[]")
                    .wrap().growX().row();
        section(t, "Destinations");
        int pending = layout.pendingTransport();
        if (pending < 0)
            t.add("[orange]Supporting route interrupted").wrap().growX().row();
        else if (pending > 0)
            t.add("[lightgray]Connected after construction\n" + pending + " pending transport "
                    + (pending == 1 ? "block" : "blocks")).wrap().growX().row();
        if (layout.forecast.shown != null && layout.forecast.shown.partial())
            t.add("[orange]Some connected blocks are outside the simulation.[]").wrap().growX().row();
        if (layout.evaluation != null && !layout.evaluation.finished)
            t.add("[lightgray]Calculating flow...").left().row();
    }

    private static final arc.graphics.Color flowColor = arc.graphics.Color.valueOf("389a87");

    private String inactive(mod.mining.MiningLayout layout, mod.planning.layout.ProductionGraph.Link e) {
        return layout.forks.containsKey(arc.math.geom.Point2.pack(e.x, e.y)) ? "Merged" : "Available";
    }

    static final int caseRowHeight = 46 + 2 * 6;

    void buildPanel(int w, int h, PlanDetails summary, boolean showPlan) {
        Table panel = hud.panel;
        float previous = content != null && displayed == HeatmapGenerator.layout ? content.get().getScrollY() : 0;
        panel.clearChildren();
        displayed = HeatmapGenerator.layout;
        construction = null;
        hud.renderer.inspect(null);
        hud.selectVein = null;
        panel.margin(8);
        panel.table(header -> {

            header.image(Icon.hammerSmall).size(20).padLeft(6);
            header.add("[accent]Mining planner").left().growX().padLeft(10);
            header.button(Icon.cancel, PlannerButtons.icon, 19, () -> {
                hud.expanded = false;
                hud.renderer.debug.close();
                if (hud.anchor == null)
                    hud.tools.palette = false;
            }).size(40).padLeft(4);
        }).growX().row();
        panel.image().color(Pal.accent).height(2).growX().padTop(4).row();
        if (!hud.renderer.debug.active()) {
            hud.selectVein = panel
                    .button(hud.picking ? "[accent]Click a vein   []Esc to cancel" : "Select vein   [lightgray]Ctrl+P",
                            Icon.hammerSmall, PlannerButtons.text, hud::pick)
                    .growX().padTop(6).height(40).get();
            panel.row();
        }
        content = panel.pane(t -> {
            t.top().defaults().padTop(4);
            if (hud.renderer.debug.active()) {
                t.table(row -> hud.renderer.debug.navigation(row, w - 24)).row();
            } else {
                var layout = HeatmapGenerator.layout;
                if (hud.picking) {
                    t.label(hud::pickHint).wrap().width(w - 32).left().pad(5).row();
                } else if (showPlan) {
                    if (layout.plan != null && (!layout.plan.steps.isEmpty() || layout.deliveryOnly)) {
                        t.table(row -> {
                            var item = layout.editable() ? mod.mining.MiningDemand.item(layout.graph().resource) : null;
                            if (item != null)
                                row.image(item.uiIcon).size(24).padRight(6);
                            row.add(item == null ? "Plan" : item.localizedName).left().growX();
                            row.add("[lightgray]" + (layout.zeroDelivery() ? "No delivery"
                                    : layout.options.size() > 1 && layout.options.get(0) == layout ? "Recommended"
                                            : layout.strategy))
                                    .right().ellipsis(true);
                        }).growX().padTop(12).row();
                        if (layout.editable()) {
                            production(t, summary);
                            var groups = DestinationFlow.groups(layout);
                            if (groups.isEmpty())
                                t.add("[orange]No destination connected").left().row();
                            int number = 0;
                            for (var group : groups) {
                                if (number > 0)
                                    t.image().color(arc.graphics.Color.gray).height(1).padTop(12).growX().row();
                                t.table(row -> {
                                    if (group.target != null)
                                        row.image(group.target.block.uiIcon).size(22).padRight(6);
                                    row.add(group.name()).left().growX().ellipsis(true);
                                    if (group.meters.size() > 1 && group.target != null)
                                        row.label(() -> PlanDetails
                                                .rate((float) group.meters.stream().mapToDouble(group::rate).sum()))
                                                .right();
                                    row.hovered(() -> hud.renderer.inspect(group.meters));
                                    row.exited(() -> hud.renderer.inspect(null));
                                }).growX().padTop(6).row();
                                for (var meter : group.meters) {
                                    int index = ++number;
                                    var control = group.controls.get(meter);
                                    t.table(row -> {
                                        row.add("[lightgray]Belt " + index).width(76).left();
                                        row.add(new mindustry.ui.Bar(
                                                () -> FlowLabels.reading(layout, meter, group.rate(meter)) + " / "
                                                        + PlanDetails.rate(meter.capacity),
                                                () -> hud.renderer.highlighted(meter) ? arc.graphics.Color.gold
                                                        : flowColor,
                                                () -> Mathf.clamp(group.rate(meter) / Math.max(.001f, meter.capacity))))
                                                .height(22).growX();
                                        row.clicked(() -> hud.renderer.pin(meter));
                                        if (layout.graph().outputs.stream().anyMatch(o -> o.exit == control))
                                            row.clicked(KeyCode.mouseRight, () -> hud.disconnect(layout, control));
                                        row.hovered(() -> hud.renderer.focus(meter, true));
                                        row.exited(() -> hud.renderer.focus(meter, false));
                                    }).with(PlannerTooltip.text(group.name() + "  " + meter.x + ", " + meter.y
                                            + "\nClick to pin, Shift-click to group.")).padTop(3).growX().row();
                                }
                                if (group.target != null)
                                    t.label(group::context).wrap().width(w - 26).left().row();
                            }
                            for (var o : layout.graph().outputs)
                                if (o.exit.kind >= 0 && !layout.connected(o.exit)) {
                                    var row = t.add("[lightgray]" + inactive(layout, o.exit)).left().padTop(3).get();
                                    row.clicked(() -> hud.renderer.pin(o.exit));
                                    row.clicked(KeyCode.mouseRight, () -> hud.disconnect(layout, o.exit));
                                    row.hovered(() -> hud.renderer.focus(o.exit, true));
                                    row.exited(() -> hud.renderer.focus(o.exit, false));
                                    t.row();
                                }
                        }
                        section(t, "Construction");
                        construction = t.table().growX().get();
                        t.row();
                        refreshDetails(summary);
                    } else
                        t.table(info -> info.label(hud::planStatus).wrap().width(w - 32).pad(8)).left().row();

                }
            }
        }).grow().minHeight(0);
        var body = content.get();
        // Empty style removes scrollbar tracks and their layout gutters.
        body.setStyle(new arc.scene.ui.ScrollPane.ScrollPaneStyle());
        body.setScrollingDisabled(true, false);
        body.setOverscroll(false, false);
        panel.row();
        if (hud.renderer.debug.paired())
            panel.table(hud.renderer.debug::pairControls).height(46).padTop(6).padBottom(6).growX().row();
        // Reserve the row here. The frame paints across the clipped margins.
        panel.add().height(4).padBottom(4).growX();
        panel.row();
        panel.table(row -> {
            row.defaults().pad(2);
            footerButton = row.button(Icon.listSmall, PlannerButtons.icon, () -> {
                hud.anchor = null;
                hud.picking = false;
                hud.browser.open();
            }).with(PlannerTooltip.text("Browse mining sites")).size(40).get();
            row.button(hud.renderer.visible() ? Icon.eyeSmall : Icon.eyeOffSmall, PlannerButtons.icon,
                    hud.renderer::toggle)
                    .with(PlannerTooltip
                            .text(hud.renderer.visible() ? "Hide the plan overlay" : "Show the plan overlay"))
                    .size(40);
            hud.renderer.debug.toggleButton(row, PlannerButtons.toggle);
            row.button("Tools", mindustry.ui.Styles.togglet, hud::toggleToolbar)
                    .checked(b -> hud.anchor != null && !hud.renderer.debug.active())
                    .disabled(b -> !showPlan || HeatmapGenerator.layout.plan == null
                            || HeatmapGenerator.layout.key() == null)
                    .with(PlannerTooltip
                            .text("Show or hide editing tools.\nBacktick (`) moves the toolbar to the cursor."))
                    .minWidth(0).height(40).growX();
            row.button("Dismiss", PlannerButtons.text, () -> catalog.dismiss(catalog.current()))
                    .disabled(b -> !showPlan).with(PlannerTooltip.text("Dismiss this recommendation")).minWidth(0)
                    .height(40).growX();
        }).growX().row();
        panel.setSize(Scl.scl(w), Scl.scl(h));
        panel.invalidateHierarchy();
        panel.validate();
        body.validate();
        body.setScrollY(previous);
        body.updateVisualScroll();
    }

    private void inspect(Table row, Object filter) {
        row.hovered(() -> hud.renderer.inspect(filter));
        row.exited(() -> hud.renderer.inspect(null));
    }

    void refreshDetails(PlanDetails info) {
        var t = construction;
        if (t == null)
            return;
        t.clearChildren();
        var layout = info.layout;
        if (!layout.transport) {
            inspect(stat(t, "Ore covered", layout.coverage + " / " + layout.total), layout);
            t.row();
        }
        info.blocks.forEach((block, count) -> {
            var element = t.table(row -> {
                row.image(block.uiIcon).size(22).padRight(6);
                row.add(block.localizedName).left().growX().ellipsis(true);
                row.add(String.valueOf(count)).right();
            }).growX().padTop(4).get();
            inspect(element, block);
            t.row();
        });
        if (layout.editable()) {
            var g = layout.graph();
            t.table(row -> {
                var a = row.table(r -> r.add("[#68e6bc]Collection " + g.collection.size())).left().get();
                row.add().growX();
                var b = row.table(r -> r.add("[#64bfff]Delivery " + g.delivery.size())).right().get();
                inspect(a, g.collection);
                inspect(b, g.delivery);
            }).growX().padTop(8).row();
        }
        if (!info.costs.isEmpty()) {
            t.table(row -> {
                row.add("[lightgray]Cost").left().growX();
                int n = 0;
                for (var entry : info.costs.entrySet()) {
                    if (n++ == 3) {
                        row.row();
                        row.add();
                    }
                    row.image(entry.getKey().uiIcon).size(20).padLeft(6);
                    row.add(entry.getValue().toString()).padLeft(3);
                }
            }).growX().padTop(8).padBottom(8).row();
        }
    }
}
