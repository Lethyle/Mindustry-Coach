/*
 * Check the progress of proposed construction against the live world.
 *
 * Referenced by MiningPlanner, PlacementRenderer, HeatmapGenerator.
 * Uses BuildPlan, PlanStep.
 */
package mod.planning;

import mindustry.Vars;
import mindustry.game.Team;
import mod.planning.PlanStep.State;

/** Game-thread evaluator. Keep a separate instance for each consumer. */
public final class PlanProgress {
    private State[] states = new State[0];
    private BuildPlan current;
    public int finished, conflicts;

    public State state(int index) {
        return states[index];
    }

    public static boolean complete(BuildPlan plan) {
        if (plan == null || plan.steps.isEmpty())
            return false;
        Team team = Vars.player.team();
        for (var step : plan.steps)
            if (step.check(team) != State.DONE)
                return false;
        return true;
    }

    public boolean fits(BuildPlan plan) {
        if (current != plan) {
            current = plan;
            states = new State[plan.steps.size()];
        }
        Team team = Vars.player.team();
        finished = conflicts = 0;
        for (int i = 0; i < states.length; i++) {
            State state = plan.steps.get(i).check(team);
            states[i] = state;
            if (state == State.DONE)
                finished++;
            if (state == State.CONFLICT)
                conflicts++;
        }
        return conflicts == 0 && plan.validContext.getAsBoolean();
    }
}
