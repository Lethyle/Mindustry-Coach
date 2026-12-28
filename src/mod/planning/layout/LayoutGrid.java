/*
 * Represent the bounded search area with a closed border and local tile indices.
 *
 * Referenced by RouteCoordination, MiningVariants, LayoutFixture.
 * Uses LayoutFixture, RouteCoordination, LayoutTrace.
 */
package mod.planning.layout;

import java.util.ArrayList;
import java.util.List;

/**
 * Local planning window with a closed one-cell border. Candidate indices refer
 * to the lower-left footprint corner. Returned positions use game anchors. Set
 * scores, end points and transport masks before starting the search.
 */
public class LayoutGrid {
    public final int left, bottom, width, height, size, side, offset;

    public boolean receiver(int p) {
        return footprint.isEmpty() ? destination[p] : footprint.get(p);
    }

    public boolean crossesApproach(int p, int q) {
        if (footprint.isEmpty() || RouteCoordination.entrance(this, p))
            return false;
        int normal = Math.abs(q - p) == 1 ? width : 1;
        return footprint.get(p + 2 * normal) || p >= 2 * normal && footprint.get(p - 2 * normal);
    }

    public boolean throughPort(int p, int q) {
        return !receiver(q) && RouteCoordination.entrance(this, p);
    }

    public final boolean[] free, destination, protectedTiles, bridgeFree;
    public final boolean[] installedPath, connected, target;
    public final java.util.Map<Integer, Integer> retained = new java.util.HashMap<>();
    public mindustry.world.Block belt;
    public float unitRate, beltRate;
    public final float[] residual;
    public final int[] suffix, axis, spans, isolation;
    final int[] repair;
    public final boolean[] junction;

    public boolean allows(int p, int delta) {
        return axis[p] == 0 || axis[p] == Math.abs(delta);
    }

    public final int[] requiredTarget, score, cells;
    public final List<Integer> candidates = new ArrayList<>(), fixed = new ArrayList<>();
    public int bridgeRange;
    public boolean hasResidual, hasSpans, localBridges;
    public java.util.function.BooleanSupplier cancelled = () -> false;
    public LayoutTrace trace;
    public LayoutFixture neighbor;
    public final List<LayoutFixture> additionalNeighbors = new ArrayList<>();
    public boolean requireRoute = true;
    public boolean requireBridge;
    // Snapshot the constraints used by the final route pass for offline replay.
    public final java.util.BitSet footprint = new java.util.BitSet(), production = new java.util.BitSet(),
            corridor = new java.util.BitSet();
    public String interactions = "";
    final int[] rim, outward;
    final java.util.BitSet existingJunctions = new java.util.BitSet();

    public LayoutGrid(int left, int bottom, int width, int height, mindustry.world.Block block) {
        this(left, bottom, width, height, block.size, block.sizeOffset);
    }

    public LayoutGrid(int left, int bottom, int width, int height, int side, int offset) {
        if (width < 3 || height < 3 || side < 1 || offset > 0 || offset <= -side)
            throw new IllegalArgumentException("Invalid grid or footprint");
        this.left = left;
        this.bottom = bottom;
        this.width = width;
        this.height = height;
        this.side = side;
        this.offset = offset;
        size = Math.multiplyExact(width, height);
        free = new boolean[size];
        destination = new boolean[size];
        protectedTiles = new boolean[size];
        bridgeFree = new boolean[size];
        installedPath = new boolean[size];
        connected = new boolean[size];
        target = new boolean[size];
        residual = new float[size];
        suffix = new int[size];
        repair = new int[size];
        isolation = new int[size];
        axis = new int[size];
        spans = new int[4 * size];
        junction = new boolean[size];
        requiredTarget = new int[size];
        score = new int[size];
        cells = new int[side * side];
        rim = new int[side * 4];
        outward = new int[rim.length];
        // Preserve row-major tie order, visiting only external faces during routing.
        int k = 0;
        for (int y = 0; y < side; y++)
            for (int x = 0; x < side; x++) {
                int p = y * width + x;
                cells[y * side + x] = p;
                if (x == side - 1)
                    k = edge(k, p, 1);
                if (y == side - 1)
                    k = edge(k, p, width);
                if (x == 0)
                    k = edge(k, p, -1);
                if (y == 0)
                    k = edge(k, p, -width);
            }
    }

    private int edge(int k, int p, int d) {
        rim[k] = p + d;
        outward[k] = d;
        return k + 1;
    }

    public int x(int p) {
        return left + p % width;
    }

    public int y(int p) {
        return bottom + p / width;
    }

    public int anchorX(int p) {
        return x(p) - offset;
    }

    public int anchorY(int p) {
        return y(p) - offset;
    }

    /**
     * Add an existing source once, even when discovered through multiple occupied
     * cells.
     */
    public void retain(int anchorX, int anchorY) {
        int x = anchorX + offset - left, y = anchorY + offset - bottom;
        if (x < 1 || y < 1 || x + side >= width || y + side >= height)
            return;
        int p = y * width + x;
        if (!fixed.contains(p))
            fixed.add(p);
    }

    public boolean fits(int p) {
        int x = p % width, y = p / width;
        return x >= 1 && y >= 1 && x + side < width && y + side < height;
    }

    public boolean clear(int p) {
        if (!fits(p))
            return false;
        for (int cell : cells)
            if (!free[p + cell])
                return false;
        return true;
    }
}
