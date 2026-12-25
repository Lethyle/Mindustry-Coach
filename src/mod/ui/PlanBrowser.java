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
        renderer.requestPreview();
    }

    boolean queue(boolean drills) {
        var plan = HeatmapGenerator.activePlan();
        if (!renderer.planRequested() || plan == null || !renderer.visible())
            return false;
        String result = NativeQueue.submit(drills ? plan.drillsOnly() : plan);
        if (result.equals("World changed. Refreshing preview") || result.startsWith("Blocked "))
            HeatmapGenerator.refreshSelection();
        Vars.ui.showInfoToast(result, 4f);
        if (drills && (result.startsWith("Queued ") || result.equals("Already built or queued"))) {
            HeatmapGenerator.planTransport();
        } else if (result.startsWith("Queued ")) {
            renderer.handOff();
            return true;
        }
        return false;
    }

    void open() {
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
