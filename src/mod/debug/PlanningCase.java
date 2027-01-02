/*
 * Capture planning evidence on the game thread for later serialization.
 *
 * Referenced by PlanDebug.
 * Uses LayoutFixture, LayoutTrace, MiningLayout.
 */
package mod.debug;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import java.nio.charset.StandardCharsets;
import mod.world.*;
import mod.io.NpyWriter;
import mod.io.TileFiles;
import mod.mining.MiningLayout;
import mod.planning.layout.*;
import mindustry.Vars;
import mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild;

public final class PlanningCase {
    public final MiningLayout plan;
    public final LayoutTrace trace = new LayoutTrace();
    public final byte[] input;
    public final boolean matches;

    public PlanningCase(MiningLayout layout) throws IOException {
        plan = layout;
        if (layout.input == null || layout.plan == null) {
            input = layout.input == null ? null : new LayoutFixture(layout.input, layout.total).encode();
            matches = false;
            return;
        }
        var fixture = LayoutFixture
                .read(new ByteArrayInputStream(new LayoutFixture(layout.input, layout.total).encode()));
        var g = fixture.grid;
        g.retained.putAll(layout.input.retained);
        if (layout.edit != null)
            layout.edit.restore(g);
        input = fixture.encode();
        boolean edited = !layout.reserved.isEmpty() || !layout.assignments.isEmpty();
        LayoutResult result = edited ? null
                : layout.edit == null ? fixture.replay(trace, layout.arrangement) : layout.edit.replay(g);
        if (result != null && layout.destination != null && !layout.destination.finish(result.links))
            result = null;
        matches = result != null && LayoutTrace.same(result, layout.drills, layout.links);
        trace.published(layout.drills, layout.links, layout.coverage);
    }

    public static final class State {
        public final Path directory = TileFiles.directory().resolve("cases");
        final WorldSnapshot world = new WorldScanner().capture();
        final String buildings, queue, interactions, rules;
        final String map = Vars.state.map.name();
        final int build = mindustry.core.Version.build;

        public State(String interactions) {
            this.interactions = interactions;
            var tech = new StringBuilder("block,unlocked,banned,environment\n");
            for (var block : Vars.content.blocks())
                if (block instanceof mindustry.world.blocks.production.Drill
                        || block.category == mindustry.type.Category.distribution)
                    tech.append(block.name).append(',').append(block.unlockedNowHost()).append(',')
                            .append(block.isBanned()).append(',').append(block.environmentBuildable()).append('\n');
            rules = tech.toString();
            StringBuilder b = new StringBuilder("x,y,block,rotation,team,bridgeTargetX,bridgeTargetY\n");
            for (var tile : Vars.world.tiles) {
                var t = tile.build;
                if (t == null || t.tile != tile || t.team != Vars.player.team())
                    continue;
                b.append(tile.x).append(',').append(tile.y).append(',').append(t.block.name).append(',')
                        .append(t.rotation).append(',').append(t.team.id).append(',');
                int link = t instanceof ItemBridgeBuild ? ((ItemBridgeBuild) t).link : -1;
                if (link != -1)
                    b.append(arc.math.geom.Point2.x(link)).append(',').append(arc.math.geom.Point2.y(link));
                else
                    b.append(',');
                b.append('\n');
            }
            buildings = b.toString();
            b = new StringBuilder("x,y,block,rotation,breaking,relativeLinkX,relativeLinkY\n");
            if (Vars.player.unit() != null)
                for (var a : Vars.player.unit().plans()) {
                    b.append(a.x).append(',').append(a.y).append(',').append(a.block == null ? "" : a.block.name)
                            .append(',').append(a.rotation).append(',').append(a.breaking).append(',');
                    if (a.config instanceof arc.math.geom.Point2) {
                        var point = (arc.math.geom.Point2) a.config;
                        b.append(point.x).append(',').append(point.y);
                    } else
                        b.append(',');
                    b.append('\n');
                }
            queue = b.toString();
        }
    }

    private static void entry(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    private static void text(ZipOutputStream zip, String name, String value) throws IOException {
        entry(zip, name, value.getBytes(StandardCharsets.UTF_8));
    }

    private static void npy(ZipOutputStream zip, Path dir, String name, WorldSnapshot world) throws IOException {
        Path tmp = Files.createTempFile(dir, "scan-", ".npy");
        try {
            NpyWriter.write(tmp, world);
            entry(zip, name, Files.readAllBytes(tmp));
        } finally {
            Files.deleteIfExists(tmp);
            Files.deleteIfExists(tmp.resolveSibling(tmp.getFileName() + ".tmp"));
        }
    }

    public Path save(State state, Path original, int candidate, int stage) throws IOException {
        Path dir = original == null
                ? Files.createDirectory(
                        Files.createDirectories(state.directory).resolve("case-" + System.currentTimeMillis()))
                : original.getParent();
        if (original != null && !Files.isRegularFile(original))
            throw new IOException("Missing case baseline");
        String id = original == null ? "original" : "solution-" + System.currentTimeMillis();
        Path tmp = Files.createTempFile(dir, "writing-", ".tmp");
        try {
            try (ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
                text(z, "interactions.tsv", state.interactions);
                text(z, "rules-at-export.csv", state.rules);
                text(z, "planning-activity.txt", mod.planning.PlanningActivity.current.report());
                text(z, "diagnostics.txt", plan.diagnostics);
                if (plan.input != null) {
                    var g = plan.input;
                    text(z, "search.csv",
                            "left,bottom,width,height,placements,reusedExits\n" + g.left + "," + g.bottom + ","
                                    + g.width + "," + g.height + "," + g.candidates.size() + "," + plan.handoffs.size()
                                    + "\n");
                }
                if (plan.arrangement >= 0 && plan.edit == null)
                    text(z, "arrangement.txt", Integer.toString(plan.arrangement));
                String detailsText = plan.candidateDetails();
                if (!detailsText.isEmpty())
                    text(z, "candidate-details.txt", detailsText);
                if (!plan.candidateReport.isEmpty())
                    text(z, "candidates.csv", plan.candidateReport);
                if (original == null && (plan.input == null || plan.plan == null)) {
                    if (input != null)
                        entry(z, "grid.bin", input);
                    if (plan.snapshot != null)
                        npy(z, dir, "solver-world.npy", plan.snapshot);
                    text(z, "timing.txt", plan.timing);
                    text(z, "case.txt", "Format 2\nMap " + state.map + "\nGame build " + state.build + "\nNo plan\n"
                            + plan.status + "\n" + plan.diagnostics);
                } else if (original == null) {
                    entry(z, "grid.bin", input);
                    text(z, "timing.txt", plan.timing);
                    var ports = new StringBuilder("x,y,connected,destinationX,destinationY,rotation\n");
                    if (plan.editable())
                        for (var out : plan.graph().outputs) {
                            var e = out.exit;
                            var d = plan.assignments.getOrDefault(arc.math.geom.Point2.pack(e.x, e.y),
                                    plan.destination);
                            ports.append(e.x).append(',').append(e.y).append(',').append(plan.connected(e)).append(',')
                                    .append(d == null ? ",," : d.x + "," + d.y + "," + d.rotation).append('\n');
                        }
                    text(z, "outputs.csv", ports.toString());
                    var blocks = new StringBuilder("x,y,block,rotation\n");
                    for (var step : plan.plan.steps)
                        blocks.append(step.x).append(',').append(step.y).append(',').append(step.block.name).append(',')
                                .append(step.rotation).append('\n');
                    text(z, "planned-blocks.csv", blocks.toString());
                    if (!plan.forks.isEmpty()) {
                        var splits = new StringBuilder("x,y,block,branchX,branchY,filter\n");
                        for (var fork : plan.forks.entrySet())
                            for (int side : fork.getValue()) {
                                int from = fork.getKey(), to = side;
                                var device = plan.devices.get(from);
                                splits.append(arc.math.geom.Point2.x(from)).append(',')
                                        .append(arc.math.geom.Point2.y(from)).append(',').append(device.name)
                                        .append(',').append(arc.math.geom.Point2.x(to)).append(',')
                                        .append(arc.math.geom.Point2.y(to)).append(',');
                                if (device instanceof mindustry.world.blocks.distribution.Sorter)
                                    splits.append(plan.filters.getOrDefault(from,
                                            mod.mining.MiningDemand.item(plan.graph().resource)).name);
                                splits.append('\n');
                            }
                        text(z, "branches.csv", splits.toString());
                    }
                    var details = new StringBuilder("candidate,delivery,stalled,blockedPorts,cost,links,hash\n");
                    int index = 0;
                    for (var m : plan.options)
                        details.append(++index).append(',').append(m.measuredDelivery).append(',').append(m.stalled)
                                .append(',').append(m.blockedPorts).append(',').append(m.cost).append(',')
                                .append(m.links.size()).append(',').append(Arrays.deepHashCode(m.links.toArray()))
                                .append('\n');
                    text(z, "ranking.csv", details.toString());
                    if (plan.edit != null) {
                        var e = plan.edit;
                        var seed = new StringBuilder("face " + e.face + " count " + e.count + " locked " + e.locked
                                + " compact " + e.compact + "\n");
                        for (var a : e.seed.collection)
                            seed.append(a.x + " " + a.y + " " + a.tx + " " + a.ty + " " + a.kind + " " + a.flow + "\n");
                        for (var o : e.seed.outputs)
                            seed.append("exit " + o.exit.x + " " + o.exit.y + " " + o.exit.flow + "\n");
                        text(z, "edit.txt", seed.toString());
                    }
                    var evaluation = plan.evaluation;
                    if (evaluation != null && evaluation.values != null) {
                        var rates = new StringBuilder("x,y,tx,ty,rate\n");
                        for (var part : Arrays.asList(plan.graph().collection, plan.graph().delivery))
                            for (var a : part)
                                rates.append(a.x + "," + a.y + "," + a.tx + "," + a.ty + "," + evaluation.values.get(a)
                                        + "\n");
                        text(z, "rates.csv", rates.toString());
                        var audit = evaluation.audit;
                        if (audit != null) {
                            text(z, "flow-nodes.csv", audit.nodes());
                            text(z, "flow-transfers.csv", audit.transfers());
                            text(z, "flow-window.txt", audit.summary());
                        }
                    }
                    npy(z, dir, "solver-world.npy", plan.snapshot);
                    text(z, "case.txt",
                            "Format 2\nMap " + state.map + "\nGame build " + state.build + "\nPlan " + plan.key()
                                    + "\nBlock " + plan.drill.name + "\n" + plan.plan.summary + "\nReplay matches "
                                    + matches + "\nViewed candidate " + candidate + " stage " + stage
                                    + "\nSolver input is grid.bin. Before is the world at export.\n");
                    text(z, "published.txt", "Placements " + Arrays.deepToString(plan.drills.toArray()) + "\nLinks "
                            + Arrays.deepToString(plan.links.toArray()));
                    z.putNextEntry(new ZipEntry("trace.txt"));
                    PrintWriter w = new PrintWriter(new OutputStreamWriter(z, StandardCharsets.UTF_8));
                    trace.report(w);
                    w.flush();
                    if (w.checkError())
                        throw new IOException("Trace write failed");
                    z.closeEntry();
                } else {
                    text(z, "parent.txt", dir.getFileName() + "/original.zip");
                }
                String prefix = original == null ? "before/" : "solution/";
                npy(z, dir, prefix + "world.npy", state.world);
                text(z, prefix + "buildings.csv", state.buildings);
                text(z, prefix + "queue.csv", state.queue);
            }
            return Files.move(tmp, dir.resolve(id + ".zip"));
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
