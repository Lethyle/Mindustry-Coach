/*
 * Capture all Copper Cove settings in a private desktop process.
 *
 * Referenced by the visualTest task.
 * Uses CovePreview and UiCapture.
 */
package previewcheck;

import arc.*;
import arc.util.Time;
import mindustry.Vars;
import mindustry.game.EventType.ClientLoadEvent;
import mod.ui.preview.CovePreview;

public class PreviewCheck extends mindustry.mod.Mod {
    private static final String[] modes = { "Hidden", "Outputs only", "Junctions", "Important values", "Detailed" };
    private static final String[] styles = { "Legacy", "Outlined", "Tinted", "Minimal" };

    public PreviewCheck() {
        Events.on(ClientLoadEvent.class, e -> Time.runTask(20, () -> {
            if (!Vars.dataDirectory.child("preview-test").exists())
                return;
            var expected = new StringBuilder();
            for (String style : styles)
                for (String mode : modes)
                    expected.append(style).append("-").append(mode).append(".png\n");
            Vars.dataDirectory.child("expected.txt").writeString(expected.append("Built.png\n").toString());
            Vars.ui.settings.show();
            var scene = new CovePreview();
            scene.setBounds(0, 0, 960, 540);
            scene.shown();
            Time.runTask(90, () -> capture(scene, 0));
        }));
    }

    private void capture(CovePreview scene, int index) {
        try {
            boolean built = index == styles.length * modes.length;
            String file = "Built.png";
            if (!built) {
                String style = styles[index / modes.length], mode = modes[index % modes.length];
                Core.settings.put("coach-overlay-style", style);
                Core.settings.put("coach-flow-mode", mode);
                file = style + "-" + mode + ".png";
            }
            scene.show(built);
            if (!UiCapture.panel(file, scene)) {
                Time.runTask(3, () -> capture(scene, index));
                return;
            }
            if (!built)
                Time.runTask(3, () -> capture(scene, index + 1));
            else {
                scene.hidden();
                Vars.dataDirectory.child("verified")
                        .writeString((int) scene.getWidth() + " x " + (int) scene.getHeight());
                Core.app.exit();
            }
        } catch (Throwable failure) {
            failure.printStackTrace();
            Core.app.exit();
        }
    }
}
