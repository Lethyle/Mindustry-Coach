
/*
 * Compile the bordered map into an isolated settings scene.
 *
 * Referenced by the Gradle preview task.
 * Uses Mindustry's headless world and save reader.
 */
import arc.Core;
import arc.Settings;
import arc.files.Fi;
import arc.mock.*;
import java.io.*;
import mindustry.core.*;
import mindustry.gen.Groups;
import mindustry.io.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.Conveyor.ConveyorBuild;
import mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild;
import mindustry.world.blocks.production.Drill.DrillBuild;
import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;

public class CompilePreview {
    public static void main(String[] args) throws Exception {
        headless = true;
        Core.app = new MockApplication();
        Core.files = new MockFiles();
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
        try (DataInputStream in = SaveIO.getStream(new Fi(args[0]))) {
            SaveIO.readHeader(in);
            SaveVersion reader = SaveIO.getSaveWriter(in.readInt());
            // Only load the tile and content regions. Leave players, rules and entities
            // out.
            reader.skipChunk(in);
            reader.skipChunk(in);
            in.readInt();
            reader.readContentHeader(in);
            in.readInt();
            reader.readMap(in, new SaveReadState(world.context));
        }

        int left = world.width(), right = -1, bottom = world.height(), top = -1;
        for (Tile tile : world.tiles)
            if (tile.block() == coloredWall) {
                left = Math.min(left, tile.x);
                right = Math.max(right, tile.x);
                bottom = Math.min(bottom, tile.y);
                top = Math.max(top, tile.y);
            }
        if (right - left < 2 || top - bottom < 2)
            throw new IOException("Missing colored wall rectangle");
        for (int y = bottom; y <= top; y++)
            for (int x = left; x <= right; x++) {
                boolean border = x == left || x == right || y == top || y == bottom;
                if ((world.tile(x, y).block() == coloredWall) != border)
                    throw new IOException("Invalid preview border at " + x + "," + y);
            }
        System.out.println("Preview interior " + (right - left - 1) + "x" + (top - bottom - 1) + " at " + (left + 1)
                + "," + (bottom + 1));
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(args[1])))) {
            out.writeShort(left + 1);
            out.writeShort(bottom + 1);
            out.writeShort(right - left - 1);
            out.writeShort(top - bottom - 1);
            for (int y = bottom + 1; y < top; y++)
                for (int x = left + 1; x < right; x++) {
                    Tile tile = world.tile(x, y);
                    var b = tile.build;
                    out.writeUTF(tile.floor().name);
                    out.writeUTF(tile.overlay().name);
                    Block block = b != null && b.tile != tile ? air : tile.block();
                    out.writeUTF(block.name);
                    if (block == air)
                        continue;
                    out.writeByte(b == null ? 0 : b.rotation);
                    if (b instanceof ConveyorBuild c) {
                        out.writeByte(c.blendbits);
                        out.writeByte(c.blendsclx);
                        out.writeByte(c.blendscly);
                    } else if (b instanceof ItemBridgeBuild bridge) {
                        out.writeInt(bridge.link);
                    } else if (b instanceof DrillBuild drill) {
                        if (drill.dominantItem == null)
                            throw new IOException("Drill without ore at " + tile);
                        out.writeUTF(drill.dominantItem.name);
                        out.writeShort(drill.dominantItems);
                    }
                }
        }
    }
}
