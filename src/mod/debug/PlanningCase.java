package mod.debug;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import java.nio.charset.StandardCharsets;
import mod.world.*;
import mod.io.NpyWriter;
import mod.mining.MiningLayout;
import mod.planning.layout.*;
import mindustry.Vars;
import mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild;

/** Capture game objects on the main thread. The writer only uses snapshots. */
public final class PlanningCase {
    public final MiningLayout plan;
    public final LayoutTrace trace = new LayoutTrace();
    public final byte[] input;
    public final boolean matches;

    public PlanningCase(MiningLayout layout) throws IOException {
        plan = layout;
        input = new LayoutFixture(layout.input, layout.total).encode();
        LayoutResult result = LayoutFixture.read(new ByteArrayInputStream(input)).replay(trace);
        matches = LayoutTrace.same(result, layout.drills, layout.links);
    }

    public static final class State {
        public final Path directory = Vars.dataDirectory.child("coach-cases").file().toPath();
        final WorldSnapshot world = new WorldScanner().capture();
        final String buildings, queue;
        final String map = Vars.state.map.name();
        final int build = mindustry.core.Version.build;

        public State() {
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
                if (original == null) {
                    entry(z, "grid.bin", input);
                    text(z, "timing.txt", plan.timing);
                    npy(z, dir, "solver-world.npy", plan.snapshot);
                    text(z, "case.txt",
                            "Format 1\nMap " + state.map + "\nGame build " + state.build + "\nPlan " + plan.key()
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
