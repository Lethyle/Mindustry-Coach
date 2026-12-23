package mod.mining;

import java.util.ArrayList;
import java.util.List;

final class OreVein {
    int oreType;

    String key() {
        return "mine-" + oreType + "-" + tiles.get(0);
    }

    List<Integer> tiles = new ArrayList<>();
    double centroidX;
    double centroidY;
}
