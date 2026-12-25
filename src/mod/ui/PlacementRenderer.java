package mod.ui;

import arc.Events;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Lines;
import mindustry.Vars;
import mindustry.game.EventType;
import mindustry.graphics.Layer;
import mod.HeatmapGenerator;
import mod.planning.PlanProgress;
import mod.planning.PlanStep.State;
import mod.planning.BuildPlan;
import mod.planning.PlanStep;

/**
 * Draw the construction geometry below units and above buildings.
 */
final class PlacementRenderer {
    private static final Color footprint = Color.valueOf("eeb844");
    private static final Color path = Color.valueOf("20afc9");
    private static final Color spanColor = Color.valueOf("c667cb");
    private static final Color outlet = Color.valueOf("39bd79");

    private boolean showSuggestions = true;
    private boolean planRequested;
    private mindustry.gen.Unit nativePreview;

    void handOff() {
        nativePreview = Vars.player.unit();
    }

    boolean visible() {
        if (nativePreview != null) {
            if (Vars.player != null && Vars.player.unit() == nativePreview && nativePreview.plans().size > 0)
                return false;
            nativePreview = null;
        }
        return showSuggestions;
    }

    void toggle() {
        showSuggestions = !visible();
        nativePreview = null;
    }

    boolean planRequested() {
        return planRequested;
    }

    void requestPreview() {
        planRequested = true;
        if (!visible())
            toggle();
    }

    final PlanProgress progress = new PlanProgress();

    final ReusedPath reused = new ReusedPath();
    private final arc.struct.IntSet junctions = new arc.struct.IntSet();
    private BuildPlan shown;
    private long checkedVersion;

    final PlanDebug debug = new PlanDebug(this);

    PlacementRenderer() {
        Events.on(EventType.WorldLoadEvent.class, e -> {
            showSuggestions = true;
            planRequested = false;
            nativePreview = null;
            debug.reset();
        });
        Events.run(EventType.Trigger.drawOver, this::render);
    }

    mod.planning.Delivery hover;
    boolean legal;

    private void render() {
        if (hover != null && !Vars.state.isMenu()) {
            float s = Vars.tilesize, z = Draw.z();
            float x = (hover.left + (hover.size-1)*.5f)*s, y = (hover.bottom + (hover.size-1)*.5f)*s;
            Draw.z(Layer.overlayUI);
            Draw.color(legal ? footprint : Color.scarlet);
            Draw.alpha(.18f);
            Fill.square(x,y,hover.size*s/2);
            Draw.alpha(1f);
            Lines.stroke(.075f*s);
            Lines.square(x,y,hover.size*s/2);
            if (hover.rotation >= 0) {
                Draw.color(legal ? path : Color.scarlet);
                arrow(hover.x,hover.y,hover.tx(),hover.ty(),s);
            }
            Draw.reset();
            Draw.z(z);
            return;
        }
        boolean diagnostic = debug.active();
        BuildPlan plan = diagnostic ? debug.preview : HeatmapGenerator.activePlan();
        if (!planRequested || !visible() || Vars.state.isMenu() || plan == null || plan.steps.isEmpty())
            return;
        long version = HeatmapGenerator.changeVersion();
        if (shown != plan || checkedVersion != version) {
            progress.fits(plan);
            if (diagnostic) {
                reused.update(plan, progress);
            }
            junctions.clear();
            for (PlanStep step : plan.steps)
                if (step.block == mindustry.content.Blocks.junction)
                    junctions.add(arc.math.geom.Point2.pack(step.x, step.y));
            shown = plan;
            checkedVersion = version;
        }
        float oldZ = Draw.z();
        try {
            Draw.z(Layer.groundUnit - 1f);
            Draw.reset();
            float s = Vars.tilesize;
            if (diagnostic)
                for (int[] edge : reused.edges) {
                    boolean exit = edge[4] == 1;
                    Lines.stroke(s * (exit ? .065f : .044f));
                    Draw.color(Color.violet, exit ? .85f : .6f);
                    arrow(edge[0], edge[1], edge[2], edge[3], s);
                }
            Lines.stroke(s * .065f);
            for (int i = 0; i < plan.steps.size(); i++) {
                State state = progress.state(i);
                if (state == State.DONE)
                    continue;
                PlanStep step = plan.steps.get(i);
                float x = step.x * s + step.block.offset, y = step.y * s + step.block.offset;
                boolean conflict = state == State.CONFLICT;
                PlanStep.Output output = step.output;
                if (output == null || step.block.size > 1) {
                    Color tint = conflict ? Color.scarlet : footprint;
                    float radius = s * step.block.size * .47f;
                    Draw.color(tint, .12f);
                    Fill.square(x, y, radius);
                    Draw.color(tint, .87f);
                    Lines.square(x, y, radius);
                }
                if (output == null)
                    continue;
                Draw.color(conflict ? Color.scarlet : output.span ? spanColor : path, .92f);
                arrow(step.x, step.y, output.x, output.y, s);
                if (step.block == mindustry.content.Blocks.junction) {
                    Draw.color(conflict ? Color.scarlet : Color.orange);
                    Lines.square(x, y, s * .50f);
                    Lines.stroke(s * .085f);
                    Lines.line(x - s * .32f, y, x + s * .32f, y);
                    Lines.line(x, y - s * .32f, x, y + s * .32f);
                    Lines.stroke(s * .065f);
                    continue;
                }
                if (output.terminal && !conflict)
                    Draw.color(outlet);
                if (output.span || output.terminal || step.block == mindustry.content.Blocks.itemBridge)
                    Lines.square(x, y, s * .32f);
            }
        } finally {
            Draw.reset();
            Draw.z(oldZ);
        }
    }

    private void arrow(int x, int y, int tx, int ty, float s) {
        float ux = Integer.signum(tx - x), uy = Integer.signum(ty - y);
        float start = junctions.contains(arc.math.geom.Point2.pack(x, y)) ? .5f : 0f;
        float end = junctions.contains(arc.math.geom.Point2.pack(tx, ty)) ? .5f : 0f;
        float length = Math.abs(tx - x) + Math.abs(ty - y) - start - end;
        if (length <= 0)
            return;
        float sx = (x + ux * start) * s, sy = (y + uy * start) * s;
        Lines.line(sx, sy, (tx - ux * end) * s, (ty - uy * end) * s, false);
        float head = Math.min(.16f, length * .28f) * s;
        float ax = ux * head, ay = uy * head;
        float mx = sx + ux * length * .53f * s, my = sy + uy * length * .53f * s;
        Fill.tri(mx + ax, my + ay, mx - ax - ay, my - ay + ax, mx - ax + ay, my - ay - ax);
    }
}
