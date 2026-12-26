package mod.mining;

import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import java.util.*;
import mindustry.gen.Building;
import mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild;

/**
 * Disposable paused fixture only. Advance real block updates at fixed delta.
 */
final class FlowProbe {
    static void gates() {
        if (!Vars.dataDirectory.name().equals("caseLab") || Vars.net.active())
            throw new IllegalStateException();
        var core = Vars.player.core();
        int x = core.tileX() + 8, y = core.tileY();
        var world = Vars.world;
        for (var block : new mindustry.world.Block[] { Blocks.overflowGate, Blocks.underflowGate }) {
            world.tile(x, y).setBlock(block, core.team);
            world.tile(x - 1, y).setBlock(Blocks.conveyor, core.team, 0);
            world.tile(x + 1, y).setBlock(Blocks.conveyor, core.team, 0);
            world.tile(x, y + 1).setBlock(Blocks.conveyor, core.team, 1);
            world.tile(x, y - 1).setAir();
            var gate = (mindustry.world.blocks.distribution.OverflowGate.OverflowGateBuild) world.build(x, y);
            var source = world.build(x - 1, y);
            var front = world.build(x + 1, y);
            var side = world.build(x, y + 1);
            boolean overflow = block == Blocks.overflowGate;
            if (gate.getTileTarget(Items.copper, source, false) != (overflow ? front : side))
                throw new AssertionError(block.name);
            (overflow ? front : side).tile.setAir();
            if (gate.getTileTarget(Items.copper, source, false) != (overflow ? side : front))
                throw new AssertionError("fallback");
            (overflow ? side : front).tile.setAir();
            if (gate.acceptItem(source, Items.copper))
                throw new AssertionError("blocked gate");
            gate.tile.setAir();
            source.tile.setAir();
            Log.info("GATE @ passed", block);
        }
    }

    static void live(MiningLayout layout) throws Exception {
        var done = new java.util.concurrent.CountDownLatch(1);
        mod.planning.PlanRecovery.onGameThread(() -> {
            if (!Vars.dataDirectory.name().equals("caseLab") || Vars.net.active())
                throw new IllegalStateException();
            var core = Vars.player.core();
            var belt = (mindustry.world.blocks.distribution.Conveyor) Blocks.conveyor;
            var original = belt.buildType;
            var totals = new int[Vars.world.width() * Vars.world.height()];
            int[] tick = { 0 };
            belt.buildType = () -> belt.new ConveyorBuild() {
                @Override
                public boolean pass(mindustry.type.Item item) {
                    boolean moved = super.pass(item);
                    if (moved && tick[0] >= 1800)
                        totals[tileX() + tileY() * Vars.world.width()]++;
                    return moved;
                }
            };
            try {
                for (var s : layout.plan.steps) {
                    var t = Vars.world.tile(s.x, s.y);
                    t.setAir();
                    t.setBlock(s.block, core.team, s.rotation);
                    if (s.output != null && s.output.span)
                        ((ItemBridgeBuild) t.build).link = arc.math.geom.Point2.pack(s.output.x, s.output.y);
                }
            } finally {
                belt.buildType = original;
            }
            var model = mod.planning.layout.FlowEstimate.simulate(layout.graph(), belt.speed);
            core.items.set(Items.copper, 0);
            int[] before = { 0 };
            Time.setDeltaProvider(() -> 1f);
            arc.Events.run(mindustry.game.EventType.Trigger.update, () -> {
                if (tick[0]++ == 1799)
                    before[0] = core.items.get(Items.copper);
                if (tick[0] == 5400) {
                    Vars.state.set(mindustry.core.GameState.State.paused);
                    for (var e : model.keySet())
                        if (e.kind == 0)
                            Log.info("LIVE @ @ @ @ @", e.x, e.y, e.flow, totals[e.x + e.y * Vars.world.width()] / 60f,
                                    model.get(e));
                    Log.info("ARRIVED @", (core.items.get(Items.copper) - before[0]) / 60f);
                    done.countDown();
                }
            });
            Vars.state.set(mindustry.core.GameState.State.playing);
            return null;
        });
        if (!done.await(120, java.util.concurrent.TimeUnit.SECONDS))
            throw new AssertionError("live timeout");
    }

    static void run(MiningLayout layout) {
        if (!Vars.dataDirectory.name().equals("caseLab") || !Vars.state.isPaused() || Vars.net.active())
            throw new IllegalStateException();
        var core = Vars.player.core();
        long started = System.nanoTime();
        var simulated = mod.planning.layout.FlowEstimate.simulate(layout.graph(),
                ((mindustry.world.blocks.distribution.Conveyor) Blocks.conveyor).speed);
        Log.info("MODEL us @", (System.nanoTime() - started) / 1000);
        var item = MiningDemand.item(layout.graph().resource);
        Log.info("SIM @ @", item, layout.exports());
        float time = Time.time, delta = Time.delta;
        try {
            Time.delta = 1;
            for (int pass = 0; pass < 3; pass++) {
                Time.time = time;
                var builds = new ArrayList<Building>();
                for (var s : layout.plan.steps) {
                    var t = Vars.world.tile(s.x, s.y);
                    t.setAir();
                    t.setBlock(s.block, core.team, s.rotation);
                    builds.add(t.build);
                    if (s.output != null && s.output.span)
                        ((ItemBridgeBuild) t.build).link = arc.math.geom.Point2.pack(s.output.x, s.output.y);
                }
                if (pass == 2)
                    Collections.reverse(builds);
                core.items.set(item, 0);
                long start = System.nanoTime();
                int before = 0;
                int[] counts = new int[builds.size()];
                for (int tick = 0; tick < 5400; tick++) {
                    if (tick == 1800)
                        before = core.items.get(item);
                    Time.time++;
                    for (int i = 0; i < builds.size(); i++) {
                        var b = builds.get(i);
                        int n = b.items == null ? 0 : b.items.total();
                        b.update();
                        if (tick >= 1800 && b.items != null)
                            counts[i] += Math.max(0, n - b.items.total());
                    }
                }
                Log.info("FLOW pass @ warm @ delivered @ predicted @ ms @", pass, before,
                        (core.items.get(item) - before) / 60f,
                        layout.coverage * layout.input.unitRate - layout.overload,
                        (System.nanoTime() - start) / 1000000);
                var edges = new ArrayList<>(layout.graph().collection);
                edges.addAll(layout.graph().delivery);
                for (var e : edges) {
                    int i = builds.indexOf(Vars.world.build(e.x, e.y));
                    if (i >= 0 && e.kind == 0)
                        Log.info("EDGE @ @ @ @ @ @", pass, e.x, e.y, e.flow, counts[i] / 60f, simulated.get(e));
                }
                float measured = (core.items.get(item) - before) / 60f;
                if (Math.abs(measured - (layout.coverage * layout.input.unitRate - layout.overload)) > .15f)
                    throw new AssertionError("Unexpected delivery " + measured);
                for (var b : builds)
                    b.tile.setAir();
            }
        } finally {
            Time.time = time;
            Time.delta = delta;
        }
    }
}
