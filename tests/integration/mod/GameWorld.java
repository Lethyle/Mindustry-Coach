/*
 * Create a disposable world in the integration worker.
 *
 * Referenced by engine tests.
 * Uses Mindustry mock services and stock content.
 */
package mod;

import arc.*;
import arc.files.Fi;
import arc.mock.*;
import mindustry.core.*;
import mindustry.gen.*;
import static mindustry.Vars.*;
import org.junit.jupiter.api.*;

@Tag("integration")
public abstract class GameWorld {
    @BeforeAll
    public static void initialize() {
        if (world != null && player != null)
            return;
        headless = true;
        Core.app = new MockApplication();
        Core.files = new MockFiles();
        Core.assets = new arc.assets.AssetManager();
        Core.settings = new Settings();
        Core.settings.setDataDirectory(new Fi("data"));
        Core.graphics = new MockGraphics();
        net = new mindustry.net.Net(null);
        Groups.init();
        tree = new FileTree();
        mods = new mindustry.mod.Mods();
        content = new ContentLoader();
        state = new GameState();
        world = new World();
        mindustry.graphics.CacheLayer.init();
        content.createBaseContent();
        content.init();

        player = Player.create();
        player.team(mindustry.game.Team.sharded);
    }

    @BeforeEach
    public void emptyMap() {
        world.resize(40, 40).fill();
        player.unit(mindustry.content.UnitTypes.alpha.create(player.team()));
    }
}
