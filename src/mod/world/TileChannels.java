/*
 * Define the shared channel layout for scanner arrays.
 *
 * Referenced by MiningPlanner, TileClassifier, WorldScanner.
 */
package mod.world;

/** Stable byte offsets in the exported H x W x C tensor. */
public final class TileChannels {
    private TileChannels() {
    }

    public static final int PLAYABLE = 0;
    public static final int ORE = 1;
    public static final int LIQUID = 2;
    public static final int FRIENDLY_CORE = 3;
    public static final int ENEMY_CORE = 4;
    public static final int BUILT = 5;
    public static final int TURRET = 6;
    public static final int WALL = 7;
    public static final int DRILL = 8;
    public static final int CONVEYOR = 9;
    public static final int PIPE = 10;
    public static final int POWER = 11;
    public static final int FACTORY = 12;
    public static final int UNIT_FACTORY = 13;
    public static final int EXTRAS = 14;
    public static final int COUNT = 15;
}
