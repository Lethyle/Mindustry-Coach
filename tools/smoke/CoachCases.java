package mod.planning.layout;

import java.nio.file.*;
import java.util.zip.ZipFile;
import java.util.Arrays;

public final class CoachCases {
    private static LayoutFixture open(String root, String id) throws Exception {
        try (var z = new ZipFile(Path.of(root, "case-" + id, "original.zip").toFile())) {
            return LayoutFixture.read(z.getInputStream(z.getEntry("grid.bin")));
        }
    }

    private static boolean contains(LayoutResult r, int... link) {
        return r.links.stream().anyMatch(a -> Arrays.equals(a, link));
    }

    public static void main(String[] args) throws Exception {
        if (Files.exists(Path.of(args[0], "case-1798117026640", "original.zip"))) {
            var lead = open(args[0], "1798117026640").replay(new LayoutTrace());
            if (lead.coverage < 38 || lead.streams != 1 || lead.overload > .00001f || lead.links.size() > 163
                    || contains(lead, 128, 88, 132, 88, 0, 1))
                throw new AssertionError("independent route lost");
        }
        if (args.length > 1) {
            for (int order = 0; order < 2; order++) {
                for (int step = 0; step < 2; step++) {
                    var path = Path.of(args[1], "order" + order + "step" + step + ".bin");
                    try (var in = Files.newInputStream(path)) {
                        var mine = LayoutFixture.read(in).replay(null);
                        if (mine.coverage != (order == step ? 31 : 27) || mine.streams != 1
                                || mine.links.stream().anyMatch(a -> a[5] == 2) || mine.overload > .00001f)
                            throw new AssertionError("neighbor conflict in " + path);
                    }
                }
            }
            System.out.println("PASS copper and lead in both construction orders");
        }
        var f = open(args[0], "1798105919628");
        var r = f.replay(null);
        System.out.println("legacy helper grid " + r.links.size() + " streams " + r.streams);
        if (r.links.size() > 159 || r.streams != 1 || r.coverage != 31 || r.overload > 0)
            throw new AssertionError();
        var g = f.grid;
        int end = (159 - g.bottom) * g.width + 151 - g.left;
        for (int p = end; p <= end + 3; p++)
            BeltGap.allowStub(g, p, end, -1);
        r = f.replay(null);
        System.out.println("stub " + r.links.size() + " streams " + r.streams);
        for (int x = 152; x <= 154; x++)
            if (!contains(r, x, 159, x - 1, 159, 0, 0))
                throw new AssertionError("Skipped helper belt " + x);
        if (!contains(r, 151, 159, 151, 158, 0, 0))
            throw new AssertionError("Did not turn loose end");
        if (r.streams != 1 || r.coverage != 31 || r.overload > 0)
            throw new AssertionError();
        var trace = new LayoutTrace();
        var turn = open(args[0], "1798106828997").replay(trace);
        if (turn.links.size() > 142 || turn.coverage != 31 || turn.overload > 0
                || !contains(turn, 118, 164, 118, 161, 0, 1) || !contains(turn, 118, 161, 117, 161, 0, 1))
            throw new AssertionError("turning collector");
        boolean found = false;
        for (var c : trace.candidates)
            for (var stage : c.stages)
                if (contains(stage.view, 118, 164, 118, 161, 0, 1) && contains(stage.view, 118, 161, 117, 161, 0, 1)) {

                    if (!c.decision.startsWith("Rejected") && !c.decision.startsWith("Skipped"))
                        found = true;
                }
        if (!found)
            throw new AssertionError("missing relay");
        var inline = open(args[0], "1798106635401").replay(null);
        System.out.println("inline " + inline.links.size() + " bridges " + inline.bridgeCount);
        if (inline.coverage != 38 || inline.overload > 0 || !contains(inline, 88, 148, 88, 151, 0, 1)
                || !contains(inline, 88, 151, 88, 152, 0, 1))
            throw new AssertionError("inline chain");

        LayoutGrid pocket = new LayoutGrid(0, 0, 7, 40, 1, 0);
        pocket.destination[10] = true;
        for (int p = 17; p < 39 * 7; p += 7)
            pocket.free[p] = true;
        if (!new NetworkSearch(pocket).accessible(17))
            throw new AssertionError("open approach");
        pocket.free[36 * 7 + 3] = false;
        if (new NetworkSearch(pocket).accessible(17))
            throw new AssertionError("sealed corridor");

        g.existingJunctions.set(10);
        g.additionalNeighbors.add(open(args[0], "1798106172449"));
        var copy = LayoutFixture.read(new java.io.ByteArrayInputStream(f.encode())).grid;
        if (copy.neighbor == null || copy.additionalNeighbors.size() != 1 || !copy.existingJunctions.get(10))
            throw new AssertionError("lost replay context");
        System.out.println("PASS unfinished component, relay topology, core access and multi-peer replay");
    }
}
