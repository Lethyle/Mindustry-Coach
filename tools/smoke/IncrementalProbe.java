package mod.world;

import arc.Core;
import arc.Events;
import arc.util.Log;
import arc.util.Timer;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.core.GameState;
import mindustry.game.Team;
import mindustry.game.EventType;
import mindustry.io.SaveIO;
import mindustry.mod.Mod;
import mindustry.world.Tile;
import java.nio.file.*;
import java.util.Arrays;
import mod.io.*;

/**
 * Disposable profile only. Compare the installed mod's files to an independent
 * full traversal.
 */
public class IncrementalProbe extends Mod {
    private int stage;
    private BlockRegistry registry;
    private byte[] reference;
    private ScanStatistics totals;
    private Path dir;
    private long idleStamp, idleBatches, start, baseBatches;
    private int burst;
    private long lastMutation;

    public IncrementalProbe() {
        Events.on(EventType.ClientLoadEvent.class, e -> {
            if (!Vars.dataDirectory.file().getName().equals("incrementalTest"))
                return;
            Timer.schedule(() -> {
                SaveIO.load(Vars.dataDirectory.child("fork.msav"));
                Vars.state.set(GameState.State.playing);
                registry = new BlockRegistry();
                dir = Vars.modDirectory.file().toPath();
                reference = new byte[Vars.world.width() * Vars.world.height() * TileChannels.COUNT];
                Timer.schedule(this::step, 3f, .65f);
            }, 2f);
            Timer.schedule(() -> Core.app.exit(), 42f);
        });
    }

    private WorldSnapshot full() {
        int w = Vars.world.width(), h = Vars.world.height();
        totals = new ScanStatistics();
        TileClassifier classifier = new TileClassifier(registry, Vars.player.team(), totals);
        for (int y = 0; y < h; y++) {
            int k = (h - 1 - y) * w * TileChannels.COUNT;
            for (int x = 0; x < w; x++, k += TileChannels.COUNT) {
                Tile tile = Vars.world.tile(x, y);
                if (tile != null)
                    classifier.write(tile, reference, k);
                else
                    Arrays.fill(reference, k, k + TileChannels.COUNT, (byte) 0);
            }
        }
        return new WorldSnapshot(w, h, TileChannels.COUNT, reference, 0);
    }

    private void step() {
        try {
            if (stage == 16 && (burst < 40 || System.nanoTime() - lastMutation < 400_000_000L))
                return;
            var map = full();
            Path npy = dir.resolve("TileData.npy"), expected = dir.resolve("reference.npy");
            Path json = dir.resolve("TileData_debug.json"), stats = dir.resolve("reference.json");
            NpyWriter.write(expected, map);
            DebugJsonWriter.write(stats, map.width, map.height, totals);
            long diff = Files.mismatch(expected, npy), jd = Files.mismatch(stats, json);
            var main = Vars.mods.getMod("mindustry-coach").main;
            var field = main.getClass().getDeclaredField("scanner");
            field.setAccessible(true);
            Object scanner = field.get(main);
            var schedulerField = main.getClass().getDeclaredField("scheduler");
            schedulerField.setAccessible(true);
            Object scheduler = schedulerField.get(main);
            long batches = (long) scheduler.getClass().getMethod("batches").invoke(scheduler);
            if (stage == 16 && burst < 40)
                return;
            Log.info("PARITY @ npy @ json @ touched @", stage, diff, jd,
                    scanner.getClass().getMethod("touched").invoke(scanner));
            if (diff != -1 || jd != -1)
                throw new AssertionError("parity " + stage);
            var tile = Vars.world.tile(130, 35);
            var team = Vars.player.team();
            switch (stage++) {
            case 0:
                idleBatches = batches;
                idleStamp = Files.getLastModifiedTime(npy).toMillis();
                break;
            case 1:
                if (idleBatches != batches || idleStamp != Files.getLastModifiedTime(npy).toMillis())
                    throw new AssertionError("idle output");
                tile.setBlock(Blocks.conveyor, team);
                break;
            case 2:
                tile.setBlock(Blocks.blastDrill, team);
                break;
            case 3:
                tile.setAir();
                break;
            case 4:
                tile.setBlock(Blocks.graphitePress, Team.crux);
                break;
            case 5:
                tile.build.changeTeam(team);
                break;
            case 6:
                tile.setAir();
                tile.setOverlay(Blocks.oreLead);
                break;
            case 7:
                tile.setFloor(Blocks.sand.asFloor());
                break;
            case 8:
                for (int i = 0; i < 50; i++)
                    Vars.world.tile(105 + i, 30).setBlock(Blocks.copperWall, Team.crux);
                break;
            case 9:
                for (int i = 0; i < 50; i++)
                    Vars.world.tile(105 + i, 30).setAir();
                break;
            case 10:
                tile.setBlock(Blocks.coreShard, Team.crux);
                break;
            case 11:
                tile.setAir();
                break;
            case 12:
                tile.setBlock(Blocks.blastDrill, team);
                break;
            case 13:
                tile.setBlock(Blocks.conveyor, team);
                break;
            case 14:
                tile.setAir();
                break;
            case 15:
                start = System.nanoTime();
                baseBatches = batches;
                Timer.schedule(() -> {
                    Vars.world.tile(105 + burst, 30).setBlock(Blocks.copperWall, Team.crux);
                    burst++;
                    lastMutation = System.nanoTime();
                }, .01f, .03f, 39);
                break;
            default:
                Log.info("BURST @ events @ batches @ ms", burst, batches - baseBatches,
                        (System.nanoTime() - start) / 1_000_000L);
                if (batches - baseBatches < 2 || batches - baseBatches >= 40)
                    throw new AssertionError("batching");
                benchmark();
                Log.info("PARITY PASS");
                Core.app.exit();
            }
        } catch (Throwable ex) {
            Log.err(ex);
            Core.app.exit();
        }
    }

    private void benchmark() throws Exception {
        WorldScanner cache = new WorldScanner();
        cache.capture();
        for (int n : new int[] { 1, 4, 16, 50, 500 }) {
            long[] old = new long[41], inc = new long[41];
            for (int i = -12; i < old.length; i++) {
                long t = System.nanoTime();
                for (int j = 0; j < n; j++)
                    cache.mark(Vars.world.tile(100 + j % 50, 30 + j / 50));
                var snapshot = cache.capture();
                long middle = System.nanoTime();
                var expected = full();
                long end = System.nanoTime();
                if (!Arrays.equals(snapshot.bytes, expected.bytes))
                    throw new AssertionError("benchmark");
                if (i >= 0) {
                    inc[i] = middle - t;
                    old[i] = end - middle;
                }
            }
            Arrays.sort(inc);
            Arrays.sort(old);
            Log.info("BENCH @ actual @ ns incremental @ p95 @ full @ p95 @", n, cache.touched(), inc[20], inc[38],
                    old[20], old[38]);
        }
        long[] writes = new long[21];
        for (int i = 0; i < writes.length; i++) {
            var frame = cache.capture();
            long t = System.nanoTime();
            NpyWriter.write(dir.resolve("benchmark.npy"), frame);
            DebugJsonWriter.write(dir.resolve("benchmark.json"), frame.width, frame.height, cache.statistics());
            writes[i] = System.nanoTime() - t;
        }
        Arrays.sort(writes);
        Log.info("WRITE ns @ p95 @", writes[10], writes[19]);
    }
}
