import arc.Core;
import arc.Events;
import arc.files.Fi;
import arc.scene.Element;
import arc.scene.ui.TextButton;
import arc.util.Log;
import arc.util.Timer;
import mindustry.Vars;
import mindustry.core.GameState;
import mindustry.game.EventType;
import mindustry.game.Gamemode;
import mindustry.io.SaveIO;
import mindustry.mod.Mod;
import java.util.Arrays;
import java.util.List;

/**
 * Test-only companion. Use an isolated profile, never a player's mods
 * directory.
 */
public class Probe extends Mod {
    public Probe() {
        Events.on(EventType.ClientLoadEvent.class, event -> {
            Timer.schedule(this::loadWorld, 2f);
            Timer.schedule(this::checkScan, 9f);
            Timer.schedule(() -> Core.app.exit(), 21f);
        });
    }

    private void loadWorld() {
        Fi fixture = Vars.dataDirectory.child("fork.msav");
        if (fixture.exists()) {
            SaveIO.load(fixture);
            Vars.state.set(GameState.State.playing);
            Log.info("PROBE replayed Fork");
        } else {
            var map = Vars.maps.defaultMaps().find(m -> m.file.nameWithoutExtension().equals("fork"));
            Vars.control.playMap(map, map.applyRules(Gamemode.sandbox));
            Timer.schedule(() -> SaveIO.save(fixture), 4f);
        }
    }

    private void checkScan() {
        Element button = Core.scene
                .find(el -> el instanceof TextButton && ((TextButton) el).getText().toString().equals("Scan"));
        if (button == null)
            throw new AssertionError("Missing Scan button");
        button.fireClick();
        try {
            var loader = Vars.mods.getMod("mindustry-coach").main.getClass().getClassLoader();
            var list = (List<?>) loader.loadClass("mod.HeatmapGenerator").getField("placements").get(null);
            Log.info("PROBE placements @", list.size());
            Vars.dataDirectory.child("coords.txt").writeString(Arrays.deepToString(list.toArray()));
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }
}
