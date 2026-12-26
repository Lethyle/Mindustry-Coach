package mod.ui;

import arc.Core;
import arc.graphics.g2d.*;
import arc.math.geom.Point2;
import arc.math.geom.Rect;
import java.util.*;
import mindustry.Vars;
import mindustry.ui.Fonts;
import mod.mining.MiningLayout;
import mod.planning.*;
import mod.planning.layout.ProductionGraph.Link;

/**
 * Rebuild anchors on plan changes. Camera movement only affects screen
 * collisions.
 */
final class FlowLabels {
    private final List<Label> labels = new ArrayList<>();
    private final List<Rect> used = new ArrayList<>();
    private final Map<Integer, Link> owners = new HashMap<>();
    private FontCache cache;
    private MiningLayout owner;
    private final Set<Link> ends = new HashSet<>();
    Link focus, pinned;

    Link active() {
        return focus == null ? pinned : focus;
    }

    private static final class Label {
        final Link edge;
        final String text;
        final boolean local;
        final int priority;
        final Rect bounds;

        Label(Link edge, String text, boolean local, int priority, Rect bounds) {
            this.edge = edge;
            this.text = text;
            this.local = local;
            this.priority = priority;
            this.bounds = bounds;
        }
    }

    private static int key(Link e) {
        return Point2.pack(e.x, e.y);
    }

    private static int next(Link e) {
        return Point2.pack(e.tx, e.ty);
    }

    static String number(float amount) {
        int value = Math.round(amount * 100f);
        return (value / 100) + "." + (value % 100 < 10 ? "0" : "") + value % 100;
    }

    void prepare(BuildPlan plan, PlanProgress progress, MiningLayout layout) {
        labels.clear();
        ends.clear();
        owners.clear();
        if (owner != layout) {
            focus = pinned = null;
            owner = layout;
        }
        if (layout == null || !layout.editable())
            return;
        var graph = layout.graph();
        var edges = new LinkedHashMap<Integer, Link>();
        var incoming = new HashMap<Integer, Integer>();
        var open = new HashSet<Integer>();
        for (int i = 0; i < plan.steps.size(); i++) {
            var step = plan.steps.get(i);
            if (progress.state(i) == PlanStep.State.OPEN)
                open.add(Point2.pack(step.x, step.y));
        }
        for (var e : graph.collection)
            edges.put(key(e), e);
        for (var e : graph.delivery)
            edges.put(key(e), e);
        for (var e : edges.values())
            incoming.merge(next(e), 1, Integer::sum);
        for (var output : graph.outputs) {
            var exit = output.exit;
            if (exit.kind < 0)
                continue;
            for (Link e = exit; e != null && owners.putIfAbsent(key(e), exit) == null; e = edges.get(next(e))) {
            }
        }
        for (var e : edges.values()) {
            int k = key(e);
            if (!open.contains(k))
                continue;
            if (!edges.containsKey(next(e)))
                ends.add(e);
            int priority = e.demand > e.flow + .001f ? -1
                    : owners.get(k) == e ? 0
                            : !edges.containsKey(next(e)) ? 1
                                    : e.kind == 2 || incoming.getOrDefault(k, 0) > 1 ? 2
                                            : incoming.getOrDefault(next(e), 0) > 1 ? 3 : 4;
            var rates = layout.evaluation == null ? null : layout.evaluation.values;
            float amount = rates == null ? e.flow : rates.getOrDefault(e, e.flow);
            if (amount <= 0 && e.flow <= 0)
                continue;
            if (amount < .01f && e.flow > .1f)
                priority = -1;
            labels.add(new Label(e, "~" + number(amount), !owners.containsKey(k) || owners.get(k) == e,
                    priority, new Rect()));
        }
        labels.sort(Comparator.comparingInt((Label a) -> a.priority).thenComparingInt(a -> key(a.edge)));
    }

    boolean selected(int key) {
        return active() != null && owners.get(key) == active();
    }

    void draw(boolean collectionOnly) {
        int mode = OverlaySettings.mode();
        if (mode == 0 || labels.isEmpty())
            return;
        if (cache == null)
            cache = new FontCache(Fonts.outline, false);
        used.clear();
        float px = Core.camera.width / Core.graphics.getWidth(), tile = Vars.tilesize;
        for (var a : labels) {
            if (collectionOnly && !a.local)
                continue;
            var e = a.edge;
            float x = e.x * tile, y = e.y * tile;
            boolean vertical = e.x == e.tx;
            float w = (vertical ? 20 : 60) * px, h = (vertical ? 60 : 20) * px;
            if (mode == 1 && owners.get(key(e)) != e && a.priority != 1 && !ends.contains(e)
                    || mode == 2 && a.priority == 4
                    || mode == 3 && a.priority == 4 && !a.local)
                continue;
            var box = a.bounds;
            boolean fits = false;
            for (int i = 0; i < (a.priority < 4 ? 3 : 1); i++) {
                float offset = i == 0 ? 0 : (i == 1 ? 1 : -1) * Math.max(tile * .65f, 17 * px);
                box.setCentered(x + (vertical ? offset : 0), y + (vertical ? 0 : offset), w, h);
                fits = true;
                for (var other : used)
                    if (other.overlaps(box)) {
                        fits = false;
                        break;
                    }
                if (fits)
                    break;
            }
            if (!fits)
                continue;
            x = box.x + w / 2;
            y = box.y + h / 2;
            box.grow(a.priority == 4 ? Math.max(50 * px, 3 * tile) : 6 * px);
            used.add(box);
            if (Math.abs(x - Core.camera.position.x) > Core.camera.width / 2 + tile ||
                    Math.abs(y - Core.camera.position.y) > Core.camera.height / 2 + tile)
                continue;
            cache.setColor(a.priority < 0 ? arc.graphics.Color.orange
                    : selected(key(e)) ? arc.graphics.Color.gold
                            : a.local ? arc.graphics.Color.white : arc.graphics.Color.cyan);
            var glyph = cache.setText(a.text, 0, 0);
            float scale = Math.max(px * 10, Math.min(px * 14, tile * .4f)) / Math.max(1, glyph.height);
            for (int page = 0; page < Fonts.outline.getRegions().size; page++) {
                float[] vertices = cache.getVertices(page);
                for (int j = 0; j < cache.getVertexCount(page); j += 6) {
                    float dx = (vertices[j] - glyph.width / 2) * scale,
                            dy = (vertices[j + 1] + glyph.height / 2) * scale;
                    vertices[j] = x + (vertical ? -dy : dx);
                    vertices[j + 1] = y + (vertical ? dx : dy);
                }
            }
            cache.draw();
        }
    }
}
