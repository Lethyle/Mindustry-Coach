import arc.Core;
import arc.Events;
import arc.scene.ui.TextButton;
import arc.util.Log;
import arc.util.Timer;
import mindustry.Vars;
import mindustry.core.GameState;
import mindustry.game.EventType;
import mindustry.io.SaveIO;
import mindustry.mod.Mod;
import mindustry.content.*;
import mindustry.world.blocks.production.Drill;
import mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild;
import java.util.*;

public class RecoveryProbe extends Mod {
    int stage;
    int[] previous;
    BitSet discharged = new BitSet();

    void observe() {
        if (previous == null)
            return;
        for (int i = 0; i < drills.size(); i++) {
            int[] p = drills.get(i);
            int now = Vars.world.build(p[0], p[1]).items.get(Items.copper);
            if (now < previous[i])
                discharged.set(i);
            previous[i] = now;
        }
    }

    List<int[]> drills, links;

    public RecoveryProbe() {
        Events.on(EventType.ClientLoadEvent.class, e -> {
            if (!Vars.dataDirectory.file().getName().equals("resumeTest"))
                return;
            Events.run(EventType.Trigger.update, this::observe);
            Timer.schedule(() -> {
                SaveIO.load(Vars.dataDirectory.child("fork.msav"));
                Vars.state.set(GameState.State.playing);

                Timer.schedule(this::check, 3f, 1.25f);
            }, 2f);
            Timer.schedule(() -> Core.app.exit(), 60f);
        });
    }

    void check() {
        try {
            var loader = Vars.mods.getMod("mindustry-coach").main.getClass().getClassLoader();
            Object plan = loader.loadClass("mod.HeatmapGenerator").getField("layout").get(null);
            var ds = (List<int[]>) plan.getClass().getField("drills").get(plan);
            var ls = (List<int[]>) plan.getClass().getField("links").get(plan);
            Log.info("STEP @ placements @ installed @ links @ hash @", stage, ds.size(),
                    ds.stream().filter(p -> Vars.world.build(p[0], p[1]) != null).count(), ls.size(),
                    Arrays.deepHashCode(ls.toArray()));
            if (stage == 0 && Vars.dataDirectory.child("completed.flag").exists()) {
                if (ds.stream().anyMatch(a -> a[0] >= 123 && a[0] <= 138 && a[1] >= 43 && a[1] <= 53))
                    throw new AssertionError("completed site repeated");
                Log.info("COMPLETED PASS");
                Core.app.exit();
                return;
            }
            if (stage == 0) {
                if (ds.size() != 28 || ls.isEmpty())
                    throw new AssertionError("missing resumed route");
                drills = ds;
                links = ls;
                Log.info("PLAN @", Arrays.deepToString(ds.toArray()));
                Core.scene.find(el -> el instanceof TextButton && ((TextButton) el).getText().toString().equals("Scan"))
                        .fireClick();
            } else if (stage == 1) {
                Log.info("STABLE @", Arrays.deepEquals(links.toArray(), ls.toArray())
                        && Arrays.deepEquals(drills.toArray(), ds.toArray()));
                if (!Arrays.deepEquals(links.toArray(), ls.toArray())
                        || !Arrays.deepEquals(drills.toArray(), ds.toArray()))
                    throw new AssertionError("Scan moved plan");
                if (ds.stream().anyMatch(p -> !(Vars.world.build(p[0], p[1]) instanceof Drill.DrillBuild)))
                    throw new AssertionError("expected installed drills");
                install();
            } else if (stage >= 8 && (discharged.cardinality() == drills.size() || stage >= 30)) {
                for (int i = 0; i < drills.size(); i++)
                    if (!discharged.get(i))
                        Log.info("STALL @ count @", Arrays.toString(drills.get(i)), previous[i]);
                Log.info("DISCHARGED @ / @", discharged.cardinality(), drills.size());
                Log.info("DELIVERY @", Vars.player.core().items.get(Items.copper));
                if (discharged.cardinality() != drills.size())
                    throw new AssertionError("no output from some drills");
                if (Vars.player.core().items.get(Items.copper) == 0)
                    throw new AssertionError("no delivery");
                Core.app.exit();
            }
            stage++;
        } catch (Throwable ex) {
            Log.err(ex);
            Core.app.exit();
        }
    }

    void install() {
        var team = Vars.player.team();
        var core = Vars.player.core();
        for (var b : core.proximity.copy())
            if (b.block == Blocks.conveyor || b.block == Blocks.itemBridge) {
                if (links.stream().noneMatch(l -> l[0] == b.tileX() && l[1] == b.tileY()))
                    b.tile.setAir();
            }
        int count = 0;
        for (var l : links) {
            var t = Vars.world.tile(l[0], l[1]);
            var block = l[5] == 1 ? Blocks.itemBridge : Blocks.conveyor;
            int rot = l[2] > l[0] ? 0 : l[3] > l[1] ? 1 : l[2] < l[0] ? 2 : 3;
            if (t.build == null) {
                if (!mindustry.world.Build.validPlace(block, team, l[0], l[1], rot))
                    throw new AssertionError("invalid");
                t.setBlock(block, team, rot);
            } else if (t.block() != block)
                throw new AssertionError("collision");
            if (l[5] == 1 && l[4] == 0)
                ((ItemBridgeBuild) t.build).link = Vars.world.tile(l[2], l[3]).pos();
            if (++count == 40)
                SaveIO.save(Vars.dataDirectory.child("partial.msav"));
        }
        SaveIO.save(Vars.dataDirectory.child("complete.msav"));
        previous = new int[drills.size()];
        for (int i = 0; i < drills.size(); i++) {
            int[] p = drills.get(i);
            var b = Vars.world.build(p[0], p[1]);
            // A drill can produce and offload within one tick. Give empty buffers one
            // traceable item.
            if (b.items.get(Items.copper) == 0)
                b.items.set(Items.copper, 1);
            previous[i] = b.items.get(Items.copper);
        }
        core.items.set(Items.copper, 0);
    }
}
