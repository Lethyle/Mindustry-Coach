/*
 * Capture the bounded terrain and equipment rules used to solve one deposit.
 *
 * Referenced by MiningPlanner, CollectionBalance, DeliveryEdit.
 * Uses MiningDemand, HeatmapGenerator, LayoutGrid.
 */
package mod.mining;

import mod.planning.layout.DestinationField;
import mindustry.Vars;
import mindustry.game.Team;
import mindustry.world.*;
import mindustry.world.blocks.production.Drill;

/**
 * Small, bounded planning window. Only captureRules touches live game objects.
 */
final class MiningSite extends mod.planning.layout.LayoutGrid {
    int extraPadding;
    final boolean[] ore;
    private final Drill drill;
    private final int oreId;
    public String resource;
    java.util.function.BiConsumer<mod.planning.layout.LayoutGrid, mod.planning.layout.LayoutResult> discover;
    mod.planning.Delivery delivery;

    void configure(mod.planning.PlanCatalog.Query q, mod.planning.layout.TransportNetwork network) {
        if (q != null) {
            belt = q.belt;
            delivery = q.delivery;
        }
        if (belt == null)
            belt = mindustry.content.Blocks.conveyor;
        captureRules(network);
        if (delivery != null)
            delivery.restrict(this);
    }

    float baseline;
    String diagnostics = "";

    public boolean fullyServed() {
        return fixed.stream().allMatch(p -> connected[p]);
    }

    final java.util.List<Integer> obstacles = new java.util.ArrayList<>();

    private DestinationField.Access access;

    static MiningSite create(int w, int h, OreVein vein, DestinationField field, byte[] blocked, boolean[] cores,
            byte[] resources, Drill drill, int side, int offset, int extra, MiningDemand demand) {
        var source = field.access(vein.tiles);
        int[] bounds = field.window(vein.tiles, source);
        boolean checkAccess = demand != null && field.multiple() && source.reachable();
        if (checkAccess)
            demand.network.includeAccess(bounds, source);
        int minX = bounds[0], minY = bounds[1], maxX = bounds[2], maxY = bounds[3];
        // One sentinel ring keeps every neighbor access inside the arrays.
        int pad = Math.max(5, side) + extra;
        int left = Math.max(0, minX - pad) - 1, bottom = Math.max(0, minY - pad) - 1;
        var result = new MiningSite(left, bottom, Math.min(w, maxX + pad + 1) - left + 1,
                Math.min(h, maxY + pad + 1) - bottom + 1, w, vein, blocked, cores, resources, drill, side, offset);
        result.extraPadding = extra;
        result.access = checkAccess ? source : null;
        return result;
    }

    private MiningSite(int left, int bottom, int width, int height, int w, OreVein vein, byte[] blocked,
            boolean[] cores, byte[] resources, Drill drill, int side, int offset) {
        super(left, bottom, width, height, side, offset);
        this.drill = drill;
        oreId = vein.oreType;
        ore = target;
        for (int p : vein.tiles)
            ore[(p / w - bottom) * width + p % w - left] = true;
        for (int j = 1; j < height - 1; j++)
            for (int i = 1; i < width - 1; i++) {
                int p = j * width + i, world = (j + bottom) * w + i + left;
                destination[p] = cores[world];
                protectedTiles[p] = ore[p] || resources[world] != 0;
                free[p] = blocked[world] == 0;
            }
        for (int y = 1; y + side < height; y++)
            for (int x = 1; x + side < width; x++) {
                int p = y * width + x;
                for (int cell : cells)
                    if (ore[p + cell])
                        score[p]++;
                if (score[p] > 0 && clear(p))
                    candidates.add(p);
            }
    }

    void captureRules(mod.planning.layout.TransportNetwork network) {
        long version = mod.planning.PlanningChanges.version();
        Team team = Vars.player.team();
        context = new mod.planning.layout.RouteContext(this, team, Vars.world.width(), access);
        cancelled = new java.util.function.BooleanSupplier() {
            long checked = version;

            public boolean getAsBoolean() {
                if (Thread.currentThread().isInterrupted())
                    return true;
                long latest = mod.planning.PlanningChanges.version();
                if (checked == latest)
                    return false;
                if (!mod.planning.PlanningChanges.valid(checked, MiningSite.this))
                    return true;
                checked = latest;
                return false;
            }
        };
        if (!MiningDemand.available(drill) || !MiningDemand.compatible(drill, oreId)) {
            candidates.clear();
            return;
        }
        mod.planning.QueueTiles.reserve(this);
        candidates.removeIf(
                p -> !clear(p) || !Build.validPlace(drill, team, anchorX(p), anchorY(p), 0) || !canMine(p, drill));
        for (int p = 0; p < size; p++) {
            if (!free[p] && p % width != 0 && p % width != width - 1 && p >= width && p < size - width
                    && Vars.world.build(x(p), y(p)) != null)
                obstacles.add(y(p) * Vars.world.width() + x(p));
            if (ore[p]) {
                mindustry.gen.Building b = Vars.world.build(x(p), y(p));
                if (b != null && b.team == team && mod.planning.PlanStep.blockOf(b) == drill) {
                    retain(b.tileX(), b.tileY());
                }
            }
        }
        var item = MiningDemand.item(oreId);
        resource = item.localizedName;
        var report = new StringBuilder();
        baseline = 0;
        for (int p : fixed) {
            var b = Vars.world.build(anchorX(p), anchorY(p));
            connected[p] = network.served(b);
            baseline += network.allocated(b);
            report.append(anchorX(p)).append(',').append(anchorY(p)).append(" served=").append(connected[p])
                    .append(" allocated=").append(network.allocated(b)).append(" ").append(network.diagnostic(b))
                    .append('\n');
        }
        diagnostics = report.toString();
        unitRate = 60f / drill.getDrillTime(item);
        mod.planning.layout.ItemRoutes.capture(this, team, network, item);
        mod.planning.QueueTiles.reserve(this);
        network.captureHandoffs(this, item);
    }

    private boolean canMine(int p, Drill drill) {
        boolean found = false;
        for (int cell : cells) {
            int t = p + cell;
            Tile tile = Vars.world.tile(x(t), y(t));
            if (tile == null || tile.build != null)
                return false;
            if (drill.canMine(tile)) {
                if (ore[t] && drill.getDrop(tile) == MiningDemand.item(oreId))
                    found = true;
                else if (tile.drop() != mindustry.content.Items.sand)
                    return false;
            }
        }
        return found;
    }
}
