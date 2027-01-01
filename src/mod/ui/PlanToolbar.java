/*
 * Build the floating controls and synchronize costs with the hovered construction subset.
 *
 * Referenced by GameGUI.
 * Uses PlanDetails, PlannerButtons.
 */
package mod.ui;

import arc.input.*;
import arc.scene.ui.layout.*;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import arc.scene.style.TextureRegionDrawable;
import arc.math.Mathf;
import mindustry.world.blocks.production.Drill;
import mod.HeatmapGenerator;
import static mod.HeatmapGenerator.catalog;

final class PlanToolbar {
    private final GameGUI hud;
    boolean palette, belts;

    PlanToolbar(GameGUI hud) {
        this.hud = hud;
    }

    private arc.scene.ui.ImageButton drillButton;
    private final java.util.Map<mindustry.type.Item, Integer> costs = new java.util.LinkedHashMap<>();

    private void move(int delta) {
        var current = HeatmapGenerator.layout;
        hud.browser.showOverlay();
        HeatmapGenerator.variant(Math.floorMod(current.options.indexOf(current) + delta, current.options.size()));
    }

    private void arrow(Table row, int delta) {
        var region = new arc.graphics.g2d.TextureRegion(Icon.leftOpen.getRegion());
        if (delta > 0)
            region.flip(true, false);
        var icon = new TextureRegionDrawable(region);
        var button = row.button(icon, PlannerButtons.icon, 18, () -> move(delta)).size(42)
                .disabled(b -> HeatmapGenerator.layout.options.size() < 2).get();
        button.margin(0);
        button.getImageCell().pad(0).center();
        button.getImage().setAlign(arc.util.Align.center);
    }

    private void queue(boolean drills) {
        queue(drills, false);
    }

    private void queue(boolean drills, boolean collection) {
        palette = false;
        if (hud.browser.queue(drills, collection)) {
            hud.anchor = null;
            hud.expanded = hud.picking = true;
            hud.renderer.debug.close();
        }
    }

    private arc.scene.ui.Button collectionButton, drillsButton;
    private Table costBox;

    private final java.util.Map<mindustry.type.Item, arc.scene.ui.Label> costLabels = new java.util.LinkedHashMap<>();
    private boolean costDrills, costCollection;
    private arc.scene.ui.Button fewer, more, bridge;

    private void showCosts(java.util.Map<mindustry.type.Item, Integer> values) {
        if (costDrills == hud.renderer.drillsOnly && costCollection == hud.renderer.collectionOnly
                && costLabels.keySet().equals(values.keySet())) {
            values.forEach((item, count) -> costLabels.get(item).setText(count.toString()));
            return;
        }
        costDrills = hud.renderer.drillsOnly;
        costCollection = hud.renderer.collectionOnly;
        costLabels.clear();
        costBox.clearChildren();
        if (values.isEmpty())
            return;
        if (hud.renderer.collectionOnly) {
            String warning = HeatmapGenerator.layout.collectionWarning();
            if (!warning.isEmpty())
                costBox.add(warning).row();
        }
        var row = new Table();
        row.add(hud.renderer.drillsOnly ? "[lightgray]Drills"
                : hud.renderer.collectionOnly
                        ? (HeatmapGenerator.layout.transport ? "[lightgray]Collection"
                                : "[lightgray]Drills + collection")
                        : "[lightgray]Cost")
                .padRight(8);
        for (var entry : values.entrySet()) {
            var item = entry.getKey();
            row.image(item.uiIcon).size(18).with(PlannerTooltip.text(item.localizedName));
            costLabels.put(item, row.add(String.valueOf(entry.getValue())).padLeft(3).padRight(7).get());
        }
        if (row.getPrefWidth() > Scl.scl(388))
            costBox.pane(row).grow().get().setScrollingDisabled(false, true);
        else
            costBox.add(row);
    }

    private void previewSubset(mod.mining.MiningLayout layout) {
        boolean enabled = hud.toolbar.visible && costBox != null && layout.plan != null && hud.renderer.visible()
                && !hud.picking;
        // Hover previews the cost of the selected build stage.
        boolean drills = enabled && drillsButton != null && drillsButton.isOver();
        boolean collect = enabled && collectionButton != null && collectionButton.isOver();
        if (hud.renderer.drillsOnly == drills && hud.renderer.collectionOnly == collect)
            return;
        hud.renderer.drillsOnly = drills;
        hud.renderer.collectionOnly = collect;
        if (costBox != null && layout.plan != null)
            showCosts(drills || collect ? layout.subset(drills, collect).materials() : costs);
    }

    void build(Table t) {
        var layout = HeatmapGenerator.layout;
        var drill = layout.drill == null ? HeatmapGenerator.drillType() : layout.drill;
        int outputs = layout.editable() ? layout.connectedCount() : 0;
        int minimum = layout.editable() ? layout.exports() : 0;
        buildPalette(layout, drill);
        buildNavigation(t, layout, drill);
        buildOutputControls(t, layout, outputs, minimum);
        buildSummary(t, layout);
        buildActions(t, layout, outputs, minimum);
    }

    private void buildPalette(mod.mining.MiningLayout layout, Drill drill) {
        if (palette && belts) {
            for (var b : new mindustry.world.Block[] { mindustry.content.Blocks.conveyor,
                    mindustry.content.Blocks.titaniumConveyor })
                if (mod.mining.MiningDemand.available(b))
                    hud.drillMenu.button(new TextureRegionDrawable(b.uiIcon), PlannerButtons.toggle, 26, () -> {
                        palette = false;
                        catalog.belt = (mindustry.world.blocks.distribution.Conveyor) b;
                        HeatmapGenerator.refreshSelection();
                    }).checked(b == hud.belt()).size(46).with(PlannerTooltip.text(b.localizedName));
        } else if (palette && !layout.transport) {
            hud.drillMenu.table(row -> {
                int count = 0;
                for (var b : Vars.content.blocks()) {
                    if (!(b instanceof Drill candidate) || !mod.mining.MiningDemand.available(candidate)
                            || !layout.supports(candidate))
                        continue;
                    if (count++ % 5 == 0 && count > 1)
                        row.row();
                    row.button(new TextureRegionDrawable(b.uiIcon), PlannerButtons.toggle, 26, () -> {
                        palette = false;
                        hud.browser.showOverlay();
                        HeatmapGenerator.chooseDrill((Drill) b);
                    }).checked(b == drill).size(46).with(PlannerTooltip.text(b.localizedName));
                }
            }).row();
        }
    }

    private void buildNavigation(Table t, mod.mining.MiningLayout layout, Drill drill) {
        t.table(row -> {
            row.defaults().pad(2).height(42);
            drillButton = row.button(new TextureRegionDrawable(drill.uiIcon), PlannerButtons.icon, 26, () -> {
                palette = !palette || belts;

                belts = false;
                hud.state = -1;
            }).width(44).disabled(b -> layout.transport)
                    .with(PlannerTooltip.text(layout.transport ? "Drills fixed" : "Change drill")).get();
            var button = row.button(new TextureRegionDrawable(hud.belt().uiIcon), PlannerButtons.icon, 26, () -> {
                palette = !palette || !belts;

                belts = true;
                hud.state = -1;
            }).width(44).disabled(b -> layout.deliveryOnly).with(PlannerTooltip.text("Change conveyor")).get();
            if (belts)
                drillButton = button;
            arrow(row, -1);
            row.table(Styles.black3,
                    number -> number.add(layout.plan == null ? "-"
                            : "[accent]" + (layout.options.indexOf(layout) + 1) + "[] / " + layout.options.size())
                            .width(68).labelAlign(arc.util.Align.center))
                    .height(42);
            arrow(row, 1);
            bridge = row.button(new TextureRegionDrawable(mindustry.content.Blocks.itemBridge.uiIcon),
                    PlannerButtons.toggle, 26, () -> {
                        catalog.bridges = !catalog.bridges;
                        if (layout.transport)
                            HeatmapGenerator.refreshSelection();
                        else
                            catalog.select(catalog.current());
                    }).checked(catalog.bridges).disabled(b -> layout.deliveryOnly).width(44)
                    .with(PlannerTooltip.text(catalog.bridges ? "Use bridges" : "No new bridges")).get();
            row.button(Icon.effect, PlannerButtons.toggle, 23, () -> {
                hud.aim(true);
                String click = hud.movementInput(KeyCode.mouseLeft) ? "Alt+Click" : "Click";
                int pinned = hud.renderer.pinnedExits().size();
                String target = pinned > 1 ? "building for " + pinned + " outputs"
                        : pinned == 1 ? "destination for pinned output" : "destination";
                mod.ui.PlannerNotice.show(click + " to pick " + target + "   Ctrl+Scroll to rotate   Esc to cancel",
                        3f);
            }).checked(b -> hud.aiming || catalog.delivery != null || !layout.assignments.isEmpty()).width(44)
                    .disabled(b -> layout.handEdited)
                    .with(PlannerTooltip.text(layout.handEdited ? "Drag the last belt to move its destination"
                            : "Choose destination for a pinned output or all connected outputs"));
            row.button(Icon.cancel, PlannerButtons.icon, 16, () -> {
                hud.anchor = null;
                palette = false;
            }).width(40);
        }).row();
    }

    // Players can park outputs even when the remaining belts limit production.
    private void buildOutputControls(Table t, mod.mining.MiningLayout layout, int outputs, int minimum) {
        if (!layout.deliveryOnly && minimum > 0)
            t.table(row -> {
                row.defaults().height(36).pad(2);
                row.button(Icon.refreshSmall, PlannerButtons.icon, 15, () -> {
                    if (!HeatmapGenerator.resetPlan())
                        PlannerNotice.show("Original layout no longer fits", 2f);
                }).size(36).disabled(b -> !HeatmapGenerator.canReset())
                        .with(PlannerTooltip.text("Reset plan   Ctrl+Z to undo"));
                fewer = row
                        .button("-", PlannerButtons.text,
                                () -> HeatmapGenerator.edit(-1, outputs - 1, layout.destination))
                        .width(38).disabled(b -> layout.handEdited || outputs <= 0).get();
                row.add("Connected   [accent]" + outputs + "[] / " + minimum).width(194)
                        .labelAlign(arc.util.Align.center);
                more = row
                        .button("+", PlannerButtons.text,
                                () -> HeatmapGenerator.edit(-1, outputs + 1, layout.destination))
                        .width(38).disabled(b -> layout.handEdited || outputs >= minimum).get();
                row.add().size(36);
            }).row();
        if (!layout.deliveryOnly && catalog.modular)
            t.table(row -> {
                row.button("-", PlannerButtons.text, () -> {
                    catalog.lanes--;
                    HeatmapGenerator.refreshSelection();
                }).size(36).disabled(b -> catalog.lanes <= 1 || layout.transport);
                row.add(catalog.lanes + (catalog.lanes == 1 ? " full belt" : " full belts")).width(210)
                        .labelAlign(arc.util.Align.center);
                row.button("+", PlannerButtons.text, () -> {
                    catalog.lanes++;
                    HeatmapGenerator.refreshSelection();
                }).size(36).disabled(b -> layout.transport || catalog.lanes >= 4);
            }).row();
    }

    private void buildSummary(Table t, mod.mining.MiningLayout layout) {
        if (layout.plan != null) {
            String summary = layout.deliveryOnly ? "Delivery   Collection fixed"
                    : layout.transport ? "Transport   " + layout.drills.size() + " fixed drills"
                            : (layout.lanes > 0 ? layout.coverage : layout.coverage + "/" + layout.total)
                                    + " ore   [lightgray]" + layout.drills.size() + " drills";
            t.table(Styles.black3,
                    info -> info.add(summary).growX().labelAlign(arc.util.Align.center).pad(5).ellipsis(true))
                    .width(388).height(30).pad(2).row();
        }

        t.table(Styles.black3, cost -> {
            costBox = cost;
            costLabels.clear();
            showCosts(costs);
        }).width(388).height(30).pad(2).row();
    }

    private void buildActions(Table t, mod.mining.MiningLayout layout, int outputs, int minimum) {
        if (!layout.deliveryOnly && outputs > 0 && !layout.graph().delivery.isEmpty()) {
            collectionButton = t
                    .button(layout.transport ? "Queue collection" : "Drills + collection", PlannerButtons.text,
                            () -> queue(false, true))
                    .height(38).width(388)
                    .disabled(b -> !hud.renderer.visible() || hud.picking || HeatmapGenerator.awaitingPlan()).get();
            t.row();
        }
        t.table(actions -> {
            actions.defaults().pad(2);
            if (layout.transport) {
                boolean paused = minimum > 0 && outputs == 0;
                actions.button(
                        layout.deliveryOnly ? paused ? "Choose destination" : "[accent]Queue delivery"
                                : paused ? "[accent]Queue collection" : "[accent]Queue transport",
                        PlannerButtons.text, () -> {
                            if (layout.deliveryOnly && paused)
                                hud.aim(true);
                            else
                                queue(false, paused);
                        }).height(46).width(388).disabled(b -> layout.plan == null || !hud.renderer.visible()
                                || hud.picking || HeatmapGenerator.awaitingPlan());
                return;
            }
            actions.button(minimum > 0 && outputs == 0 ? "[accent]Queue collection" : "[accent]Queue plan",
                    PlannerButtons.text, () -> queue(false, minimum > 0 && outputs == 0)).height(46).width(192)
                    .disabled(b -> layout.plan == null || !hud.renderer.visible() || hud.picking
                            || HeatmapGenerator.awaitingPlan())
                    .get();
            drillsButton = actions.button("Drills only", PlannerButtons.text, () -> queue(true)).height(46).width(192)
                    .disabled(b -> layout.plan == null || !hud.renderer.visible() || hud.picking
                            || HeatmapGenerator.awaitingPlan())
                    .get();
        }).row();
    }

    // Updating labels in place keeps the active tooltip open.
    PlanDetails refresh(mod.mining.MiningLayout layout) {
        costs.clear();
        var summary = new PlanDetails(layout, costs);

        if (costBox != null)
            showCosts(hud.renderer.drillsOnly || hud.renderer.collectionOnly
                    ? layout.subset(hud.renderer.drillsOnly, hud.renderer.collectionOnly).materials()
                    : costs);
        return summary;
    }

    PlanDetails reset(mod.mining.MiningLayout layout, boolean showPlan) {
        costs.clear();
        fewer = more = bridge = null;
        collectionButton = drillsButton = null;
        costBox = null;
        hud.renderer.drillsOnly = hud.renderer.collectionOnly = false;
        hud.drillMenu.clearChildren();
        drillButton = null;
        return showPlan && layout.plan != null ? new PlanDetails(layout, costs) : null;
    }

    void update(mod.mining.MiningLayout layout, float sw) {
        HeatmapGenerator.hint = !hud.toolbar.visible ? null
                : bridge != null && bridge.isOver() ? "bridge"
                        : fewer != null && (fewer.isOver() || more.isOver()) ? "outputs"
                                : belts && palette ? "belt" : null;
        previewSubset(layout);
        hud.drillMenu.visible = palette && drillButton != null && (belts || !layout.transport)
                && (hud.anchor != null ? hud.toolbar.visible : hud.panel.visible);
        if (hud.drillMenu.visible) {
            hud.drillMenu.pack();
            var point = drillButton.localToStageCoordinates(arc.util.Tmp.v1.setZero());
            HudPlacement.place(hud.drillMenu, Mathf.clamp(point.x, 0, sw - hud.drillMenu.getWidth()),
                    point.y + drillButton.getHeight() + Scl.scl(6));
        }
    }
}
