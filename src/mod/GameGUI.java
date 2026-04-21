package mod;

import arc.Core;
import arc.Events;
import arc.scene.ui.layout.Table;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Lines;
import mindustry.Vars;
import mindustry.game.EventType;
import mindustry.game.EventType.StateChangeEvent;
import mindustry.game.EventType.WorldLoadEvent;
import arc.util.Log;
/**
 * In-game GUI elements shown only when a world/map is loaded.
 * Responsible for the persistent bottom-left Scan button.
 */
public class GameGUI {
    private Table scanTable = null;

    public GameGUI(){
        // persistent render hook for highlight
        Events.run(EventType.Trigger.draw, () -> {
            if (!HeatmapGenerator.hasResult) return;
            Draw.color(1f, 1f, 0f, 0.25f);
            Lines.stroke(1f);
            synchronized (HeatmapGenerator.placements) {
                for (int[] p : HeatmapGenerator.placements) {
                    if (p == null || p.length < 2) continue;
                    float wx = (p[0] + 0.5f) * Vars.tilesize;
                    float wy = (p[1] + 0.5f) * Vars.tilesize;
                    Fill.square(wx, wy, Vars.tilesize);
                    Draw.color(Color.yellow);
                    Lines.square(wx, wy, Vars.tilesize);
                    Draw.color(1f,1f,0f,0.25f);
                }
            }
            Draw.reset();
        });

        // Add Scan button when world loads
        Events.on(WorldLoadEvent.class, e -> Core.app.post(() -> {
            if (scanTable != null) return;
            scanTable = new Table();
            scanTable.left().bottom();
            // position a little inset from bottom-left
            scanTable.setPosition(8f, 8f);
            scanTable.button("Scan", () -> {
                Log.info("GameGUI: Scan button pressed");
                // compute heatmap from latest TileData.npy and label the suggestion
                HeatmapGenerator.generateAndLabel();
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
