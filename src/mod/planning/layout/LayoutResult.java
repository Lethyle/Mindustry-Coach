/*
 * Carry a connected placement and its routes back in world coordinates.
 *
 * Referenced by CollectorNetworkSearch, LayoutSearch, PlanCoordinator.
 */
package mod.planning.layout;

import java.util.ArrayList;
import java.util.List;

/** Connected packing in world coordinates. */
public final class LayoutResult {
    public final List<int[]> placements = new ArrayList<>();
    // source x/y, target x/y, terminal flag, span flag
    public final List<int[]> links = new ArrayList<>();
    float penalty;
    public float overload;
    int ports, streams;
    boolean hasCrossing;
    public int coverage, sacrificed, bridgeCount, bridgesOnOre;
}
