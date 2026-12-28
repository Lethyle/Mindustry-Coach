/*
 * Describe a connected resource deposit for site selection and coverage calculations.
 *
 * Referenced by MiningPlanner, RouteNeighbors, OreVeinDetector.
 * Uses BlockRegistry, LayoutSearch.
 */
package mod.mining;

import java.util.ArrayList;
import java.util.List;

final class OreVein {
    int oreType;

    String original;

    boolean extensive() {
        return tiles.size() > mod.planning.layout.LayoutSearch.ordinaryLimit;
    }

    boolean sand() {
        String[] names = mod.world.BlockRegistry.canonicalOreList;
        return oreType > 0 && oreType <= names.length && "sand".equals(names[oreType - 1]);
    }

    // Only the routing mask changes. Drill targeting uses the original deposit.
    boolean protectsRoutingSpace() {
        return !extensive() || !sand();
    }

    String key() {
        if (original != null)
            return original;
        return "mine-" + oreType + "-" + tiles.get(0);
    }

    List<Integer> tiles = new ArrayList<>();
    double centroidX;
    double centroidY;
}
