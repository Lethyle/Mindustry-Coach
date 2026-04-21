package mod;

import arc.Core;
import arc.Events;
import arc.scene.ui.layout.Table;
import mindustry.game.EventType.StateChangeEvent;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.ui.dialogs.BaseDialog;

/**
 * In-game GUI elements shown only when a world/map is loaded.
 * Responsible for the persistent bottom-left Scan button.
 */
public class GameGUI {
    private Table scanTable = null;

    public GameGUI(){
        // Add Scan button when world loads
        Events.on(WorldLoadEvent.class, e -> Core.app.post(() -> {
            if (scanTable != null) return;
            scanTable = new Table();
            scanTable.left().bottom();
            // position a little inset from bottom-left
            scanTable.setPosition(8f, 8f);
            scanTable.button("Scan", () -> {
                BaseDialog dlg = new BaseDialog("Scan");
                dlg.cont.add("Placeholder: scan action").row();
                dlg.cont.button("Close", dlg::hide).size(120f,50f);
                dlg.show();
            }).size(120f,50f);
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
