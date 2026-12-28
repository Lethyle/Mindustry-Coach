/*
 * Describe a single anchored building and check its required configuration.
 *
 * Referenced by ItemRoutes, BuildPlan, MiningPlanAdapter.
 */
package mod.planning;

import java.util.Objects;
import java.util.function.Function;
import mindustry.Vars;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;

/**
 * An anchored footprint and optional configuration requirements, evaluated on
 * the game thread.
 */
public final class PlanStep {
    public enum State {
        OPEN, DONE, CONFLICT, QUEUED
    }

    public static final class Output {
        public final int x, y;
        public final boolean span, terminal;

        public Output(int x, int y, boolean span, boolean terminal) {
            this.x = x;
            this.y = y;
            this.span = span;
            this.terminal = terminal;
        }
    }

    public enum Role {
        PRIMARY, PROTECTION, CONNECTION, TRANSPORT
    }

    public final Role role;
    public final int rotation;
    public final Object config;
    public final Output output;
    public final Block block;
    public final int x, y;
    private final Function<Building, State> configuration;

    public PlanStep(Block block, int x, int y) {
        this(block, x, y, b -> State.DONE);
    }

    public PlanStep(Block block, int x, int y, Function<Building, State> configuration) {
        this(block, x, y, configuration, null);
    }

    public PlanStep(Block block, int x, int y, Function<Building, State> configuration, Output output) {
        this(block, x, y, configuration, output, Role.PRIMARY, 0, null);
    }

    public PlanStep(Block block, int x, int y, Function<Building, State> configuration, Output output, Role role,
            int rotation, Object config) {
        this.role = role;
        this.rotation = rotation;
        this.config = config;
        this.output = output;
        this.block = Objects.requireNonNull(block);
        this.x = x;
        this.y = y;
        this.configuration = Objects.requireNonNull(configuration);
    }

    public static PlanStep rotated(Block block, int x, int y, int rotation) {
        return rotated(block, x, y, rotation, null);
    }

    public static PlanStep rotated(Block block, int x, int y, int rotation, Output output) {
        return new PlanStep(block, x, y, b -> b.rotation == rotation ? State.DONE : State.CONFLICT, output,
                Role.PRIMARY, rotation, null);
    }

    /**
     * Receiver and junction rotations are placeholders. Follow the planned edge.
     */
    public int outputDirection() {
        return output == null || output.span ? -1 : Tile.relativeTo(x, y, output.x, output.y);
    }

    public static Block blockOf(Building b) {
        return b instanceof ConstructBuild ? ((ConstructBuild) b).current : b.block;
    }

    public State check(Team team) {
        State pending = QueueTiles.state(this);
        if (pending != null)
            return pending;
        Building match = null;
        int offset = block.sizeOffset;
        for (int dx = 0; dx < block.size; dx++)
            for (int dy = 0; dy < block.size; dy++) {
                Tile tile = Vars.world.tile(x + offset + dx, y + offset + dy);
                if (tile == null)
                    return State.CONFLICT;
                Building b = tile.build;
                if (b == null) {
                    if (!tile.block().isAir() && !tile.block().alwaysReplace)
                        return State.CONFLICT;
                    continue;
                }
                if (block == mindustry.content.Blocks.junction && b.team == team
                        && b.block instanceof mindustry.world.blocks.distribution.Conveyor && output != null) {
                    int direction = output.x > x ? 0 : output.y > y ? 1 : output.x < x ? 2 : 3;
                    return (direction + 2) % 4 == b.rotation ? State.CONFLICT : State.OPEN;
                }
                if (b.team != team || b.tileX() != x || b.tileY() != y || blockOf(b) != block)
                    return State.CONFLICT;
                match = b;
            }
        // | match instanceof ConstructBuild)|A construction site can already report the
        // requested block before it is usable.
        if (match == null || match instanceof ConstructBuild)
            return State.OPEN;
        return configuration.apply(match);
    }
}
