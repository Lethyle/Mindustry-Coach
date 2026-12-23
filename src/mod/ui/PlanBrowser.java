package mod.ui;

import arc.Core;
import arc.scene.ui.layout.Table;
import mindustry.Vars;
import mindustry.ui.dialogs.BaseDialog;
import mod.HeatmapGenerator;
import mod.planning.NativeQueue;
import static mod.HeatmapGenerator.catalog;

final class PlanBrowser {
    private final PlacementRenderer renderer;

    PlanBrowser(PlacementRenderer renderer) {
        this.renderer = renderer;
    }

    void showOverlay() {
        if (!renderer.visible())
            renderer.toggle();
    }

    void controls(Table row) {
        row.button("Plans", this::open).width(106).height(46);
        row.button("<", () -> {
            showOverlay();
            catalog.move(-1);
        }).size(46);
        row.button(">", () -> {
            showOverlay();
            catalog.move(1);
        }).size(46);
        row.button("[green]Accept & Build", () -> {
            String result = NativeQueue.submit(HeatmapGenerator.activePlan());
            Vars.ui.showInfoToast(result, 4f);
            if (result.startsWith("Queued "))
                renderer.handOff();
        }).height(46).width(180).disabled(b -> !renderer.visible() || HeatmapGenerator.activePlan() == null);
        row.button("Dismiss", () -> catalog.dismiss(catalog.current())).width(120).height(46)
                .disabled(b -> !renderer.visible() || catalog.current() == null);
    }

    private void open() {
        BaseDialog dialog = new BaseDialog("Coach  /  Mining plans");
        dialog.cont.button("Recommended", () -> {
            dialog.hide();
            showOverlay();
            catalog.select(null);
        }).growX().height(46).row();
        dialog.cont.pane((Table list) -> {
            if (catalog.entries().isEmpty())
                list.add("No mining sites available");
            for (var e : catalog.entries()) {
                boolean skip = catalog.dismissed(e.key);
                list.left();
                list.add((e.key.equals(catalog.current()) ? "[accent]" : "") + e.name + "  " + e.x + ", " + e.y + "[]")
                        .left().width(205);
                list.add(skip ? "[gray]Dismissed"
                        : e.priority == 2 ? "[lightgray]Supplied"
                                : e.priority == 1 ? "[accent]Produced" : "[green]No supply")
                        .width(145);
                list.button("Locate", () -> {
                    dialog.hide();
                    Vars.control.input.panCamera(arc.util.Tmp.v1.set(e.x * Vars.tilesize, e.y * Vars.tilesize));
                }).width(110).height(48);
                list.button(skip ? "Restore" : "Preview", () -> {
                    dialog.hide();
                    showOverlay();
                    catalog.select(e.key);
                }).width(120).height(48).row();
            }
        }).width(610).height(Math.min(Core.graphics.getHeight() * .5f, 460));
        dialog.addCloseButton();
        dialog.show();
    }
}