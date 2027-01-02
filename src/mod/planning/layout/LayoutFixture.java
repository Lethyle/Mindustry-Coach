/*
 * Persist resolved layout masks for reproducible offline routing.
 *
 * Referenced by LayoutSearch, MiningPlanner, MiningVariants.
 * Uses LayoutGrid, LayoutResult, LayoutSearch.
 */
package mod.planning.layout;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Versioned local routing input. Stores resolved game rules as grid masks. */
public final class LayoutFixture {
    public final LayoutGrid grid;
    public final int total;

    // Neighbor fixtures belong to a single planning request. Only the
    // requesting operation varies while comparing its alternative layouts.
    private LayoutResult independentPlan;

    LayoutResult independent(java.util.function.BooleanSupplier cancelled) {
        grid.cancelled = cancelled;
        if (independentPlan == null)
            independentPlan = new LayoutSearch(grid).solve(total);
        return independentPlan;
    }

    public LayoutFixture(LayoutGrid g, int n) {
        grid = g;
        total = n;
    }

    private static final int version = 0x434f4104;

    private static boolean[][] flags(LayoutGrid g) {
        return new boolean[][] { g.free, g.destination, g.protectedTiles, g.bridgeFree, g.installedPath, g.connected,
                g.target, g.junction };
    }

    private static int[][] numbers(LayoutGrid g) {
        return new int[][] { g.suffix, g.axis, g.spans, g.isolation, g.repair, g.requiredTarget, g.score };
    }

    public byte[] encode() throws IOException {
        if (grid.neighbor == null && grid.additionalNeighbors.isEmpty())
            return encodeLocal();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(encodeLocal());
        if (grid.neighbor != null)
            bytes.write(grid.neighbor.encode());
        for (LayoutFixture other : grid.additionalNeighbors)
            bytes.write(other.encode());
        return bytes.toByteArray();
    }

    public byte[] encodeLocal() throws IOException {
        LayoutGrid g = grid;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            for (int v : new int[] { version, total, g.left, g.bottom, g.width, g.height, g.side, g.offset,
                    g.bridgeRange })
                out.writeInt(v);
            out.writeFloat(g.unitRate);
            out.writeFloat(g.beltRate);
            out.writeBoolean(g.hasResidual);
            out.writeBoolean(g.hasSpans);
            out.writeBoolean(g.localBridges);
            out.writeBoolean(g.requireRoute);
            for (boolean[] row : flags(g))
                for (boolean v : row)
                    out.writeBoolean(v);
            for (int[] row : numbers(g))
                for (int v : row)
                    out.writeInt(v);
            for (float v : g.residual)
                out.writeFloat(v);
            for (List<Integer> row : Arrays.asList(g.candidates, g.fixed)) {
                out.writeInt(row.size());
                for (int v : row)
                    out.writeInt(v);
            }
            out.writeInt(g.existingJunctions.cardinality());
            for (int p = g.existingJunctions.nextSetBit(0); p >= 0; p = g.existingJunctions.nextSetBit(p + 1))
                out.writeInt(p);
            out.writeBoolean(g.requireBridge);
            out.writeUTF(g.interactions);
            for (BitSet mask : Arrays.asList(g.production, g.corridor, g.footprint)) {
                byte[] data = mask.toByteArray();
                out.writeInt(data.length);
                out.write(data);
            }
        }
        return bytes.toByteArray();
    }

    public static LayoutFixture read(InputStream source) throws IOException {
        return read(source, true);
    }

    private static LayoutFixture read(InputStream source, boolean allowNeighbor) throws IOException {
        DataInputStream in = new DataInputStream(source);
        int format = in.readInt();
        if (format != version && format != 0x434f4103 && format != 0x434f4102 && format != 0x434f4101)
            throw new IOException("Unknown fixture version");
        int total = in.readInt(), x = in.readInt(), y = in.readInt(), w = in.readInt(), h = in.readInt(),
                side = in.readInt(), offset = in.readInt();
        if (w < 3 || h < 3 || (long) w * h > 4000000 || side < 1 || side > 256)
            throw new IOException("Invalid dimensions");
        LayoutGrid g = new LayoutGrid(x, y, w, h, side, offset);
        g.bridgeRange = in.readInt();
        g.unitRate = in.readFloat();
        g.beltRate = in.readFloat();
        g.hasResidual = in.readBoolean();
        g.hasSpans = in.readBoolean();
        g.localBridges = in.readBoolean();
        g.requireRoute = in.readBoolean();
        for (boolean[] row : flags(g))
            for (int i = 0; i < row.length; i++)
                row[i] = in.readBoolean();
        for (int[] row : numbers(g))
            for (int i = 0; i < row.length; i++)
                row[i] = in.readInt();
        for (int i = 0; i < g.size; i++)
            g.residual[i] = in.readFloat();
        for (List<Integer> row : Arrays.asList(g.candidates, g.fixed)) {
            int n = in.readInt();
            if (n < 0 || n > g.size)
                throw new IOException("Invalid count");
            while (n-- > 0)
                row.add(in.readInt());
        }
        if (format >= 0x434f4102) {
            int count = in.readInt();
            if (count < 0 || count > g.size)
                throw new IOException("Invalid channel count");
            while (count-- > 0) {
                int p = in.readInt();
                if (p < 0 || p >= g.size)
                    throw new IOException("Invalid channel");
                g.existingJunctions.set(p);
            }
        }
        if (format >= 0x434f4103) {
            g.requireBridge = in.readBoolean();
            g.interactions = in.readUTF();
            for (BitSet mask : Arrays.asList(g.production, g.corridor, g.footprint)) {
                if (mask == g.footprint && format < version)
                    break;
                int count = in.readInt();
                if (count < 0 || count > (g.size + 7) / 8)
                    throw new IOException("Invalid route mask");
                byte[] data = new byte[count];
                in.readFully(data);
                mask.or(BitSet.valueOf(data));
            }
        }
        if (allowNeighbor) {
            PushbackInputStream tail = new PushbackInputStream(in);
            int marker;
            while ((marker = tail.read()) != -1) {
                tail.unread(marker);
                LayoutFixture other = read(tail, false);
                if (g.neighbor == null)
                    g.neighbor = other;
                else
                    g.additionalNeighbors.add(other);
            }
        }
        return new LayoutFixture(g, total);
    }

    public LayoutResult replay(LayoutTrace trace) {
        return replay(trace, -1);
    }

    // The expanded traversal can find a different primary before ranking.
    // Reproduce that traversal even if the primary itself won.
    public LayoutResult replay(LayoutTrace trace, int arrangement) {
        grid.trace = trace;
        var search = new LayoutSearch(grid);
        List<LayoutResult> alternatives = arrangement < 0 ? null : new ArrayList<>();
        LayoutResult result = search.solve(total, alternatives);
        if (arrangement > 0) {
            result = arrangement <= alternatives.size() ? alternatives.get(arrangement - 1) : null;
            if (result != null) {
                if (trace != null) {
                    trace.selected = null;
                    trace.winner(result, "Selected drill arrangement");
                }
                result = search.finish(result);
            }
        }
        if (result != null)
            CollectorNetworkSearch.compact(grid, result);
        if (trace != null)
            trace.finish();
        return result;
    }

    public static void main(String[] args) throws Exception {
        try (ZipFile zip = new ZipFile(args[0])) {
            var fixture = read(zip.getInputStream(zip.getEntry("grid.bin")));
            var trace = new LayoutTrace();
            int arrangement = -1;
            var entry = zip.getEntry("arrangement.txt");
            if (entry != null)
                try (var in = new DataInputStream(zip.getInputStream(entry))) {
                    if (entry.getSize() < 1 || entry.getSize() > 10)
                        throw new IOException("Invalid arrangement index");
                    byte[] digits = new byte[(int) entry.getSize()];
                    in.readFully(digits);
                    arrangement = Integer.parseInt(new String(digits, java.nio.charset.StandardCharsets.UTF_8));
                }
            var result = fixture.replay(trace, arrangement);
            if (result == null)
                throw new IOException("Selected arrangement was not generated");
            System.out.println("Coverage " + result.coverage + "/" + fixture.total + " links " + result.links.size());
            var out = new PrintWriter(System.out, true);
            trace.report(out);
        }
    }
}
