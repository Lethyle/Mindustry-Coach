package mod;

import arc.Core;
import arc.Events;
import mindustry.game.EventType;
import mindustry.ui.dialogs.BaseDialog;

/**
 * Small helper that displays a placeholder dialog when the game menu loads.
 */
public class MenuGUI {

    public MenuGUI(){
        Events.on(EventType.StateChangeEvent.class, e -> {
            if (e.to == mindustry.core.GameState.State.menu) {
                Core.app.post(() -> {
                    BaseDialog dialog = new BaseDialog("Mindustry Coach");
                    dialog.cont.add("Placeholder: menu loaded").row();
                    dialog.cont.button("OK", dialog::hide).size(120f, 50f);
                    dialog.show();
                });
            }
        });
    }
}
