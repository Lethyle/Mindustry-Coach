package mod;

import arc.Core;
import arc.Events;
import arc.util.Time;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.ui.dialogs.BaseDialog;

/**
 * Small helper that displays a placeholder dialog when the game menu loads.
 */
public class MenuGUI {
    private boolean shown = false;

    public MenuGUI(){
        Events.on(ClientLoadEvent.class, e -> {
            if (shown) return;
            shown = true;
            // delay a short while to ensure UI is ready
            Time.runTask(10f, () -> Core.app.post(() -> {
                BaseDialog dialog = new BaseDialog("Mindustry Coach");
                dialog.cont.add("Placeholder: main menu").row();
                dialog.cont.button("OK", dialog::hide).size(120f, 50f);
                dialog.show();
            }));
        });
    }
}
