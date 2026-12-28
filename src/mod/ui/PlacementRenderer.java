/*
 * Draw planned buildings, transport and gesture feedback in world space.
 *
 * Referenced by BranchControls, EditGesture, GameGUI.
 * Uses DepthustryView, OverlaySettings, HeatmapGenerator, PlanStep.
 */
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
import mod.compat.DepthustryView;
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

    void focus(mod.planning.layout.ProductionGraph.Link link, boolean over) {
        if (over)
            rates.focus = link;
        else if (rates.focus == link)
            rates.focus = null;
    }

    mod.planning.layout.ProductionGraph.Link outputAt(int x, int y) {
        return rates.outputAt(arc.math.geom.Point2.pack(x, y));
    }

    void mapFocus(mod.planning.layout.ProductionGraph.Link exit) {
        rates.mapFocus = exit;
    }

    boolean highlighted(mod.planning.layout.ProductionGraph.Link e) {
        return rates.highlighted(e);
    }

    java.util.Set<Integer> pinnedExits() {
        if (rates.pinned.isEmpty())
            return java.util.Collections.emptySet();
        var ids = new java.util.LinkedHashSet<Integer>();
        for (var e : rates.pinned)
            ids.add(arc.math.geom.Point2.pack(e.x, e.y));
        return java.util.Collections.unmodifiableSet(ids);
    }

    void pin(mod.planning.layout.ProductionGraph.Link e) {
        boolean selected = rates.pinned.remove(e);
        if (!arc.Core.input.shift())
            rates.pinned.clear();
        if (!selected)
            rates.pinned.add(e);
    }

    private final arc.struct.IntIntMap faces = new arc.struct.IntIntMap();

    private void connect(int x, int y, int dir) {
        int k = arc.math.geom.Point2.pack(x, y);
        faces.put(k, faces.get(k, 0) | (1 << dir));
    }

    void requestPreview() {
        planRequested = true;
        if (!visible())
            toggle();
    }

    final PlanProgress progress = new PlanProgress();

    final ReusedPath reused = new ReusedPath();
    private final arc.struct.IntSet junctions = new arc.struct.IntSet();
    boolean drillsOnly, collectionOnly;
    private static final Color collector = Color.valueOf("32cd9c");
    private final arc.struct.IntSet local = new arc.struct.IntSet(), exits = new arc.struct.IntSet();
    private final DepthustryView view = new DepthustryView();
    private boolean pendingLabels, localLabels;
    private final Runnable screenLabels = () -> drawLabels();

    private void drawLabels() {
        rates.draw(localLabels, true);
    }

    private final FlowLabels rates = new FlowLabels();
    private mod.planning.layout.FlowEstimate job;
    private Object lastFlow;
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
        Events.run(EventType.Trigger.uiDrawBegin, () -> {
            if (pendingLabels) {
                pendingLabels = false;
                view.drawScreen(screenLabels);
            }
        });
    }

    private static final Color editColor = Color.valueOf("9275ff");
    private final java.util.Set<Integer> highlightedRun = new java.util.HashSet<>();
    private mod.mining.ConveyorEdit highlightedEdit;
    private final java.util.Set<Integer> previewTiles = new java.util.HashSet<>();
    private java.util.List<int[]> drawnPath;
    mod.mining.ConveyorEdit gesture, hoverEdit;
    mod.planning.Delivery hover;
    boolean legal;

    mod.mining.ConveyorEdit displayed;

    private void render() {
        pendingLabels = false;
        view.begin();
        if (mod.TileDetection.pvp())
            return;
        if (hover != null && !Vars.state.isMenu()) {
            float s = Vars.tilesize, z = Draw.z();
            float x = (hover.left + (hover.size - 1) * .5f) * s, y = (hover.bottom + (hover.size - 1) * .5f) * s;
            Draw.z(view.layer(Layer.overlayUI));
            Draw.color(legal ? footprint : Color.scarlet);
            Draw.alpha(.18f);
            Fill.square(x, y, hover.size * s / 2);
            Draw.alpha(1f);
            Lines.stroke(OverlaySettings.stroke(.075f * s));
            Lines.square(x, y, hover.size * s / 2);
            if (hover.rotation >= 0) {
                Draw.color(legal ? path : Color.scarlet);
                arrow(hover.x, hover.y, hover.tx(), hover.ty(), s);
            }
            Draw.reset();
            Draw.z(z);
        }
        boolean diagnostic = debug.active();
        BuildPlan plan = diagnostic ? debug.preview : HeatmapGenerator.activePlan();
        if (!planRequested || !visible() || Vars.state.isMenu() || plan == null)
            return;
        long version = HeatmapGenerator.changeVersion();
        var current = HeatmapGenerator.layout;
        if (!diagnostic && shown != plan) {
            if (job != null && job != current.evaluation)
                job.cancel();
            current.evaluateFlow();
            job = current.evaluation;
        }
        var flow = current.evaluation == null ? null : current.evaluation.displayed;
        if (shown != plan || checkedVersion != version || lastFlow != flow) {
            lastFlow = flow;
            progress.fits(plan);
            if (diagnostic) {
                reused.update(plan, progress);
            }
            local.clear();
            exits.clear();
            if (!diagnostic && HeatmapGenerator.layout.editable()) {
                var graph = HeatmapGenerator.layout.graph();
                for (var a : graph.collection)
                    local.add(arc.math.geom.Point2.pack(a.x, a.y));
                for (var o : graph.outputs)
                    if (o.exit.kind >= 0)
                        exits.add(arc.math.geom.Point2.pack(o.exit.x, o.exit.y));
            }
            faces.clear();
            for (var st : plan.steps)
                if (st.output != null && !st.output.span) {
                    int dir = st.outputDirection();
                    if (dir >= 0) {
                        connect(st.x, st.y, dir);
                        connect(st.output.x, st.output.y, (dir + 2) % 4);
                    }
                }
            var layout = HeatmapGenerator.layout;
            if (!diagnostic)
                for (var fork : layout.forks.entrySet())
                    for (int side : fork.getValue()) {
                        int x = arc.math.geom.Point2.x(fork.getKey()), y = arc.math.geom.Point2.y(fork.getKey());
                        int u = arc.math.geom.Point2.x(side), v = arc.math.geom.Point2.y(side);
                        int dir = mindustry.world.Tile.relativeTo(x, y, u, v);
                        connect(x, y, dir);
                        connect(u, v, (dir + 2) % 4);
                    }
            junctions.clear();
            for (PlanStep step : plan.steps)
                if (step.block == mindustry.content.Blocks.junction)
                    junctions.add(arc.math.geom.Point2.pack(step.x, step.y));
            rates.prepare(plan, progress, diagnostic ? null : HeatmapGenerator.layout);
            shown = plan;
            checkedVersion = version;
        }
        if (!diagnostic && current.deliveryOnly) {
            float old = Draw.z();
            Draw.z(view.layer(Layer.overlayUI));
            for (var output : current.graph().outputs) {
                var e = output.exit;
                if (e.kind < 0 || current.connected(e))
                    continue;
                Draw.color(rates.highlighted(e) ? Color.gold : Color.lightGray);
                Lines.stroke(OverlaySettings.stroke(.07f * Vars.tilesize));
                Lines.square(e.x * Vars.tilesize, e.y * Vars.tilesize, .43f * Vars.tilesize, 45);
            }
            Draw.reset();
            Draw.z(old);
        }
        var highlight = diagnostic || drillsOnly ? null
                : gesture == null ? hoverEdit : gesture.target() == null || gesture.unchanged() ? gesture : null;
        if (highlight != highlightedEdit) {
            highlightedEdit = highlight;
            highlightedRun.clear();
            if (highlight != null && !highlight.endpoint && !highlight.output())
                for (var link : highlight == hoverEdit || highlight.target() == null ? highlight.highlight()
                        : highlight.segment())
                    highlightedRun.add(arc.math.geom.Point2.pack(link.x, link.y));
        }
        int style = OverlaySettings.style();
        var preview = gesture == null ? null : gesture.path();
        if (drawnPath != preview) {
            drawnPath = preview;
            previewTiles.clear();
            if (preview != null)
                for (int[] link : preview)
                    previewTiles.add(arc.math.geom.Point2.pack(link[0], link[1]));
        }
        float oldZ = Draw.z();
        try {
            Draw.z(view.layer(Layer.groundUnit - 1f));
            Draw.reset();
            float s = Vars.tilesize;
            if (diagnostic)
                for (int[] edge : reused.edges) {
                    boolean exit = edge[4] == 1;
                    Lines.stroke(OverlaySettings.stroke(s * (exit ? .065f : .044f)));
                    Draw.color(Color.violet, exit ? .85f : .6f);
                    arrow(edge[0], edge[1], edge[2], edge[3], s);
                }
            Lines.stroke(OverlaySettings.stroke(s * .065f));
            for (int i = 0; i < plan.steps.size(); i++) {
                State state = progress.state(i);
                if (state == State.DONE || state == State.QUEUED)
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
                int key = arc.math.geom.Point2.pack(step.x, step.y);
                boolean pickup = local.contains(key);
                float alpha = !diagnostic && (drillsOnly || collectionOnly && !pickup) ? .13f : .92f;
                if (gesture != null && !gesture.path().isEmpty() && gesture.replaced(step.x, step.y)) {
                    // Ghost only vacated cells, never an old elbow under its replacement.
                    if (gesture.sliding() && previewTiles.contains(key))
                        continue;
                    alpha = .20f;
                }
                if (exits.contains(key)) {
                    boolean available = HeatmapGenerator.layout.reserved.contains(key);
                    Draw.color(rates.selected(key) ? Color.gold : available ? Color.lightGray : footprint, alpha);
                    Lines.square(x, y, s * (collectionOnly ? .55f : .37f), 45);
                }
                Draw.color(conflict ? Color.scarlet
                        : output.span ? spanColor
                                : highlightedRun.contains(key) ? editColor
                                        : !diagnostic && rates.selected(key) ? Color.gold : pickup ? collector : path,
                        alpha);
                if (style == 0 || output.span || step.block == mindustry.content.Blocks.junction)
                    arrow(step.x, step.y, output.x, output.y, s);
                else {
                    int dir = step.outputDirection();
                    int mask = faces.get(key, 0);
                    if (dir >= 0)
                        OverlaySettings.channel(style, x, y, s, mask, dir, Draw.getColor().cpy(), alpha,
                                style != 3 || (mask != 5 && mask != 10) || (step.x + step.y) % 5 == 0);
                    Lines.stroke(OverlaySettings.stroke(s * .065f));
                }
                if (step.block == mindustry.content.Blocks.junction) {
                    Draw.color(conflict ? Color.scarlet : Color.orange, alpha);
                    Lines.square(x, y, s * .50f);
                    Lines.stroke(OverlaySettings.stroke(s * .085f));
                    Lines.line(x - s * .32f, y, x + s * .32f, y);
                    Lines.line(x, y - s * .32f, x, y + s * .32f);
                    Lines.stroke(OverlaySettings.stroke(s * .065f));
                    continue;
                }
                if (!diagnostic && current.devices.containsKey(key)) {
                    Draw.color(rates.selected(key) ? Color.gold : pickup ? collector : path, alpha);
                    Lines.stroke(OverlaySettings.stroke(s * (style == 3 ? .045f : .075f)));
                    if (style == 2) {
                        Draw.alpha(.06f * alpha);
                        Fill.square(x, y, .37f * s);
                        Draw.alpha(alpha);
                    }
                    if (style == 1 || style == 2)
                        Lines.square(x, y, .36f * s);
                    if (step.block == mindustry.content.Blocks.router)
                        Lines.circle(x, y, .23f * s);
                    else if (step.block instanceof mindustry.world.blocks.distribution.Sorter sorter) {
                        Lines.square(x, y, .23f * s, 45);
                        if (sorter.invert)
                            Fill.circle(x, y, .09f * s);
                    } else
                        Lines.square(x, y, .21f * s, step.block == mindustry.content.Blocks.overflowGate ? 0 : 45);
                }
                if (output.terminal && !conflict)
                    Draw.color(outlet, alpha);
                if (output.span || output.terminal || step.block == mindustry.content.Blocks.itemBridge)
                    Lines.square(x, y, s * .32f);
            }
            if (gesture == null && hoverEdit != null && !diagnostic && !drillsOnly) {
                Draw.color(Color.gold);
                Lines.stroke(OverlaySettings.stroke(.055f * s));
                var e = hoverEdit.origin;
                if (hoverEdit.output() || hoverEdit.endpoint)
                    Lines.square(e.x * s, e.y * s, .42f * s, 45);

                Draw.reset();
            }
            displayed = gesture;
            if (gesture != null && gesture.target() != null && !gesture.unchanged()) {
                Draw.z(view.layer(Layer.overlayUI));
                Draw.color(
                        gesture.path().isEmpty() ? Color.scarlet : gesture.changesManual() ? Color.orange : editColor);
                Lines.stroke(OverlaySettings.stroke(.085f * s));
                if (!gesture.path().isEmpty())
                    previewRun(gesture.offset(), style, s);
                previewRun(gesture.path(), style, s);
                var dest = gesture.target();
                if (!gesture.sliding() || gesture.path().isEmpty()) {
                    Lines.square(dest.x * s, dest.y * s, .46f * s);
                    Lines.square(gesture.grab().x * s, gesture.grab().y * s, .46f * s, 45);
                } else {
                    float gx = gesture.grab().x * s, gy = gesture.grab().y * s;
                    Lines.stroke(OverlaySettings.stroke(.11f * s));
                    Draw.color(Color.black, .65f);
                    Lines.square(gx, gy, .34f * s, 45);
                    Lines.stroke(OverlaySettings.stroke(.06f * s));
                    Draw.color(editColor);
                    Lines.square(gx, gy, .34f * s, 45);
                }
            } else if (!drillsOnly && !diagnostic) {
                if (view.screenLabels()) {
                    localLabels = collectionOnly;
                    pendingLabels = true;
                } else
                    rates.draw(collectionOnly, false);
            }
        } finally {
            Draw.reset();
            Draw.z(oldZ);
        }
    }

    private void previewRun(java.util.List<int[]> run, int style, float s) {
        var tint = gesture.changesManual() ? Color.orange : editColor;
        int inlet = -1;
        for (var a : run) {
            int dir = mindustry.world.Tile.relativeTo(a[0], a[1], a[2], a[3]);
            if (gesture.retained(a)) {
                inlet = (dir + 2) % 4;
                continue;
            }
            if (a[5] == 2) {
                float x = a[0] * s, y = a[1] * s;
                Lines.square(x, y, .43f * s);
                Lines.line(x - .32f * s, y, x + .32f * s, y);
                Lines.line(x, y - .32f * s, x, y + .32f * s);
                inlet = (dir + 2) % 4;
            } else if (style == 0 || dir < 0)
                arrow(a[0], a[1], a[2], a[3], s);
            else {
                int mask = (1 << dir) | (inlet < 0 ? 0 : 1 << inlet);
                OverlaySettings.channel(style, a[0] * s, a[1] * s, s, mask, dir, tint, .95f, true);
                Draw.color(tint);
                inlet = (dir + 2) % 4;
            }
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
