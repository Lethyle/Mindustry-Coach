/*
 * Draw planned buildings, transport and gesture feedback in world space.
 *
 * Referenced by BranchControls, EditGesture, GameGUI.
 * Uses DepthustryView, OverlaySettings, HeatmapGenerator, PlanStep.
 */
package mod.ui;

import static mod.ui.OverlayDrawing.*;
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
    private final OverlayGeometry geometry = new OverlayGeometry();
    private final OverlayCamera camera = new OverlayCamera();
    private static final Color footprint = Color.valueOf("eeb844");
    private static final Color path = Color.valueOf("00d4ff");
    private static final Color spanColor = Color.valueOf("c667cb");
    private static final Color outlet = Color.valueOf("39bd79");

    private boolean showSuggestions = true;
    private boolean planRequested;
    private mindustry.gen.Unit nativePreview;

    void handOff() {
        // Finishing the native queue must not reopen the previous recommendation.
        planRequested = false;
        nativePreview = Vars.player.unit();
    }

    void checkCompletion(BuildPlan plan) {
        if (planRequested && !debug.active() && PlanProgress.complete(plan))
            planRequested = false;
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

    private mod.mining.MiningLayout orePreview;
    private mindustry.world.Block inspectBlock;
    private final java.util.Set<Integer> inspected = new java.util.HashSet<>();

    void inspect(Object selection) {
        orePreview = selection instanceof mod.mining.MiningLayout m ? m : null;
        inspectBlock = selection instanceof mindustry.world.Block b ? b : null;
        inspected.clear();
        if (selection instanceof java.util.Collection<?> links)
            for (var link : links)
                if (link instanceof mod.planning.layout.ProductionGraph.Link e)
                    inspected.add(arc.math.geom.Point2.pack(e.x, e.y));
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

    mod.planning.layout.ProductionGraph.Link owner(mod.planning.layout.ProductionGraph.Link e) {
        return rates.owner(e);
    }

    boolean highlighted(mod.planning.layout.ProductionGraph.Link e) {
        return rates.highlighted(e) || rates.highlighted(owner(e));
    }

    java.util.Set<Integer> pinnedExits() {
        if (rates.pinned.isEmpty())
            return java.util.Collections.emptySet();
        var ids = new java.util.LinkedHashSet<Integer>();
        for (var e : rates.pinned)
            ids.add(arc.math.geom.Point2.pack(owner(e).x, owner(e).y));
        return java.util.Collections.unmodifiableSet(ids);
    }

    void pin(mod.planning.layout.ProductionGraph.Link e) {
        boolean selected = rates.pinned.remove(e);
        if (!arc.Core.input.shift())
            rates.pinned.clear();
        if (!selected)
            rates.pinned.add(e);
    }

    private final BranchRenderer symbols = new BranchRenderer();

    void requestPreview() {
        planRequested = true;
        if (!visible())
            toggle();
    }

    final PlanProgress progress = new PlanProgress();

    final ReusedPath reused = new ReusedPath();
    boolean drillsOnly, collectionOnly;
    private static final Color collector = Color.valueOf("32cd9c");
    private final DepthustryView view = new DepthustryView();
    private boolean pendingLabels, localLabels;
    private final Runnable screenLabels = () -> drawLabels();

    private void drawLabels() {
        rates.draw(localLabels, true, 0, 0, 1);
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
    mod.mining.ConveyorEdit gesture, hoverEdit;
    mod.planning.Delivery hover;
    boolean legal;

    mod.mining.ConveyorEdit displayed;

    private void render() {
        pendingLabels = false;
        view.begin();
        if (mod.TileDetection.pvp())
            return;
        drawPlacement();
        boolean diagnostic = debug.active();
        BuildPlan plan = diagnostic ? debug.preview : HeatmapGenerator.activePlan();
        if (!planRequested || !visible() || Vars.state.isMenu() || plan == null)
            return;
        var anchor = plan.steps.isEmpty() ? null : plan.steps.get(0);
        camera.align(anchor == null ? 0 : anchor.x * Vars.tilesize, anchor == null ? 0 : anchor.y * Vars.tilesize);
        var current = HeatmapGenerator.layout;
        refresh(plan, diagnostic, current);
        drawDisconnected(diagnostic, current);
        var highlight = diagnostic
                || drillsOnly
                        ? null
                        : gesture == null ? hoverEdit
                                : gesture.target() == null && gesture.branch && hoverEdit != null
                                        && hoverEdit.origin == gesture.origin
                                                ? hoverEdit
                                                : gesture.target() == null || gesture.unchanged()
                                                        || gesture.sliding() && !gesture.path().isEmpty() ? gesture
                                                                : null;
        geometry.preview(plan, current, gesture, highlight);
        int style = OverlaySettings.style();
        float oldZ = Draw.z();
        try {
            Draw.z(view.layer(Layer.groundUnit - 1f));
            Draw.reset();
            float s = Vars.tilesize * camera.zoomRatio;
            if (diagnostic)
                for (int[] edge : reused.edges) {
                    boolean exit = edge[4] == 1;
                    Lines.stroke(OverlayDrawing.stroke(s * (exit ? .065f : .044f)));
                    Draw.color(Color.violet, exit ? .85f : .6f);
                    arrow(edge[0], edge[1], edge[2], edge[3], s);
                }
            drawSteps(plan, diagnostic, current, style, s);
            drawSelection(diagnostic, current, s);
            drawGesture(diagnostic, current, style, s);
        } finally {
            Draw.reset();
            Draw.z(oldZ);
        }
    }

    private Color previewColor() {
        if (gesture.endpoint || gesture.branch)
            return Color.gold;
        return gesture.changesManual() ? Color.orange : editColor;
    }

    private void previewRun(java.util.List<int[]> run, int style, float s) {
        var tint = previewColor();
        for (int layer = 0; layer < 2; layer++)
            for (var a : run) {
                if ((a[5] == 1 || a[5] == 3) != (layer == 1))
                    continue;
                int dir = direction(a[0], a[1], a[2], a[3]);
                if (gesture.retained(a))
                    continue;
                if (a[5] == 1 || a[5] == 3) {
                    int key = arc.math.geom.Point2.pack(a[0], a[1]);
                    if (style != OverlaySettings.LEGACY)
                        OverlayDrawing.channel(style, a[0] * s + camera.offsetX, a[1] * s + camera.offsetY, s,
                                geometry.previewFaces.get(key, 0), dir, tint, .95f, false);
                    Draw.color(tint);
                    symbols.bridge(a[0] * s + camera.offsetX, a[1] * s + camera.offsetY, s,
                            a[5] == 1 ? dir : geometry.previewBridges.get(key, geometry.bridgeInputs.get(key, dir)),
                            style, a[5] == 1 ? Math.abs(a[2] - a[0]) + Math.abs(a[3] - a[1]) : 0);
                } else if (a[5] == 2) {
                    float x = a[0] * s + camera.offsetX, y = a[1] * s + camera.offsetY;
                    if (style == OverlaySettings.LEGACY)
                        arrow(a[0], a[1], a[2], a[3], s);
                    OverlayDrawing.junction(style, x, y, s,
                            geometry.previewFaces.get(arc.math.geom.Point2.pack(a[0], a[1]), 0), tint, Color.orange,
                            .95f);
                } else if (style == OverlaySettings.LEGACY || dir < 0)
                    arrow(a[0], a[1], a[2], a[3], s);
                else {
                    int mask = geometry.previewFaces.get(arc.math.geom.Point2.pack(a[0], a[1]), 1 << dir);
                    if (a[4] == 1 && (gesture.endpoint || gesture.branch))
                        mask &= ~(1 << dir);
                    OverlayDrawing.channel(style, a[0] * s + camera.offsetX, a[1] * s + camera.offsetY, s, mask, dir,
                            tint, .95f,
                            !(gesture.movingDevice() && gesture.target().x == a[0] && gesture.target().y == a[1]));
                    Draw.color(tint);
                }
                if (a[4] == 1 && (gesture.endpoint || gesture.branch))
                    PlannerSprite.destination.draw(a[0] * s + camera.offsetX, a[1] * s + camera.offsetY, s, 0);
            }
    }

    private float port(mod.mining.MiningLayout layout, int x, int y, int side, float fallback) {
        int key = arc.math.geom.Point2.pack(x, y);
        int device = key;
        if (gesture != null && gesture.movingDevice() && !gesture.path().isEmpty()) {
            if (gesture.target().x == x && gesture.target().y == y)
                device = arc.math.geom.Point2.pack(gesture.origin.x, gesture.origin.y);
            else if (gesture.origin.x == x && gesture.origin.y == y)
                return fallback;
        }
        var block = layout.devices.get(device);
        int dir = geometry.inputs.get(key, 0);
        int relative = (side - dir) & 3;
        return block == null ? fallback : BranchRenderer.port(block, relative) * OverlayDrawing.symbolScale;
    }

    private float junctionPort(int x, int y) {
        int p = arc.math.geom.Point2.pack(x, y);
        return (geometry.previewTiles.contains(p) ? geometry.previewJunctions : geometry.junctions).contains(p) ? .29f
                : 0f;
    }

    private void arrow(int x, int y, int tx, int ty, float s) {

        float start = junctionPort(x, y);
        float end = junctionPort(tx, ty);
        var layout = HeatmapGenerator.layout;
        if (layout != null && !debug.active()) {
            int side = direction(x, y, tx, ty);
            start = port(layout, x, y, side, start);
            end = port(layout, tx, ty, (side + 2) & 3, end);
        }
        legacyArrow(x, y, tx, ty, s, camera.offsetX, camera.offsetY, start, end);
    }

    private void drawPlacement() {
        if (hover != null && !Vars.state.isMenu()) {
            float s = Vars.tilesize, z = Draw.z();
            float x = (hover.left + (hover.size - 1) * .5f) * s, y = (hover.bottom + (hover.size - 1) * .5f) * s;
            camera.align(x, y);
            s *= camera.zoomRatio;
            x = x * camera.zoomRatio + camera.offsetX;
            y = y * camera.zoomRatio + camera.offsetY;
            Draw.z(view.layer(Layer.overlayUI));
            Draw.color(legal ? footprint : Color.scarlet);
            Draw.alpha(.18f);
            Fill.square(x, y, hover.size * s / 2);
            Draw.alpha(1f);
            Lines.stroke(OverlayDrawing.stroke(.075f * s));
            OverlayDrawing.square(x, y, hover.size * s / 2, s);
            if (hover.rotation >= 0) {
                Draw.color(legal ? path : Color.scarlet);
                arrow(hover.x, hover.y, hover.tx(), hover.ty(), s);
            }
            Draw.reset();
            Draw.z(z);
        }
    }

    private void refresh(BuildPlan plan, boolean diagnostic, mod.mining.MiningLayout current) {
        long version = HeatmapGenerator.changeVersion();
        if (!diagnostic && (shown != plan || checkedVersion != version && current.handEdited)) {
            if (job != null && job != current.evaluation)
                job.cancel();
            current.evaluateFlow();
            job = current.evaluation;
        }
        if (!diagnostic && current.plan != null && current.input != null)
            current.forecast.refresh(current);
        var flow = current.evaluation == null ? null : current.evaluation.displayed;
        if (shown != plan || checkedVersion != version || lastFlow != flow) {
            lastFlow = flow;
            progress.fits(plan);
            if (diagnostic) {
                reused.update(plan, progress);
            }
            geometry.rebuild(plan, diagnostic);
            rates.prepare(plan, progress, diagnostic ? null : HeatmapGenerator.layout);
            shown = plan;
            checkedVersion = version;
        }
    }

    private void drawDisconnected(boolean diagnostic, mod.mining.MiningLayout current) {
        if (!diagnostic && current.deliveryOnly) {
            float old = Draw.z();
            Draw.z(view.layer(Layer.overlayUI));
            for (var output : current.graph().outputs) {
                var e = output.exit;
                if (e.kind < 0 || current.connected(e))
                    continue;
                Draw.color(rates.highlighted(e) ? Color.gold : Color.lightGray);
                Lines.stroke(OverlayDrawing.stroke(.07f * Vars.tilesize));
                PlannerSprite.output.draw(e.x * Vars.tilesize * camera.zoomRatio + camera.offsetX,
                        e.y * Vars.tilesize * camera.zoomRatio + camera.offsetY, Vars.tilesize * camera.zoomRatio, 0);
            }
            Draw.reset();
            Draw.z(old);
        }
    }

    private void drawSteps(BuildPlan plan, boolean diagnostic, mod.mining.MiningLayout current, int style, float s) {
        Lines.stroke(OverlayDrawing.stroke(s * .065f));
        // Draw elevated links after surface belts regardless of construction order.
        for (int layer = 0; layer < 2; layer++) {
            for (int i = 0; i < plan.steps.size(); i++) {
                if ((plan.steps.get(i).block == mindustry.content.Blocks.itemBridge) != (layer == 1))
                    continue;
                State state = progress.state(i);
                if (state == State.DONE || state == State.QUEUED)
                    continue;
                PlanStep step = plan.steps.get(i);
                float x = step.x * s + step.block.offset * camera.zoomRatio + camera.offsetX,
                        y = step.y * s + step.block.offset * camera.zoomRatio + camera.offsetY;
                boolean conflict = state == State.CONFLICT;
                PlanStep.Output output = step.output;
                if (output == null || step.block.size > 1) {
                    Color tint = conflict ? Color.scarlet : step.block == inspectBlock ? Color.gold : footprint;
                    float radius = s * step.block.size * .47f;
                    Draw.color(tint, .12f);
                    Fill.square(x, y, radius);
                    if (step.block == inspectBlock) {
                        Draw.alpha(.4f);
                        Fill.square(x, y, radius);
                    }
                    Draw.color(tint, .87f);
                    OverlayDrawing.square(x, y, radius, s);
                }
                if (output == null)
                    continue;
                int key = arc.math.geom.Point2.pack(step.x, step.y);
                boolean pickup = geometry.local.contains(key);
                boolean selected = rates.selected(key) || inspected.contains(key) || step.block == inspectBlock;
                float alpha = !diagnostic && (drillsOnly || collectionOnly && !pickup) ? .13f : .92f;
                if (gesture != null && !gesture.path().isEmpty() && gesture.replaced(step.x, step.y)) {
                    // Ghost only vacated cells, never an old elbow under its replacement.
                    if (geometry.previewTiles.contains(key))
                        continue;
                    alpha = .20f;
                }
                if (geometry.exits.contains(key)) {
                    boolean available = HeatmapGenerator.layout.reserved.contains(key);
                    Draw.color(selected ? Color.gold : available ? Color.lightGray : outlet, alpha);
                    (collectionOnly ? PlannerSprite.largeCollection : PlannerSprite.collection).draw(x, y,
                            collectionOnly ? 1.5f * s : s, 0);
                }
                boolean live = gesture != null && !gesture.path().isEmpty() && !gesture.replaced(step.x, step.y);
                int originalMask = geometry.faces.get(key, 0);
                int mask = live ? geometry.previewFaces.get(key, 0) : originalMask;
                boolean turned = live && gesture.sliding() && mask != originalMask && !output.terminal
                        && step.block == current.input.belt && Integer.bitCount(mask) == 2 && mask != 5 && mask != 10;
                Draw.color(conflict ? Color.scarlet
                        : turned ? previewColor()
                                : selected ? Color.gold
                                        : geometry.highlightedRun.contains(key) ? editColor : pickup ? collector : path,
                        alpha);
                boolean device = !diagnostic && current.devices.containsKey(key);
                boolean bridge = step.block == mindustry.content.Blocks.itemBridge;
                int dir = output.span ? direction(step.x, step.y, output.x, output.y) : step.outputDirection();
                boolean endpoint = output.terminal && !device && !bridge
                        && step.block != mindustry.content.Blocks.junction;
                if (endpoint && style == OverlaySettings.LEGACY && !conflict)
                    Draw.color(Color.gold, alpha);
                if (output.terminal && !device && !output.span)
                    dir = step.rotation;
                if (output.terminal)
                    mask &= ~(1 << dir);
                boolean junction = step.block == mindustry.content.Blocks.junction;
                if (style == OverlaySettings.LEGACY) {
                    if (device && current.forks.containsKey(key))
                        for (int side : current.forks.get(key))
                            arrow(step.x, step.y, arc.math.geom.Point2.x(side), arc.math.geom.Point2.y(side), s);
                    if (!output.span)
                        arrow(step.x, step.y, step.x + arc.math.geom.Geometry.d4x(dir),
                                step.y + arc.math.geom.Geometry.d4y(dir), s);
                } else if (dir >= 0 && !junction) {
                    OverlayDrawing.channel(style, x, y, s, mask, dir, Draw.getColor().cpy(), alpha,
                            !endpoint && !device && !bridge && (style != OverlaySettings.MINIMAL
                                    || (mask != 5 && mask != 10) || (step.x + step.y) % 5 == 0));
                    Lines.stroke(OverlayDrawing.stroke(s * .065f));
                }
                if (bridge) {
                    if (!conflict && !selected && !geometry.highlightedRun.contains(key))
                        Draw.color(spanColor, alpha);
                    symbols.bridge(x, y, s, output.span ? dir : geometry.bridgeInputs.get(key, dir), style,
                            output.span ? Math.abs(output.x - step.x) + Math.abs(output.y - step.y) : 0);
                }
                if (junction) {
                    OverlayDrawing.junction(style, x, y, s, mask, Draw.getColor().cpy(),
                            conflict ? Color.scarlet : selected ? Color.gold : Color.orange, alpha);
                    continue;
                }
                if (device)
                    symbols.device(step.block, step.config instanceof mindustry.type.Item item ? item : null, x, y, s,
                            geometry.inputs.get(key, dir), style);
                if (endpoint) {
                    Draw.color(conflict ? Color.scarlet : Color.gold, alpha);
                    if (style != OverlaySettings.LEGACY)
                        PlannerSprite.arrow.draw(x, y, s, dir, style);
                    PlannerSprite.destination.draw(x, y, s, 0);
                }
            }
        }
    }

    private void drawSelection(boolean diagnostic, mod.mining.MiningLayout current, float s) {
        if (orePreview == current && !diagnostic && current.input != null && current.drill != null) {
            var grid = current.input;
            int offset = current.drill.sizeOffset;
            Lines.stroke(OverlayDrawing.stroke(.055f * s));
            for (int p = 0; p < grid.target.length; p++) {
                if (!grid.target[p])
                    continue;
                int x = grid.x(p), y = grid.y(p);
                boolean covered = false;
                for (var drill : current.drills) {
                    int dx = x - drill[0] - offset, dy = y - drill[1] - offset;
                    if (dx >= 0 && dy >= 0 && dx < current.drill.size && dy < current.drill.size) {
                        covered = true;
                        break;
                    }
                }
                Draw.color(covered ? collector : Color.orange);
                Lines.square(x * s + camera.offsetX, y * s + camera.offsetY, .35f * s);
            }
        }
        if (gesture == null && hoverEdit != null && !diagnostic && !drillsOnly) {
            Draw.color(Color.gold);
            Lines.stroke(OverlayDrawing.stroke(.055f * s));
            var e = hoverEdit.origin;
            if (hoverEdit.output() && !hoverEdit.endpoint)
                Lines.square(e.x * s + camera.offsetX, e.y * s + camera.offsetY, .42f * s, 45);

            Draw.reset();
        }
    }

    private void drawGesture(boolean diagnostic, mod.mining.MiningLayout current, int style, float s) {
        displayed = gesture;
        if (gesture != null && gesture.target() != null && !gesture.unchanged()) {
            Draw.z(view.layer(Layer.overlayUI));
            Draw.color(gesture.path().isEmpty() ? Color.scarlet : previewColor());
            Lines.stroke(OverlayDrawing.stroke(.085f * s));
            if (!gesture.path().isEmpty())
                previewRun(gesture.offset(), style, s);
            previewRun(gesture.path(), style, s);
            var dest = gesture.target();
            if (dest.inlet) {
                int dx = arc.math.geom.Geometry.d4x(dest.rotation), dy = arc.math.geom.Geometry.d4y(dest.rotation);
                float mx = (dest.x - dx * .5f) * s + camera.offsetX, my = (dest.y - dy * .5f) * s + camera.offsetY;
                Draw.color(gesture.joining() ? Color.gold : Color.scarlet);
                Lines.stroke(OverlayDrawing.stroke(.09f * s));
                Lines.line(mx - dy * .25f * s, my + dx * .25f * s, mx + dy * .25f * s, my - dx * .25f * s);
            }
            if (gesture.movingDevice() && !gesture.path().isEmpty()) {
                int origin = arc.math.geom.Point2.pack(gesture.origin.x, gesture.origin.y);
                int key = arc.math.geom.Point2.pack(dest.x, dest.y);
                var item = current.filters.getOrDefault(origin, mod.mining.MiningDemand.item(current.graph().resource));
                Draw.color(previewColor());
                if (style == OverlaySettings.LEGACY)
                    for (int side : gesture.previewOutlets())
                        arrow(dest.x, dest.y, arc.math.geom.Point2.x(side), arc.math.geom.Point2.y(side), s);
                symbols.device(current.devices.get(origin), item, dest.x * s + camera.offsetX,
                        dest.y * s + camera.offsetY, s, geometry.inputs.get(key, 0), style);
            } else if (!gesture.sliding() || gesture.path().isEmpty()) {
                if (gesture.path().isEmpty() || !(gesture.endpoint || gesture.branch))
                    Lines.square(dest.x * s + camera.offsetX, dest.y * s + camera.offsetY, .46f * s);
                if (!gesture.endpoint)
                    Lines.square(gesture.grab().x * s + camera.offsetX, gesture.grab().y * s + camera.offsetY, .46f * s,
                            45);
            } else {
                float gx = gesture.grab().x * s + camera.offsetX, gy = gesture.grab().y * s + camera.offsetY;
                Lines.stroke(OverlayDrawing.stroke(.11f * s));
                Draw.color(Color.black, .65f);
                Lines.square(gx, gy, .34f * s, 45);
                Lines.stroke(OverlayDrawing.stroke(.06f * s));
                Draw.color(editColor);
                Lines.square(gx, gy, .34f * s, 45);
            }
        } else if (!drillsOnly && !diagnostic) {
            if (view.screenLabels()) {
                localLabels = collectionOnly;
                pendingLabels = true;
            } else
                rates.draw(collectionOnly, false, camera.offsetX, camera.offsetY, camera.zoomRatio);
        }
    }
}
