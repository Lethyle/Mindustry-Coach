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
    private static final Color path = Color.valueOf("00d4ff");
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
    private final arc.struct.IntIntMap inputs = new arc.struct.IntIntMap();
    private final arc.struct.IntIntMap bridgeInputs = new arc.struct.IntIntMap();
    private final arc.struct.IntIntMap previewBridges = new arc.struct.IntIntMap();
    private final arc.struct.IntIntMap faces = new arc.struct.IntIntMap();

    private final arc.struct.IntIntMap previewFaces = new arc.struct.IntIntMap();

    // Tile.relativeTo only handles adjacent tiles.
    private static int direction(int x, int y, int tx, int ty) {
        return mindustry.world.Tile.relativeTo(x, y, x + Integer.signum(tx - x), y + Integer.signum(ty - y));
    }

    private void connect(arc.struct.IntIntMap faces, int x, int y, int dir) {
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
    private final arc.struct.IntSet junctions = new arc.struct.IntSet(), previewJunctions = new arc.struct.IntSet();
    boolean drillsOnly, collectionOnly;
    private static final Color collector = Color.valueOf("32cd9c");
    private final arc.struct.IntSet local = new arc.struct.IntSet(), exits = new arc.struct.IntSet();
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
    private final java.util.Set<Integer> highlightedRun = new java.util.HashSet<>();
    private mod.mining.ConveyorEdit highlightedEdit;
    private Object highlightedPath;
    private final java.util.Set<Integer> previewTiles = new java.util.HashSet<>();
    private java.util.List<int[]> drawnPath;
    mod.mining.ConveyorEdit gesture, hoverEdit;
    mod.planning.Delivery hover;
    boolean legal;

    mod.mining.ConveyorEdit displayed;

    private float offsetX, offsetY, zoomRatio = 1f;
    private double stableScale;

    // Apply one translation to all submitted vertices
    private void align(float x, float y) {
        zoomRatio = 1f;
        offsetX = offsetY = 0;
        if (DepthustryView.terrainStrokes() || Vars.renderer.pixelate)
            return;
        float[] p = Draw.proj().val;
        // Ignore the tail of zoom interpolation below a quarter pixel at the viewport
        // edge.
        double scale = p[arc.math.Mat.M00] * arc.Core.graphics.getBackBufferWidth() * .5;
        if (scale <= 0)
            return;
        var camera = arc.Core.camera;
        double extent = Math.max(Math.abs(camera.position.x - x) + camera.width * .5,
                Math.abs(camera.position.y - y) + camera.height * .5);
        if (stableScale == 0 || Math.abs(scale - stableScale) * extent > .25)
            stableScale = scale;
        zoomRatio = (float) (stableScale / scale);
        offsetX = (1 - zoomRatio) * x
                + correction(x, p[arc.math.Mat.M00], p[arc.math.Mat.M02], arc.Core.graphics.getBackBufferWidth());
        offsetY = (1 - zoomRatio) * y
                + correction(y, p[arc.math.Mat.M11], p[arc.math.Mat.M12], arc.Core.graphics.getBackBufferHeight());
    }

    private static float correction(float anchor, float scale, float translation, int pixels) {
        if (scale == 0 || pixels == 0)
            return 0;
        double screen = ((double) anchor * scale + translation + 1) * pixels * .5;
        return (float) ((Math.round(screen) - screen) * 2 / (scale * pixels));
    }

    private void render() {
        pendingLabels = false;
        view.begin();
        if (mod.TileDetection.pvp())
            return;
        if (hover != null && !Vars.state.isMenu()) {
            float s = Vars.tilesize, z = Draw.z();
            float x = (hover.left + (hover.size - 1) * .5f) * s, y = (hover.bottom + (hover.size - 1) * .5f) * s;
            align(x, y);
            s *= zoomRatio;
            x = x * zoomRatio + offsetX;
            y = y * zoomRatio + offsetY;
            Draw.z(view.layer(Layer.overlayUI));
            Draw.color(legal ? footprint : Color.scarlet);
            Draw.alpha(.18f);
            Fill.square(x, y, hover.size * s / 2);
            Draw.alpha(1f);
            Lines.stroke(OverlaySettings.stroke(.075f * s));
            OverlaySettings.square(x, y, hover.size * s / 2, s);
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
        var anchor = plan.steps.isEmpty() ? null : plan.steps.get(0);
        align(anchor == null ? 0 : anchor.x * Vars.tilesize, anchor == null ? 0 : anchor.y * Vars.tilesize);
        long version = HeatmapGenerator.changeVersion();
        var current = HeatmapGenerator.layout;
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
            local.clear();
            exits.clear();
            if (!diagnostic && HeatmapGenerator.layout.editable()) {
                var graph = HeatmapGenerator.layout.graph();
                for (var a : graph.collection)
                    local.add(arc.math.geom.Point2.pack(a.x, a.y));
                for (var e : graph.collectionEnds())
                    if (e.kind >= 0)
                        exits.add(arc.math.geom.Point2.pack(e.x, e.y));
            }
            drawnPath = null;
            faces.clear();
            inputs.clear();
            bridgeInputs.clear();
            for (var st : plan.steps) {
                var out = st.output;
                if (out == null)
                    continue;
                int dest = arc.math.geom.Point2.pack(out.x, out.y);
                if (out.span) {
                    bridgeInputs.put(dest, direction(st.x, st.y, out.x, out.y));
                } else
                    inputs.put(dest, st.outputDirection());
            }
            for (var st : plan.steps)
                if (st.output != null && !st.output.span) {
                    int dir = st.outputDirection();
                    if (dir >= 0) {
                        connect(faces, st.x, st.y, dir);
                        connect(faces, st.output.x, st.output.y, (dir + 2) % 4);
                    }
                }
            var layout = HeatmapGenerator.layout;
            if (!diagnostic)
                for (var fork : layout.forks.entrySet())
                    for (int side : fork.getValue()) {
                        int x = arc.math.geom.Point2.x(fork.getKey()), y = arc.math.geom.Point2.y(fork.getKey());
                        int u = arc.math.geom.Point2.x(side), v = arc.math.geom.Point2.y(side);
                        int dir = direction(x, y, u, v);
                        inputs.put(side, dir);
                        connect(faces, x, y, dir);
                        connect(faces, u, v, (dir + 2) % 4);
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
                PlannerSprite.output.draw(e.x * Vars.tilesize * zoomRatio + offsetX,
                        e.y * Vars.tilesize * zoomRatio + offsetY, Vars.tilesize * zoomRatio, 0);
            }
            Draw.reset();
            Draw.z(old);
        }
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
        var activePath = highlight == null ? null : highlight.path();
        if (highlight != highlightedEdit || highlightedPath != activePath) {
            highlightedPath = activePath;
            highlightedEdit = highlight;
            highlightedRun.clear();
            if (highlight != null && !highlight.endpoint && !highlight.output())
                for (var link : highlight.highlight())
                    if (activePath.isEmpty() || !highlight.replaced(link.x, link.y))
                        highlightedRun.add(arc.math.geom.Point2.pack(link.x, link.y));
        }
        int style = OverlaySettings.style();
        var preview = gesture == null ? null : gesture.path();
        if (drawnPath != preview) {
            drawnPath = preview;
            previewTiles.clear();
            previewJunctions.clear();
            previewBridges.clear();
            if (preview != null && !preview.isEmpty()) {
                // Only vacated tiles use the original connection masks.
                previewFaces.clear();
                for (var step : plan.steps)
                    if (step.output != null && !step.output.span && !gesture.replaced(step.x, step.y))
                        previewEdge(step.x, step.y, step.output.x, step.output.y);
                for (var entry : current.forks.entrySet()) {
                    int x = arc.math.geom.Point2.x(entry.getKey()), y = arc.math.geom.Point2.y(entry.getKey());
                    boolean moved = gesture.movingDevice() && x == gesture.origin.x && y == gesture.origin.y;
                    for (int side : moved ? gesture.previewOutlets() : entry.getValue())
                        previewEdge(moved ? gesture.target().x : x, moved ? gesture.target().y : y,
                                arc.math.geom.Point2.x(side), arc.math.geom.Point2.y(side));
                }
                previewEdges(gesture.offset());
                previewEdges(preview);
            }
        }
        float oldZ = Draw.z();
        try {
            Draw.z(view.layer(Layer.groundUnit - 1f));
            Draw.reset();
            float s = Vars.tilesize * zoomRatio;
            if (diagnostic)
                for (int[] edge : reused.edges) {
                    boolean exit = edge[4] == 1;
                    Lines.stroke(OverlaySettings.stroke(s * (exit ? .065f : .044f)));
                    Draw.color(Color.violet, exit ? .85f : .6f);
                    arrow(edge[0], edge[1], edge[2], edge[3], s);
                }
            Lines.stroke(OverlaySettings.stroke(s * .065f));
            // Draw elevated links after surface belts regardless of construction order.
            for (int layer = 0; layer < 2; layer++) {
                for (int i = 0; i < plan.steps.size(); i++) {
                    if ((plan.steps.get(i).block == mindustry.content.Blocks.itemBridge) != (layer == 1))
                        continue;
                    State state = progress.state(i);
                    if (state == State.DONE || state == State.QUEUED)
                        continue;
                    PlanStep step = plan.steps.get(i);
                    float x = step.x * s + step.block.offset * zoomRatio + offsetX,
                            y = step.y * s + step.block.offset * zoomRatio + offsetY;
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
                        OverlaySettings.square(x, y, radius, s);
                    }
                    if (output == null)
                        continue;
                    int key = arc.math.geom.Point2.pack(step.x, step.y);
                    boolean pickup = local.contains(key);
                    boolean selected = rates.selected(key) || inspected.contains(key) || step.block == inspectBlock;
                    float alpha = !diagnostic && (drillsOnly || collectionOnly && !pickup) ? .13f : .92f;
                    if (gesture != null && !gesture.path().isEmpty() && gesture.replaced(step.x, step.y)) {
                        // Ghost only vacated cells, never an old elbow under its replacement.
                        if (previewTiles.contains(key))
                            continue;
                        alpha = .20f;
                    }
                    if (exits.contains(key)) {
                        boolean available = HeatmapGenerator.layout.reserved.contains(key);
                        Draw.color(selected ? Color.gold : available ? Color.lightGray : outlet, alpha);
                        (collectionOnly ? PlannerSprite.largeCollection : PlannerSprite.collection).draw(x, y,
                                collectionOnly ? 1.5f * s : s, 0);
                    }
                    boolean live = preview != null && !preview.isEmpty() && !gesture.replaced(step.x, step.y);
                    int originalMask = faces.get(key, 0);
                    int mask = live ? previewFaces.get(key, 0) : originalMask;
                    boolean turned = live && gesture.sliding() && mask != originalMask && !output.terminal
                            && step.block == current.input.belt && Integer.bitCount(mask) == 2 && mask != 5
                            && mask != 10;
                    Draw.color(conflict ? Color.scarlet
                            : turned ? previewColor()
                                    : selected ? Color.gold
                                            : highlightedRun.contains(key) ? editColor : pickup ? collector : path,
                            alpha);
                    boolean device = !diagnostic && current.devices.containsKey(key);
                    boolean bridge = step.block == mindustry.content.Blocks.itemBridge;
                    int dir = output.span ? direction(step.x, step.y, output.x, output.y) : step.outputDirection();
                    boolean endpoint = output.terminal && !device && !bridge
                            && step.block != mindustry.content.Blocks.junction;
                    if (endpoint && style == 0 && !conflict)
                        Draw.color(Color.gold, alpha);
                    if (output.terminal && !device && !output.span)
                        dir = step.rotation;
                    if (output.terminal)
                        mask &= ~(1 << dir);
                    boolean junction = step.block == mindustry.content.Blocks.junction;
                    if (style == 0) {
                        if (device && current.forks.containsKey(key))
                            for (int side : current.forks.get(key))
                                arrow(step.x, step.y, arc.math.geom.Point2.x(side), arc.math.geom.Point2.y(side), s);
                        if (!output.span)
                            arrow(step.x, step.y, step.x + arc.math.geom.Geometry.d4x(dir),
                                    step.y + arc.math.geom.Geometry.d4y(dir), s);
                    } else if (dir >= 0 && !junction) {
                        OverlaySettings.channel(style, x, y, s, mask, dir, Draw.getColor().cpy(), alpha,
                                !endpoint && !device && !bridge
                                        && (style != 3 || (mask != 5 && mask != 10) || (step.x + step.y) % 5 == 0));
                        Lines.stroke(OverlaySettings.stroke(s * .065f));
                    }
                    if (bridge) {
                        if (!conflict && !selected && !highlightedRun.contains(key))
                            Draw.color(spanColor, alpha);
                        symbols.bridge(x, y, s, output.span ? dir : bridgeInputs.get(key, dir), style,
                                output.span ? Math.abs(output.x - step.x) + Math.abs(output.y - step.y) : 0);
                    }
                    if (junction) {
                        OverlaySettings.junction(style, x, y, s, mask, Draw.getColor().cpy(),
                                conflict ? Color.scarlet : selected ? Color.gold : Color.orange, alpha);
                        continue;
                    }
                    if (device)
                        symbols.device(step.block, step.config instanceof mindustry.type.Item item ? item : null, x, y,
                                s, inputs.get(key, dir), style);
                    if (endpoint) {
                        Draw.color(conflict ? Color.scarlet : Color.gold, alpha);
                        if (style != 0)
                            PlannerSprite.arrow.draw(x, y, s, dir, style);
                        PlannerSprite.destination.draw(x, y, s, 0);
                    }
                }
            }
            if (orePreview == current && !diagnostic && current.input != null && current.drill != null) {
                var grid = current.input;
                int offset = current.drill.sizeOffset;
                Lines.stroke(OverlaySettings.stroke(.055f * s));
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
                    Lines.square(x * s + offsetX, y * s + offsetY, .35f * s);
                }
            }
            if (gesture == null && hoverEdit != null && !diagnostic && !drillsOnly) {
                Draw.color(Color.gold);
                Lines.stroke(OverlaySettings.stroke(.055f * s));
                var e = hoverEdit.origin;
                if (hoverEdit.output() && !hoverEdit.endpoint)
                    Lines.square(e.x * s + offsetX, e.y * s + offsetY, .42f * s, 45);

                Draw.reset();
            }
            displayed = gesture;
            if (gesture != null && gesture.target() != null && !gesture.unchanged()) {
                Draw.z(view.layer(Layer.overlayUI));
                Draw.color(gesture.path().isEmpty() ? Color.scarlet : previewColor());
                Lines.stroke(OverlaySettings.stroke(.085f * s));
                if (!gesture.path().isEmpty())
                    previewRun(gesture.offset(), style, s);
                previewRun(gesture.path(), style, s);
                var dest = gesture.target();
                if (dest.inlet) {
                    int dx = arc.math.geom.Geometry.d4x(dest.rotation), dy = arc.math.geom.Geometry.d4y(dest.rotation);
                    float mx = (dest.x - dx * .5f) * s + offsetX, my = (dest.y - dy * .5f) * s + offsetY;
                    Draw.color(gesture.joining() ? Color.gold : Color.scarlet);
                    Lines.stroke(OverlaySettings.stroke(.09f * s));
                    Lines.line(mx - dy * .25f * s, my + dx * .25f * s, mx + dy * .25f * s, my - dx * .25f * s);
                }
                if (gesture.movingDevice() && !gesture.path().isEmpty()) {
                    int origin = arc.math.geom.Point2.pack(gesture.origin.x, gesture.origin.y);
                    int key = arc.math.geom.Point2.pack(dest.x, dest.y);
                    var item = current.filters.getOrDefault(origin,
                            mod.mining.MiningDemand.item(current.graph().resource));
                    Draw.color(previewColor());
                    if (style == 0)
                        for (int side : gesture.previewOutlets())
                            arrow(dest.x, dest.y, arc.math.geom.Point2.x(side), arc.math.geom.Point2.y(side), s);
                    symbols.device(current.devices.get(origin), item, dest.x * s + offsetX, dest.y * s + offsetY, s,
                            inputs.get(key, 0), style);
                } else if (!gesture.sliding() || gesture.path().isEmpty()) {
                    if (gesture.path().isEmpty() || !(gesture.endpoint || gesture.branch))
                        Lines.square(dest.x * s + offsetX, dest.y * s + offsetY, .46f * s);
                    if (!gesture.endpoint)
                        Lines.square(gesture.grab().x * s + offsetX, gesture.grab().y * s + offsetY, .46f * s, 45);
                } else {
                    float gx = gesture.grab().x * s + offsetX, gy = gesture.grab().y * s + offsetY;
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
                    rates.draw(collectionOnly, false, offsetX, offsetY, zoomRatio);
            }
        } finally {
            Draw.reset();
            Draw.z(oldZ);
        }
    }

    private void previewEdges(java.util.List<int[]> run) {
        for (var link : run) {
            if (link[5] == 2)
                previewJunctions.add(arc.math.geom.Point2.pack(link[0], link[1]));
            if (link[5] == 1)
                previewBridges.put(arc.math.geom.Point2.pack(link[2], link[3]),
                        direction(link[0], link[1], link[2], link[3]));
            previewTiles.add(arc.math.geom.Point2.pack(link[0], link[1]));
            if (link[4] == 1 && (gesture.endpoint || gesture.branch))
                continue;
            previewEdge(link[0], link[1], link[2], link[3]);
        }
    }

    private void previewEdge(int x, int y, int u, int v) {
        if (Math.abs(x - u) + Math.abs(y - v) != 1)
            return;
        int dir = direction(x, y, u, v);
        connect(previewFaces, x, y, dir);
        connect(previewFaces, u, v, (dir + 2) % 4);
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
                    if (style != 0)
                        OverlaySettings.channel(style, a[0] * s + offsetX, a[1] * s + offsetY, s,
                                previewFaces.get(key, 0), dir, tint, .95f, false);
                    Draw.color(tint);
                    symbols.bridge(a[0] * s + offsetX, a[1] * s + offsetY, s,
                            a[5] == 1 ? dir : previewBridges.get(key, bridgeInputs.get(key, dir)), style,
                            a[5] == 1 ? Math.abs(a[2] - a[0]) + Math.abs(a[3] - a[1]) : 0);
                } else if (a[5] == 2) {
                    float x = a[0] * s + offsetX, y = a[1] * s + offsetY;
                    if (style == 0)
                        arrow(a[0], a[1], a[2], a[3], s);
                    OverlaySettings.junction(style, x, y, s, previewFaces.get(arc.math.geom.Point2.pack(a[0], a[1]), 0),
                            tint, Color.orange, .95f);
                } else if (style == 0 || dir < 0)
                    arrow(a[0], a[1], a[2], a[3], s);
                else {
                    int mask = previewFaces.get(arc.math.geom.Point2.pack(a[0], a[1]), 1 << dir);
                    if (a[4] == 1 && (gesture.endpoint || gesture.branch))
                        mask &= ~(1 << dir);
                    OverlaySettings.channel(style, a[0] * s + offsetX, a[1] * s + offsetY, s, mask, dir, tint, .95f,
                            !(gesture.movingDevice() && gesture.target().x == a[0] && gesture.target().y == a[1]));
                    Draw.color(tint);
                }
                if (a[4] == 1 && (gesture.endpoint || gesture.branch))
                    PlannerSprite.destination.draw(a[0] * s + offsetX, a[1] * s + offsetY, s, 0);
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
        int dir = inputs.get(key, 0);
        int relative = (side - dir) & 3;
        return block == null ? fallback : BranchRenderer.port(block, relative) * OverlaySettings.symbolScale;
    }

    private float junctionPort(int x, int y) {
        int p = arc.math.geom.Point2.pack(x, y);
        return (previewTiles.contains(p) ? previewJunctions : junctions).contains(p) ? .29f : 0f;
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
        legacyArrow(x, y, tx, ty, s, offsetX, offsetY, start, end);
    }

    static void legacyArrow(int x, int y, int tx, int ty, float s, float offsetX, float offsetY, float start,
            float end) {
        float ux = Integer.signum(tx - x), uy = Integer.signum(ty - y);
        float length = Math.abs(tx - x) + Math.abs(ty - y) - start - end;
        if (length <= 0)
            return;
        float sx = (x + ux * start) * s + offsetX, sy = (y + uy * start) * s + offsetY;
        OverlaySettings.line(sx, sy, (tx - ux * end) * s + offsetX, (ty - uy * end) * s + offsetY, s);
        if (start == 0f)
            Fill.square(sx, sy, Lines.getStroke() * .5f);
        if (length < .5f)
            return;
        float head = Math.min(.16f, length * .23f) * s;
        float mx = sx + ux * length * .53f * s, my = sy + uy * length * .53f * s;
        PlannerSprite.triangle.draw(mx, my, head / .4f, direction(x, y, tx, ty));
    }
}
