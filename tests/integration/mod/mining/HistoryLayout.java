/*
 * Construct minimal mining layouts for the history tests.
 *
 * Referenced by PlanHistoryTest.
 * Uses OreVein and BuildPlan.
 */
package mod.mining;

import mod.planning.*;
import java.util.List;

public final class HistoryLayout {
    public static MiningLayout at(int i) {
        var layout = new MiningLayout();
        layout.vein = new OreVein();
        layout.vein.original = "deposit";
        layout.input = new mod.planning.layout.LayoutGrid(0, 0, 40, 40, 1, 0);
        layout.plan = new BuildPlan(List.of(new PlanStep(mindustry.content.Blocks.conveyor, 2 + i % 30, 2 + i / 30)));
        return layout;
    }
}
