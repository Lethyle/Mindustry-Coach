package mod.mining;

import java.util.*;
import mindustry.*;
import mindustry.content.*;

import mindustry.world.blocks.production.Drill;
import mod.world.*;
import arc.util.Log;
import arc.Core;
import mod.HeatmapGenerator;
import mod.planning.*;

public class RouteProbe {

    // Test companion injected only into the isolated caseLab profile.
    static volatile long start, elapsed;
    static volatile int expected, blanks;

    static arc.scene.ui.TextButton find(arc.scene.Element element, String label) {
        if (element instanceof arc.scene.ui.TextButton b && b.getText().toString().equals(label))
            return b;
        if (element instanceof arc.scene.Group g)
            for (var child : g.getChildren()) {
                var result = find(child, label);
                if (result != null)
                    return result;
            }
        return null;
    }

    static void memory(String stage) throws Exception {
        System.gc();
        Thread.sleep(200);
        var rt = Runtime.getRuntime();
        Log.info("HEAP @ @ KiB", stage, (rt.totalMemory() - rt.freeMemory()) / 1024);
    }

    static java.lang.reflect.Field field(Object gui, String name) throws Exception {
        var f = gui.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    static void hud(String key, int tile) throws Exception {
        mod.planning.PlanRecovery.onGameThread(() -> {

            arc.Events.run(mindustry.game.EventType.Trigger.uiDrawEnd, () -> {
                if (start == 0)
                    return;
                var l = HeatmapGenerator.layout;
                if (l.plan == null)
                    blanks++;
                else if (!HeatmapGenerator.awaitingPlan() && l.exports() == expected) {
                    elapsed = System.nanoTime() - start;
                    start = 0;
                }
            });
            mod.HeatmapGenerator.catalog.selectAt(key, tile);
            return null;
        });
        Thread.sleep(1500);
        var gui = mod.planning.PlanRecovery.onGameThread(() -> {
            for (var input : Core.input.getInputProcessors())
                if (input instanceof mod.ui.GameGUI) {
                    var m = input.getClass().getDeclaredMethod("toggleToolbar");
                    m.setAccessible(true);
                    m.invoke(input);
                    var renderer = field(input, "renderer").get(input);
                    var preview = renderer.getClass().getDeclaredMethod("requestPreview");
                    preview.setAccessible(true);
                    preview.invoke(renderer);
                    Core.camera.position.set(132 * 8, 50 * 8);
                    Vars.player.unit().set(Core.camera.position);
                    field(input, "expanded").set(input, true);
                    field(input, "worldX").set(input, Core.camera.position.x + Core.camera.width * .27f);
                    field(input, "worldY").set(input, Core.camera.position.y + 22f);
                    return input;
                }
            throw new AssertionError("no gui");
        });

        Thread.sleep(1800);
        memory("selected");
        Core.app.post(() -> {
            arc.util.Time.runTask(8, () -> arc.util.ScreenUtils.saveScreenshot(Vars.dataDirectory.child("flowC.png")));
        });
        Thread.sleep(450);
        for (String style : new String[] { "Legacy", "Outlined", "Minimal", "Tinted" }) {
            PlanRecovery.onGameThread(() -> {
                Core.settings.put("coach-overlay-style", style);
                arc.util.Time.runTask(8,
                        () -> arc.util.ScreenUtils.saveScreenshot(Vars.dataDirectory.child(style + ".png")));
                return null;
            });
            Thread.sleep(400);
        }
        var settings = PlanRecovery.onGameThread(() -> {
            var cat = Vars.ui.settings.getCategories().find(c -> c.name.equals("Mindustry Coach"));
            if (cat == null)
                throw new AssertionError("settings missing");
            var dialog = new mindustry.ui.dialogs.BaseDialog(cat.name);
            var t = new mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable();
            cat.builder.get(t);
            dialog.cont.add(t);
            dialog.show();
            arc.util.Time.runTask(18,
                    () -> arc.util.ScreenUtils.saveScreenshot(Vars.dataDirectory.child("settingsC.png")));
            return dialog;
        });
        Thread.sleep(800);
        PlanRecovery.onGameThread(() -> {
            settings.hide();
            return null;
        });
        Thread.sleep(450);
        int[] hashes = new int[2];
        for (int i = 0; i < 20; i++) {
            int next = i % 2 == 0 ? 1 : 2;
            PlanRecovery.onGameThread(() -> {
                var btn = find((arc.scene.Element) field(gui, "toolbar").get(gui), next == 1 ? "-" : "+");
                if (btn == null || btn.isDisabled())
                    throw new AssertionError("button unavailable");
                expected = next;
                blanks = 0;
                elapsed = 0;
                start = System.nanoTime();
                btn.fireClick();
                return null;
            });
            for (int j = 0; j < 800 && start != 0; j++)
                Thread.sleep(5);
            Log.info("CLICK @ @ @ @", i, elapsed / 1000, blanks,
                    Arrays.deepHashCode(HeatmapGenerator.layout.links.toArray()));
            int hash = Arrays.deepHashCode(HeatmapGenerator.layout.links.toArray());
            if (blanks != 0 || i >= 2 && hashes[i % 2] != hash)
                throw new AssertionError("unstable preview");
            hashes[i % 2] = hash;
            if (start != 0)
                throw new AssertionError("button timeout");
            Thread.sleep(i % 4 == 0 ? 350 : 40);
        }
        Thread.sleep(900);
        memory("after20");
        PlanRecovery.onGameThread(() -> {
            var modMain = Vars.mods.getMod(mod.TileDetection.class).main;
            var pq = field(modMain, "planning").get(modMain);
            var prep = (PlanPreparation) field(pq, "prepared").get(pq);
            Log.info("READY @", ((Map<?, ?>) field(prep, "ready").get(prep)).size());
            field(pq, "ticks").setInt(pq, 0);
            field(prep, "idle").setBoolean(prep, true);
            ((Map<?, ?>) field(prep, "ready").get(prep)).clear();
            return null;
        });
        memory("cleared");
        memory("clearedAgain");
        PlanRecovery.onGameThread(() -> {
            field(gui, "expanded").setBoolean(gui, true);
            return null;
        });
        Thread.sleep(500);
        var at = PlanRecovery.onGameThread(() -> {
            var b = (arc.scene.ui.Button) field(gui, "selectVein").get(gui);
            var v = b.localToStageCoordinates(new arc.math.geom.Vec2(b.getWidth() / 2, b.getHeight() / 2));
            Core.scene.getViewport().project(v);
            int x = (int) v.x, y = (int) v.y;
            Core.scene.touchDown(x, y, 0, arc.input.KeyCode.mouseLeft);
            if (!b.isPressed())
                throw new AssertionError("select press missed " + v + " " + Core.scene.hit(v.x, v.y, true));
            HeatmapGenerator.worldChanged();
            return new int[] { x, y };
        });
        Thread.sleep(100);
        PlanRecovery.onGameThread(() -> {
            Core.scene.touchUp(at[0], at[1], 0, arc.input.KeyCode.mouseLeft);
            if (!field(gui, "picking").getBoolean(gui))
                throw new AssertionError("lost click during revision");
            Log.info("SELECT passed");
            return null;
        });
    }

    static boolean started;

    public static synchronized void run() {
        if (started || !Vars.dataDirectory.name().equals("caseLab"))
            return;
        started = true;
        new Thread(() -> {
            try {
                var map = PlanRecovery.onGameThread(() -> {
                    for (var t : Vars.world.tiles)
                        if (t.build != null && t.team() == Vars.player.team()
                                && !(t.block() instanceof mindustry.world.blocks.storage.CoreBlock))
                            t.setAir();
                    Vars.state.set(mindustry.core.GameState.State.paused);
                    return new WorldScanner().capture();
                });
                Thread.sleep(1500);
                memory("idle");
                hud("mine-1-11391", 11391);
                if (Boolean.getBoolean("bench.only"))
                    return;
                var drill = (Drill) Blocks.mechanicalDrill;
                var core = PlanRecovery.onGameThread(() -> Vars.player.core());
                var simulations = new ArrayList<MiningLayout>();
                for (int mode = 0; mode < 2; mode++) {
                    if (mode == 1) {
                        var lead = new PlanCatalog();
                        lead.selectAt("mine-2-10096", 10096);
                        var ll = new MiningPlanner().plan(() -> map, null, drill, lead.query());
                        PlanRecovery.onGameThread(() -> {
                            simulations.add(ll);
                            for (var st : ll.plan.steps)
                                Vars.world.tile(st.x, st.y).setBlock(st.block, Vars.player.team(), st.rotation);
                            return null;
                        });
                        Thread.sleep(800);
                    }
                    var snap = PlanRecovery.onGameThread(() -> new WorldScanner().capture());
                    var cat = new PlanCatalog();
                    cat.selectAt("mine-1-11391", 11391);
                    var planner = new MiningPlanner();
                    var request = cat.query();
                    var base = planner.plan(() -> snap, null, drill, request);
                    if (base.exports() != 2)
                        throw new AssertionError("expected two initial outputs");
                    if (mode == 0)
                        PreparationTest.verify(snap, cat, request, drill, base);
                    var reduce = cat.query();
                    reduce.draft = base;
                    reduce.exports = 1;
                    var one = planner.plan(() -> snap, null, drill, reduce);
                    if (mode == 0) {
                        simulations.add(base);
                        simulations.addAll(one.options);
                    }
                    if (one.options.size() != 3)
                        throw new AssertionError("missing alternatives");
                    var pinned = cat.query();
                    pinned.draft = base;
                    pinned.exports = 2;
                    pinned.delivery = new Delivery(core, core.tileX(), core.tileY() - 2, 1);
                    if (planner.plan(() -> snap, null, drill, pinned).plan != null)
                        throw new AssertionError("two belts assigned one port");
                    for (var a : one.options) {
                        Log.info("BASE @ @ @ @ @", mode, a.exports(), a.coverage, a.overload,
                                Arrays.deepToString(a.graph().outputs.stream()
                                        .map(o -> new int[] { o.exit.x, o.exit.y, o.exit.tx, o.exit.ty }).toArray()));
                        for (int n : new int[] { -1, 4, 5, 7 }) {
                            Log.info("TRY @", n);
                            int rot = n < 0 ? -1 : n / 3;
                            int x = core.tileX() + (rot == 0 ? -2 : rot == 2 ? 2 : n % 3 - 1),
                                    y = core.tileY() + (rot == 1 ? -2 : rot == 3 ? 2 : n % 3 - 1);
                            var dest = new Delivery(core, x, y, rot);
                            boolean ok = PlanRecovery.onGameThread(() -> dest.valid(Items.copper, Blocks.conveyor));
                            var q = cat.query();
                            q.draft = a;
                            q.exports = a.exports();
                            q.delivery = dest;
                            var o = planner.plan(() -> snap, null, drill, q);
                            Log.info("PORT @ @ @ @ @ @ @", mode, a.exports(), n, x, y, ok,
                                    o.plan == null ? o.status : o.links.size() + " links " + o.exports() + " outputs");
                            if (!ok || o.plan == null || o.exports() != 1 || o.coverage != a.coverage)
                                throw new AssertionError("destination regression " + n);
                            if (n >= 0 && o.links.stream().noneMatch(l -> l[0] == x && l[1] == y))
                                throw new AssertionError("ignored entry");

                        }
                    }
                }

                PlanRecovery.onGameThread(() -> {
                    for (var operation : simulations) {
                        Vars.state.set(mindustry.core.GameState.State.paused);
                        FlowProbe.run(operation);
                    }
                    FlowProbe.gates();
                    return null;
                });
                FlowProbe.live(simulations.get(1));
                Log.info("DONE");
            } catch (Throwable e) {
                Log.err(e);
            } finally {
                Core.app.post(() -> Core.app.exit());
            }
        }).start();
    }
}
