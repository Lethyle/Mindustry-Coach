package mod.mining;

import java.util.*;
import java.util.concurrent.*;
import arc.Core;
import arc.math.geom.Point2;
import arc.struct.Seq;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.Drill;
import mindustry.gen.Building;
import mod.world.*;
import mod.planning.*;
import mod.planning.layout.*;
import mod.mining.PrivateNetwork.Spec;

// Destructive lab fixture ONLY. Never load in a user's profile.
public class Audit {
    static Seq<mindustry.type.Item> all;

    static long now() {
        return System.nanoTime();
    }

    static void out(String s) {
        System.out.println("LAB " + s);
    }

    static final com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory
            .getThreadMXBean();

    static long alloc() {
        return mx.getThreadAllocatedBytes(Thread.currentThread().getId());
    }

    static void guard() {
        if (!Vars.dataDirectory.name().equals("caseLab") || !Vars.dataDirectory.child("AUDIT").exists()
                || Vars.net.active())
            throw new AssertionError();
    }

    static int[] run(Spec[] specs, int warm, int length) {
        var p = new PrivateNetwork(all, specs);
        p.advance(warm);
        p.resetCounts();
        p.advance(length);
        return read(p);
    }

    static int[] read(PrivateNetwork p) {
        int[] a = new int[p.nodes.length + 1];
        for (int i = 0; i < p.nodes.length; i++)
            a[i] = p.nodes[i].count;
        a[p.nodes.length] = p.received;
        return a;
    }

    static Spec[] capture(Building[] b) {
        Spec[] specs = new Spec[b.length];
        for (int i = 0; i < b.length; i++) {
            var z = b[i];
            Spec s = specs[i] = new Spec(z.block, z.tileX(), z.tileY(), z.rotation);
            if (z instanceof Drill.DrillBuild d) {
                s.item = d.dominantItem;
                s.ore = d.dominantItems;
                s.delay = ((Drill) z.block).getDrillTime(s.item);
            }
            if (z instanceof ItemBridge.ItemBridgeBuild br)
                s.link = br.link;
            s.near = new int[z.proximity.size];
            for (int j = 0; j < s.near.length; j++)
                s.near[j] = z.proximity.get(j).pos();
        }
        return specs;
    }

    static int tick;

    static class Count extends Conveyor.ConveyorBuild {
        int count;

        Count(Conveyor c) {
            c.super();
        }

        public boolean pass(mindustry.type.Item i) {
            boolean ok = super.pass(i);
            if (ok && tick >= 1800)
                count++;
            return ok;
        }
    }

    static void bench(String label, MiningLayout l, ArrayList<Spec[]> saved) {
        guard();
        var g = l.graph();
        var belt = (Conveyor) Blocks.conveyor;
        var core = Vars.player.core();
        var item = MiningDemand.item(g.resource);
        var a = AuditQuality.test(l);
        var steps = l.plan.steps;
        float oldTime = Time.time, oldDelta = Time.delta;
        var orig = belt.buildType;
        int n = steps.size();
        var links = new ArrayList<>(g.collection);
        links.addAll(g.delivery);
        out("CASE " + label + " " + n + " " + l.coverage + " " + l.exports() + " " + l.bridgeCount + " "
                + (l.coverage * l.input.unitRate - l.overload));
        try {
            Time.delta = 1;
            belt.buildType = () -> new Count(belt);
            for (int pass = -2; pass < 10; pass++) {
                for (int k = 0; k < 100; k++)
                    a.run();
                long bytes = alloc(), start = now();
                for (int k = 0; k < 200; k++)
                    a.run();
                long ns = (now() - start) / 200, ab = (alloc() - bytes) / 200;
                long setup = now();
                var graph = l.network();
                long graphns = now() - setup;
                bytes = alloc();
                start = now();
                var approx = FlowEstimate.simulate(g, belt.speed);
                long light = now() - start, lb = alloc() - bytes;
                long buildStart = now();
                var blind = predict(l, new Spec(core.block, core.tileX(), core.tileY(), 0));
                long specTime = now() - buildStart;
                var forecast = run(blind, 1800, 3600);
                Time.time = 0;
                core.items.set(item, 0);
                bytes = alloc();
                start = now();
                Building[] b = new Building[n + 1];
                int j = 0;
                var order = new ArrayList<>(steps);
                if (pass == 9)
                    Collections.reverse(order);
                for (var s : order) {
                    var t = Vars.world.tile(s.x, s.y);
                    t.setAir();
                    t.setBlock(s.block, core.team, s.rotation);
                    b[j++] = t.build;
                    if (s.output != null && s.output.span)
                        ((ItemBridge.ItemBridgeBuild) t.build).link = Point2.pack(s.output.x, s.output.y);
                }
                if (pass == 9)
                    Collections.reverse(Arrays.asList(b).subList(0, n));
                b[n] = core;
                long place = now() - start, placementBytes = alloc() - bytes;
                start = now();
                var spec = capture(b);
                long capture = now() - start;
                if (pass == 0)
                    saved.add(blind);
                int before = 0;
                bytes = alloc();
                start = now();
                for (tick = 0; tick < 5400; tick++) {
                    if (tick == 1800)
                        before = core.items.get(item);
                    Time.time++;
                    if (pass == 8) {
                        for (int i = n - 1; i >= 0; i--)
                            b[i].update();
                    } else
                        for (int i = 0; i < n; i++)
                            b[i].update();
                }
                long engine = now() - start, eb = alloc() - bytes;
                int got = core.items.get(item) - before;
                bytes = alloc();
                start = now();
                var p = new PrivateNetwork(all, spec);
                long init = now() - start;
                if (pass == 8)
                    Collections.reverse(Arrays.asList(p.nodes));
                start = now();
                p.advance(1800);
                p.resetCounts();
                p.advance(3600);
                long shadow = now() - start, sb = alloc() - bytes;
                if (pass == 8)
                    Collections.reverse(Arrays.asList(p.nodes));
                if (pass >= 0) {
                    out("TIME " + label + " " + pass + " " + ns + " " + graphns + " " + light + " " + place + " "
                            + capture + " " + engine + " " + init + " " + shadow + " " + ab + " " + lb + " "
                            + placementBytes + " " + eb + " " + sb + " " + got + " " + p.received + " " + specTime + " "
                            + forecast[n + 1]);
                    for (int i = 0; i < n; i++)
                        if (b[i] instanceof Count c) {
                            if (pass > 0 && pass < 8 && c.count == p.nodes[i].count)
                                continue;
                            for (var e : links)
                                if (e.x == c.tileX() && e.y == c.tileY())
                                    out("EDGE " + label + " " + pass + " " + e.x + " " + e.y + " " + e.flow + " "
                                            + approx.get(e) + " " + c.count + " " + p.nodes[i].count + " "
                                            + forecast[i]);
                        }
                }
                for (int i = 0; i < n; i++)
                    b[i].tile.setAir();
            }
        } finally {
            Time.time = oldTime;
            Time.delta = oldDelta;
            belt.buildType = orig;
        }
    }

    // Build without inspecting placed buildings. Stable neighbor order by plan
    // insertion.
    static Spec[] predict(MiningLayout l, Spec sink) {
        return predict(l.plan.steps, l.input, MiningDemand.item(l.graph().resource), sink);
    }

    static Spec[] predict(List<PlanStep> steps, LayoutGrid g, mindustry.type.Item item, Spec sink) {
        var a = new Spec[steps.size() + 1];
        int i = 0;
        for (var step : steps) {
            var s = a[i++] = new Spec(step.block, step.x, step.y, step.rotation);
            if (step.output != null && step.output.span)
                s.link = Point2.pack(step.output.x, step.output.y);
            if (step.block instanceof Drill d) {
                s.item = item;
                s.ore = g.score[(s.y + g.offset - g.bottom) * g.width + s.x + g.offset - g.left];
                s.delay = d.getDrillTime(s.item);
            }
        }
        a[i] = sink;
        for (var s : a)
            if (s.block instanceof Drill || s.block instanceof ItemBridge) {
                int[] near = new int[s.block.size * 4];
                int k = 0;
                int x = s.x + s.block.sizeOffset, y = s.y + s.block.sizeOffset;
                for (var t : a)
                    if (t != s) {
                        int u = t.x + t.block.sizeOffset, v = t.y + t.block.sizeOffset;
                        int dx = Math.max(u - x - s.block.size, x - u - t.block.size);
                        int dy = Math.max(v - y - s.block.size, y - v - t.block.size);
                        if (dx == 0 && dy < 0 || dy == 0 && dx < 0)
                            near[k++] = Point2.pack(t.x, t.y);
                    }
                s.near = Arrays.copyOf(near, k);
            }
        return a;
    }

    static void direct() {
        guard();
        // Demonstrate direct compiled behavior against two conflicting global states.
        var core = Vars.player.core();
        int x = core.tileX() + 12, y = core.tileY();
        var w = Vars.world;
        var tile = w.tile(x, y);
        var other = w.tile(x + 3, y);
        var block = (BufferedItemBridge) Blocks.itemBridge;
        var src = w.tile(x - 1, y);
        src.setBlock(Blocks.conveyor, core.team, 0);
        tile.setBlock(block, core.team);
        var standalone = block.new BufferedItemBridgeBuild();
        standalone.tile = tile;
        standalone.team = core.team;
        standalone.block = block;
        standalone.items = new mindustry.world.modules.ItemModule();
        standalone.link = other.pos();
        boolean absent = standalone.acceptItem(src.build, Items.copper);
        other.setBlock(block, core.team);
        boolean present = standalone.acceptItem(src.build, Items.copper);
        out("DIRECT bridge " + absent + " " + present + " registered=" + (standalone == tile.build));
        tile.setAir();
        other.setAir();
        tile.setBlock(Blocks.junction, core.team);
        other = w.tile(x + 1, y);
        other.setBlock(Blocks.conveyor, core.team, 0);
        var cross = (Junction.JunctionBuild) tile.build;
        float old = Time.time;
        Time.time = 1;
        cross.handleItem(src.build, Items.copper);
        for (int i = 0; i < 5400; i++)
            cross.updateTile();
        int stalled = other.build.items.total();
        Time.time = 101;
        cross.updateTile();
        Time.time = old;
        out("DIRECT junction " + stalled + " " + other.build.items.total());
        tile.setAir();
        other.setAir();
        src.setAir();
    }

    static Spec sink;
    static Map<String, Float> memo = new HashMap<>();
    static int scored, skipped, mode;

    public static void score(LayoutGrid g, LayoutResult r, float compression) {
        if (mode == 0 || g.hasResidual || g.side != 2)
            return;
        if (mode == 3) {
            float supply = 0;
            for (var a : r.placements)
                supply += g.unitRate * g.score[(a[1] + g.offset - g.bottom) * g.width + a[0] + g.offset - g.left];
            r.overload = Math.max(0, supply - AuditQuality.streams(r) * g.beltRate);
            AuditQuality.removeCompression(r, compression);
            return;
        }
        if (mode == 1) {
            r.overload = 0;
            AuditQuality.removeCompression(r, compression);
            return;
        }
        for (int[] e : r.links)
            if (e[4] == 1 && (Math.abs(e[2] - sink.x) > 1 || Math.abs(e[3] - sink.y) > 1)) {
                skipped++;
                return;
            }
        ArrayList<PlanStep> steps = new ArrayList<>();
        int ore = 0;
        for (var a : r.placements) {
            steps.add(new PlanStep(Blocks.mechanicalDrill, a[0], a[1]));
            ore += g.score[(a[1] + g.offset - g.bottom) * g.width + a[0] + g.offset - g.left];
        }
        ItemRoutes.appendSteps(r.links, steps, Blocks.conveyor);
        var item = Math
                .abs(g.unitRate * 60 - 60f / ((Drill) Blocks.mechanicalDrill).getDrillTime(Items.lead) * 60) < .00001
                        ? Items.lead
                        : Items.copper;
        var specs = predict(steps, g, item, sink);
        var key = new StringBuilder();
        for (Spec s : specs)
            key.append(s.block.id).append('/').append(s.x).append('/').append(s.y).append('/').append(s.rot).append('/')
                    .append(s.link).append('/').append(s.ore).append('/').append(s.delay).append(';');
        float supplied = ore * g.unitRate;
        float rate = memo.computeIfAbsent(key.toString(), ignored -> {
            var b = run(specs, 1800, 3600);
            return b[b.length - 1] / 60f;
        });
        scored++;
        r.overload = Math.max(0, supplied - rate - .03334f);
        AuditQuality.removeCompression(r, compression);
    }

    static void ranking(WorldSnapshot snap, List<MiningLayout> variants) throws Exception {
        sink = PlanRecovery.onGameThread(() -> {
            var c = Vars.player.core();
            return new Spec(c.block, c.tileX(), c.tileY(), 0);
        });
        for (int strategy : new int[] { 0, 1, 3, 2 }) {
            var cat = new PlanCatalog();
            cat.selectAt("mine-1-11391", 11391);
            MiningLayout base = null;
            for (int i = 0; i < 4; i++) {
                if (i == 3) {
                    cat = new PlanCatalog();
                    cat.selectAt("mine-2-10096", 10096);
                }
                var q = cat.query();
                if (i == 1) {
                    q.draft = base;
                    q.exports = 1;
                }
                if (i == 2)
                    q.bridges = false;
                skipped = scored = 0;
                memo.clear();
                mode = strategy;
                AuditQuality.experiment = Thread.currentThread();
                long st = now();
                var result = new MiningPlanner().plan(() -> snap, null, (Drill) Blocks.mechanicalDrill, q);
                AuditQuality.experiment = null;
                long search = now() - st;
                if (i == 0) {
                    base = result;
                    if (strategy == 0)
                        preparation(snap, base, cat, q, (Drill) Blocks.mechanicalDrill);
                }
                if ((strategy == 1 || strategy == 3) && i == 2)
                    variants.add(result);
                int k = 0;
                for (var o : result.options) {
                    if (o.plan == null) {
                        out("NORESULT " + strategy + " " + i + " " + o.status);
                        continue;
                    }
                    long start = now();
                    var spec = predict(o, sink);
                    int[] a = run(spec, 1800, 3600);
                    long eval = now() - start;
                    out("RANK " + strategy + " " + i + " " + k++ + " " + search + " " + scored + " " + memo.size() + " "
                            + skipped + " " + o.coverage + " " + o.exports() + " " + o.links.size() + " "
                            + o.bridgeCount + " " + a[a.length - 1] + " " + eval + " "
                            + Arrays.deepHashCode(o.links.toArray()));
                }
            }
        }
        memo.clear();
    }

    static void micros() {
        guard();
        var c = Vars.player.core();
        var w = Vars.world;
        int x = c.tileX() + 12, y = c.tileY();
        var belt = (Conveyor) Blocks.conveyor;
        var orig = belt.buildType;
        float old = Time.time, delta = Time.delta;
        try {
            Time.delta = 1;
            belt.buildType = () -> new Count(belt);
            for (Block type : new Block[] { Blocks.junction, Blocks.overflowGate, Blocks.underflowGate,
                    Blocks.itemBridge }) {
                boolean bridge = type == Blocks.itemBridge;
                for (int block = 0; block < 3; block++) {
                    Time.time = 0;
                    var base = new ArrayList<Building>();
                    for (int[] d : new int[][] { { -2, 0, 0 }, { -1, 0, 0 }, { 0, -2, 1 }, { 0, -1, 1 }, { 0, 0, 0 },
                            { 1, 0, 0 }, { 0, 1, 1 }, { 3, 0, 0 }, { 6, 0, 0 }, { 7, 0, 0 }, { 3, -1, 1 } }) {
                        var t = w.tile(x + d[0], y + d[1]);
                        t.setBlock(d[1] == 0 && (d[0] == 0 || bridge && (d[0] == 3 || d[0] == 6)) ? type : belt, c.team,
                                d[2]);
                        base.add(t.build);
                    }
                    var b = base.toArray(new Building[0]);
                    if (bridge) {
                        ((ItemBridge.ItemBridgeBuild) b[4]).link = b[7].pos();
                        ((ItemBridge.ItemBridgeBuild) b[7]).link = b[8].pos();
                    }
                    var p = new PrivateNetwork(all, capture(b));
                    var a = p.nodes;
                    int[] actual = new int[3], model = new int[3];
                    int mismatch = 0;
                    for (tick = 0; tick < 5400; tick++) {
                        Time.time++;
                        p.tick++;
                        for (int j : new int[] { 1, 3 }) {
                            if (j == 3 && type != Blocks.junction)
                                continue;
                            int from = j - 1;

                            if (b[j].acceptItem(b[from], Items.copper))
                                b[j].handleItem(b[from], Items.copper);
                            if (a[j].acceptItem(a[from], Items.copper))
                                a[j].handleItem(a[from], Items.copper);
                        }
                        if (bridge && tick % 17 == 0) {
                            if (b[7].acceptItem(b[10], Items.copper))
                                b[7].handleItem(b[10], Items.copper);
                            if (a[7].acceptItem(a[10], Items.copper))
                                a[7].handleItem(a[10], Items.copper);
                        }
                        for (int j = 0; j < b.length; j++) {
                            b[j].update();
                            a[j].updateTile();
                        }
                        for (int k = 0; k < 3; k++) {
                            if (bridge ? (block == 1 && k == 2 || block == 2 && k == 2 && tick % 60 != 0)
                                    : (k == 0 && block == 1 || k == 1 && block == 2))
                                continue;
                            int j = k == 2 ? 9 : k + 5;
                            var out = (Count) b[j];
                            var local = (PrivateNetwork.Belt) a[j];
                            if (out.len != local.len)
                                mismatch++;
                            if (tick >= 1800) {
                                actual[k] += out.len;
                                model[k] += local.len;
                            }
                            out.len = local.len = 0;
                            out.items.clear();
                            local.items.size = 0;
                        }
                    }
                    out("MICRO " + type.name + " " + block + " " + Arrays.toString(actual) + " "
                            + Arrays.toString(model) + " " + mismatch);
                    for (var z : b)
                        z.tile.setAir();
                }
            }
        } finally {
            Time.time = old;
            Time.delta = delta;
            belt.buildType = orig;
        }
    }

    static void preparation(WorldSnapshot snap, MiningLayout base, PlanCatalog cat, PlanCatalog.Query request,
            Drill drill) throws Exception {
        var worker = Executors.newSingleThreadExecutor();
        cat.publish(request);
        long epoch = mod.HeatmapGenerator.changeVersion();
        try {
            for (int trial = 0; trial < 8; trial++) {
                var cache = new PlanPreparation();
                long st = now();
                PlanRecovery.onGameThread(() -> {
                    Trial.prepare(cache, worker, snap, epoch, cat, base, drill);
                    return null;
                });
                worker.submit(() -> {
                }).get(10, TimeUnit.SECONDS);
                long ready = now() - st;
                var q = cat.query();
                q.draft = base;
                q.exports = 1;
                q.direction = -1;
                q.delivery = base.destination;
                long start = now();
                var hit = cache.take(q, drill, epoch);
                long wait = now() - start;
                if (hit == null) {
                    out("CACHE miss");
                    continue;
                }
                start = now();
                int prepared = 0;
                for (var o : hit.options) {
                    if (o.evaluation != null)
                        prepared++;
                    run(predict(o, sink), 1800, 3600);
                }
                long simulation = now() - start;
                start = now();
                var cold = new MiningPlanner().plan(() -> snap, null, drill, q);
                long fresh = now() - start;
                if (!Arrays.deepEquals(hit.links.toArray(), cold.links.toArray()))
                    throw new AssertionError("cache");
                out("CACHE " + ready + " " + wait + " " + simulation + " " + fresh + " " + prepared);
            }
        } finally {
            worker.shutdownNow();
        }
    }

    // Direct native belt update only, at sentinel coordinates, on the fixture game
    // thread.
    // Inherited Edges still consults global tiles. Never execute on a player world.
    static class RawBelt extends Conveyor.ConveyorBuild {
        RawBelt(Conveyor c, int x, int y) {
            c.super();
            block = c;
            tile = new Tile(x, y);
            tile.build = this;
            items = new mindustry.world.modules.ItemModule();
            efficiency = 1;
        }

        public float delta() {
            return 1f;
        }

        public void sleep() {
        }

        public void noSleep() {
        }
    }

    static void horizon(MiningLayout l, String name) {
        var core = Vars.player.core();
        var item = MiningDemand.item(l.graph().resource);
        var b = new ArrayList<Building>();
        var belt = (Conveyor) Blocks.conveyor;
        var orig = belt.buildType;
        float old = Time.time, delta = Time.delta;
        try {
            Time.time = 0;
            Time.delta = 1;
            belt.buildType = () -> new Count(belt);
            core.items.set(item, 0);
            var p = new PrivateNetwork(all, predict(l, sink));
            for (var s : l.plan.steps) {
                var t = Vars.world.tile(s.x, s.y);
                t.setAir();
                t.setBlock(s.block, core.team, s.rotation);
                if (s.output != null && s.output.span)
                    ((ItemBridge.ItemBridgeBuild) t.build).link = Point2.pack(s.output.x, s.output.y);
                b.add(t.build);
            }
            tick = 1800;
            int seconds = 0;
            for (int win : new int[] { 15, 20, 30, 60, 120, 240 }) {
                p.resetCounts();
                for (var z : b)
                    if (z instanceof Count c)
                        c.count = 0;
                long begin = now();
                p.advance(win * 60);
                long elapsed = now() - begin;
                int before = core.items.get(item);
                for (int t = 0; t < win * 60; t++) {
                    Time.time++;
                    for (int i = 0; i < b.size(); i++)
                        b.get(i).update();
                }
                int err = 0, zeros = 0;
                StringBuilder counts = new StringBuilder();
                for (int i = 0; i < b.size(); i++)
                    if (b.get(i) instanceof Count c) {
                        if (c.count == 0)
                            zeros++;
                        err += Math.abs(c.count - p.nodes[i].count);
                        counts.append(" ").append(c.count);
                    }
                out("WINDOW " + name + " " + seconds + " " + win + " " + (core.items.get(item) - before) + " "
                        + p.received + " " + err + " " + zeros + " " + elapsed + counts);
                seconds += win;
            }
        } finally {
            for (var z : b)
                z.tile.setAir();
            Time.time = old;
            Time.delta = delta;
            belt.buildType = orig;
        }
    }

    static void raw() {
        guard();
        Conveyor c = (Conveyor) Blocks.conveyor;
        for (int n : new int[] { 16, 64, 128 }) {
            for (int rep = -3; rep < 9; rep++) {
                int warm = rep == 8 ? 7200 : 1800;
                long bytes = alloc(), st = now();
                RawBelt[] chain = new RawBelt[n + 2];
                Spec[] spec = new Spec[n + 2];
                for (int i = 0; i < chain.length; i++) {
                    var b = chain[i] = new RawBelt(c, i, 12);
                    spec[i] = new Spec(c, i, 12, 0);
                    if (i > 0) {
                        var prev = chain[i - 1];
                        prev.next = prev.nextc = b;
                        prev.aligned = true;
                    }
                }
                long setup = now() - st, allocated = alloc() - bytes;
                RawBelt first = chain[1], last = chain[n + 1];
                var p = new PrivateNetwork(all, spec);
                var from = p.nodes[0];
                var to = (PrivateNetwork.Belt) p.nodes[n + 1];
                int actual = 0, isolated = 0;
                st = now();
                for (int j = 0; j < warm + 3600; j++) {
                    if (first.acceptItem(chain[0], Items.copper))
                        first.handleItem(chain[0], Items.copper);
                    for (int i = 1; i <= n; i++)
                        chain[i].updateTile();
                    if (j >= warm)
                        actual += last.len;
                    last.len = 0;
                    last.items.clear();
                }
                long raw = now() - st;
                st = now();
                for (int j = 0; j < warm + 3600; j++) {
                    if (p.nodes[1].acceptItem(from, Items.copper))
                        p.nodes[1].handleItem(from, Items.copper);
                    for (int i = 1; i <= n; i++)
                        p.nodes[i].updateTile();
                    if (j >= warm)
                        isolated += to.len;
                    to.len = 0;
                    to.items.size = 0;
                }
                long local = now() - st;
                if (rep >= 0)
                    out((rep == 8 ? "FILLED " : "RAW ") + n + " " + setup + " " + allocated + " " + raw + " " + local
                            + " " + actual + " " + isolated + " " + (chain[n + 1].id - chain[0].id));
            }
        }
    }

    static void active(ArrayList<Spec[]> s) throws Exception {
        PlanRecovery.onGameThread(() -> {
            Vars.state.set(mindustry.core.GameState.State.playing);
            return null;
        });
        int[][] ref = s.stream().map(a -> run(a, 1800, 3600)).toArray(int[][]::new);
        for (int w : new int[] { 1, 2, 3, 4, 4, 3, 2, 1 }) {
            var pool = Executors.newFixedThreadPool(w);
            var tasks = new ArrayList<Callable<Boolean>>();
            for (int i = 0; i < 48; i++) {
                int k = i % 12;
                tasks.add(() -> Arrays.equals(run(s.get(k), 1800, 3600), ref[k]));
            }
            long f = Core.graphics.getFrameId(), start = now();
            try {
                for (var result : pool.invokeAll(tasks))
                    if (!result.get())
                        throw new AssertionError("indeterminism");
            } finally {
                pool.shutdown();
            }
            out("POOL " + w + " " + (now() - start) + " " + (Core.graphics.getFrameId() - f));
        }
    }

    public static void run() {
        guard();
        new Thread(() -> {
            try {
                var snap = PlanRecovery.onGameThread(() -> {
                    for (var t : Vars.world.tiles)
                        if (t.build != null && t.team() == Vars.player.team()
                                && !(t.block() instanceof mindustry.world.blocks.storage.CoreBlock))
                            t.setAir();
                    Vars.state.set(mindustry.core.GameState.State.paused);
                    all = Vars.content.items().copy();
                    return new WorldScanner().capture();
                });
                Thread.sleep(1500);
                var sims = new ArrayList<MiningLayout>();
                for (int rep = -1; rep < 4; rep++) {
                    var cat = new PlanCatalog();
                    cat.selectAt("mine-1-11391", 11391);
                    var lead = new PlanCatalog();
                    lead.selectAt("mine-2-10096", 10096);
                    MiningLayout base = null;
                    for (int i = 0; i < 4; i++) {
                        var q = (i == 3 ? lead : cat).query();
                        if (i == 1) {
                            q.draft = base;
                            q.exports = 1;
                        }
                        if (i == 2)
                            q.bridges = false;
                        AuditQuality.tracing = rep == 3 ? Thread.currentThread() : null;
                        var r = new MiningPlanner().plan(() -> snap, null, (Drill) Blocks.mechanicalDrill, q);
                        out("SEARCH " + rep + " " + i + " " + AuditQuality.finish() + " " + r.timing + " "
                                + Arrays.deepHashCode(r.links.toArray()));
                        if (i == 0)
                            base = r;
                        if (rep == 0 && r.plan != null)
                            sims.addAll(r.options);
                    }
                }
                ranking(snap, sims);
                out("SYSTEM " + System.getProperty("java.version") + " " + Runtime.getRuntime().availableProcessors());
                var saved = new ArrayList<Spec[]>();
                var job = new FutureTask<Void>(() -> {
                    guard();
                    int k = 0;
                    for (var l : sims)
                        bench("P" + k++, l, saved);
                    for (int i = 0; i < sims.size(); i++)
                        horizon(sims.get(i), "P" + i);
                    FlowProbe.gates();
                    direct();
                    micros();
                    raw();
                    return null;
                });
                Core.app.post(job);
                job.get(100, TimeUnit.SECONDS);
                active(saved);
                FlowProbe.live(sims.get(3));
                out("DONE");
            } catch (Throwable e) {
                e.printStackTrace();
            } finally {
                Core.app.post(() -> Core.app.exit());
            }
        }).start();
    }
}
