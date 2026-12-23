package mod.ui;

import arc.Core;
import arc.Events;
import arc.scene.ui.layout.Table;
import arc.util.Log;
import mindustry.game.EventType.StateChangeEvent;
import mindustry.game.EventType.WorldLoadEvent;
import mod.HeatmapGenerator;

/**
 * In-game GUI elements shown only when a world/map is loaded. Responsible for
 * the persistent bottom-left Scan button.
 */
public class GameGUI {
    private Table scanTable = null;

    public GameGUI() {
        PlacementRenderer renderer = new PlacementRenderer();
        PlanBrowser browser = new PlanBrowser(renderer);
        // Add Scan button when world loads
        Events.on(WorldLoadEvent.class, e -> Core.app.post(() -> {
            if (scanTable != null)
                return;
            scanTable = new Table();
            scanTable.left().bottom();
            // position a little inset from bottom-left
            scanTable.setPosition(8f, 8f);
            scanTable.button("Scan", () -> {
                Log.info("GameGUI: Scan button pressed");
                HeatmapGenerator.generateAndLabel();
            }).size(120f, 50f);
            String hide = "Hide suggestions", show = "Show suggestions";
            var toggle = scanTable.button(renderer.visible() ? hide : show, renderer::toggle).height(50f).padLeft(6f)
                    .get();
            toggle.update(() -> {
                String text = renderer.visible() ? hide : show;
                if (!text.contentEquals(toggle.getText()))
                    toggle.setText(text);
            });
            scanTable.row();
            scanTable.table(browser::controls).colspan(2).left();
            scanTable.row();
            scanTable.label(() -> {
                if (!renderer.visible())
                    return "";
                var plan = HeatmapGenerator.activePlan();
                if (plan == null || plan.steps.isEmpty())
                    return HeatmapGenerator.layout.status;
                var progress = renderer.progress;
                if (progress.conflicts > 0)
                    return "[scarlet]" + progress.conflicts + " conflicts[]   Checking layout...";
                if (progress.finished > 0) {
                    int total = plan.steps.size();
                    if (progress.finished == total)
                        return "[green]Plan complete[]   Scan for another";
                    return progress.finished + " / " + total + " built   Scan to refresh";
                }
                return plan.summary;
            }).colspan(2).left().padLeft(10f);
            Core.scene.add(scanTable);
        }));

        // Remove Scan button when returning to menu
        Events.on(StateChangeEvent.class, e -> {
            if (e.to == mindustry.core.GameState.State.menu) {
                Core.app.post(() -> {
                    if (scanTable != null) {
                        scanTable.remove();
                        scanTable = null;
                    }
                });
            }
        });
    }
}
