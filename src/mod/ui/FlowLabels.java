/*
 * Choose label anchors on the plan and project rates at the current camera scale.
 *
 * Referenced by PlacementRenderer, PlanDetails, MiningPanel.
 * Uses MiningLayout, BuildPlan, OverlaySettings.
 */
package mod.ui;

import arc.Core;
import arc.graphics.g2d.*;
import arc.math.geom.Point2;
import arc.math.geom.Rect;
import java.util.*;
import mindustry.Vars;
import arc.freetype.FreeTypeFontGenerator;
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
    private final Map<Integer, Link> edges = new HashMap<>();
    private final Map<Integer, Link> legs = new HashMap<>();
    private FontCache cache;
    private Font digits;

    // A separate numeric atlas keeps label sampling independent of the HUD font and
    // UI scale.
    private void prepareDigits() {
        var generator = new FreeTypeFontGenerator(Core.files.internal("fonts/font.woff"));
        try {
            var params = new FreeTypeFontGenerator.FreeTypeFontParameter();
            params.characters = "0123456789.~ -";
            params.size = 38;
            params.borderWidth = 2.8f;
            params.borderColor = arc.graphics.Color.black;
            params.minFilter = params.magFilter = arc.graphics.Texture.TextureFilter.linear;
            digits = generator.generateFont(params);
            cache = new FontCache(digits, false);
            arc.Events.on(mindustry.game.EventType.DisposeEvent.class, event -> digits.dispose());
        } finally {
            generator.dispose();
        }
    }

    private MiningLayout owner;
    private final Set<Link> ends = new HashSet<>();
    Link focus, mapFocus;
    final Set<Link> pinned = new LinkedHashSet<>();

    boolean highlighted(Link e) {
        return e != null && (focus == e || mapFocus == e || pinned.contains(e));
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

    static String reading(MiningLayout layout, Link link, float amount) {
        String value = number(amount);
        return layout.simulated() && layout.evaluation.displayed.containsKey(link) ? value : "~" + value;
    }

    static String number(float amount) {
        int value = Math.round(amount * 100f);
        return (value / 100) + "." + (value % 100 < 10 ? "0" : "") + value % 100;
    }

    void prepare(BuildPlan plan, PlanProgress progress, MiningLayout layout) {
        labels.clear();
        ends.clear();
        edges.clear();
        owners.clear();
        legs.clear();
        if (owner != layout) {
            focus = null;
            pinned.clear();
            owner = layout;
        }
        if (layout == null || !layout.editable())
            return;
        var graph = layout.graph();
        var incoming = new HashMap<Integer, Integer>();
        var open = new HashSet<Integer>();
        for (int i = 0; i < plan.steps.size(); i++) {
            var step = plan.steps.get(i);
            if (progress.state(i) == PlanStep.State.OPEN)
                open.add(Point2.pack(step.x, step.y));
        }
        for (var e : graph.collection)
            edges.put(key(e), e);
        var terminals = new HashSet<Integer>();
        for (var a : layout.links)
            if (a[4] != 0)
                terminals.add(Point2.pack(a[0], a[1]));
        var delivery = new HashSet<Link>(graph.delivery);
        for (var e : graph.delivery)
            edges.put(key(e), e);
        for (var e : edges.values())
            incoming.merge(next(e), 1, Integer::sum);
        for (var output : graph.outputs) {
            var exit = output.exit;
            if (exit.kind < 0)
                continue;
            var pending = new ArrayDeque<Link>();
            pending.add(exit);
            while (!pending.isEmpty()) {
                var e = pending.remove();
                if (owners.putIfAbsent(key(e), exit) != null)
                    continue;
                var forward = edges.get(next(e));
                if (forward != null)
                    pending.add(forward);
                for (int fork : layout.forks.getOrDefault(key(e), Collections.emptyList()))
                    if (edges.containsKey(fork))
                        pending.add(edges.get(fork));
            }
        }
        var outlets = new HashSet<Integer>();
        layout.forks.values().forEach(outlets::addAll);
        for (int p : layout.devices.keySet())
            if (edges.containsKey(p))
                outlets.add(next(edges.get(p)));
        Set<Integer> parked = layout.parkedLinks();
        for (var e : edges.values()) {
            int k = key(e);
            boolean terminal = terminals.contains(k);
            if (!terminal && !open.contains(k) || parked.contains(k) || layout.devices.containsKey(k))
                continue;
            if (terminal)
                ends.add(e);
            int priority = layout.devices.containsKey(next(e)) || outlets.contains(k) ? 0
                    : owners.get(k) == e ? 0
                            : !edges.containsKey(next(e)) ? 1
                                    : e.kind == 2 || incoming.getOrDefault(k, 0) > 1 ? 2
                                            : incoming.getOrDefault(next(e), 0) > 1 ? 3 : 4;
            var rates = layout.evaluation == null ? null : layout.evaluation.displayed;
            float amount = rates == null ? e.flow : rates.getOrDefault(e, e.flow);
            if (!terminal && amount <= 0 && e.flow <= 0 && (rates == null || !rates.containsKey(e)))
                continue;
            if (!terminal && amount < .005f && e.flow > .1f && layout.terminals.isEmpty()) {
                // Mark the downstream end of a stalled run, not every tile.
                Link next = edges.get(next(e));
                if (rates != null && next != null && open.contains(key(next)) && next.flow > .1f
                        && rates.getOrDefault(next, next.flow) < .005f && owners.get(k) != e
                        && incoming.getOrDefault(k, 0) < 2)
                    continue;
                priority = owners.get(k) != null && layout.terminals.isEmpty() ? -1 : 2;
            }
            if (terminal) {
                priority = 1;
                if ((rates == null || !rates.containsKey(e)) && layout.receiver(e.tx, e.ty) == null)
                    amount = 0;
            }
            labels.add(new Label(e, reading(layout, e, amount), !delivery.contains(e), priority, new Rect()));
        }
        // Short outlets already have a terminal reading.
        var readings = new HashMap<Integer, String>();
        for (var label : labels)
            if (ends.contains(label.edge))
                readings.put(key(label.edge), label.text);
        labels.removeIf(label -> {
            if (ends.contains(label.edge) || label.edge.kind != 0)
                return false;
            var at = label.edge;
            for (int i = 1; i < 5; i++) {
                at = edges.get(next(at));
                if (at == null || at.kind != 0 || incoming.getOrDefault(key(at), 0) > 1)
                    break;
                if (label.text.equals(readings.get(key(at))))
                    return true;
            }
            return false;
        });
        // A terminal selects one leg. The collection diamond selects the whole tree.
        var feeds = new HashMap<Integer, List<Link>>();
        for (var edge : edges.values())
            if (!layout.forks.containsKey(key(edge)) && owners.containsKey(key(edge)))
                feeds.computeIfAbsent(next(edge), k -> new ArrayList<>()).add(edge);
        for (var end : ends) {
            var pending = new ArrayDeque<Link>();
            pending.add(end);
            while (!pending.isEmpty()) {
                var edge = pending.remove();
                if (legs.putIfAbsent(key(edge), end) == null)
                    pending.addAll(feeds.getOrDefault(key(edge), Collections.emptyList()));
            }
        }
        labels.sort(Comparator.comparingInt((Label a) -> ends.contains(a.edge) ? -2 : a.priority)
                .thenComparingInt(a -> key(a.edge)));
    }

    Link owner(Link link) {
        return link == null ? null : owners.getOrDefault(key(link), link);
    }

    Link outputAt(int key) {
        var edge = edges.get(key);
        return ends.contains(edge) || owners.get(key) == edge ? edge : null;
    }

    boolean selected(int key) {
        return highlighted(owners.get(key)) || highlighted(legs.get(key));
    }

    void draw(boolean collectionOnly, boolean screen, float offsetX, float offsetY, float zoomRatio) {
        int mode = OverlaySettings.mode();
        if (mode == 0 || labels.isEmpty())
            return;
        if (cache == null)
            prepareDigits();
        used.clear();
        float px = screen ? 1f : Core.camera.width / Core.graphics.getWidth(), tile = Vars.tilesize;
        float span = screen ? tile * Core.graphics.getWidth() / Core.camera.width : tile;
        for (var edge : edges.values()) {
            if (!ends.contains(edge) && edge.kind == 0 && owners.get(key(edge)) != edge)
                continue;
            var center = screen ? Core.camera.project(edge.x * tile, edge.y * tile)
                    : new arc.math.geom.Vec2(edge.x * tile, edge.y * tile);
            used.add(new Rect().setCentered(center.x, center.y, span * .85f, span * .85f));
        }
        int markers = used.size();
        for (var a : labels) {
            if (collectionOnly && !a.local)
                continue;
            var e = a.edge;
            float x = e.x * tile, y = e.y * tile;
            Link inlet = null;
            if (ends.contains(e))
                for (int d = 0; d < 4; d++) {
                    var p = edges
                            .get(Point2.pack(e.x + arc.math.geom.Geometry.d4x(d), e.y + arc.math.geom.Geometry.d4y(d)));
                    if (p != null && next(p) == key(e)) {
                        inlet = p;
                        break;
                    }
                }
            boolean vertical = !screen && (inlet == null ? e.x == e.tx : inlet.x == e.x);
            if (screen) {
                // Only the anchor is in world coordinates. Label bounds use pixels.
                var anchor = Core.camera.project(x, y);
                x = anchor.x;
                y = anchor.y;
                if (!(x >= 0 && x <= Core.graphics.getWidth() && y >= 0 && y <= Core.graphics.getHeight()))
                    continue;
            }
            if (mode == 1 && owners.get(key(e)) != e && a.priority != 1 && !ends.contains(e)
                    || mode == 2 && a.priority == 4 || mode == 3 && a.priority == 4 && !a.local)
                continue;
            var glyph = cache.setText(a.text, 0, 0);
            float scale = 14f * px / Math.max(1, glyph.height);
            float length = glyph.width * scale + 4 * px, height = glyph.height * scale + 4 * px;
            boolean overview = height > span || length > 3 * span;
            if (!screen && overview && a.priority > 1 && !selected(key(e)) && (a.priority > 2 || tile < 9 * px))
                continue;
            float w = vertical ? height : length, h = vertical ? length : height;
            var box = a.bounds;
            boolean fits = false;
            if (ends.contains(e)) {
                int dx = inlet == null ? 0 : Integer.signum(inlet.x - e.x);
                int dy = inlet == null ? 0 : Integer.signum(inlet.y - e.y);
                int count = 0;
                for (int i = 1; inlet != null && i <= 4; i++) {
                    var link = edges.get(Point2.pack(e.x + dx * i, e.y + dy * i));
                    if (link == null || link.kind != 0 || ends.contains(link) || owners.get(key(link)) == link
                            || link.tx != link.x - dx || link.ty != link.y - dy)
                        break;
                    count++;
                }
                float along = dx == 0 ? h : w;
                float preferred = Math.min((count + 1) * span, .88f * span + along) / 2;
                float limit = Math.max(preferred, count * span);
                if (screen && inlet != null) {
                    var upstream = Core.camera.project(inlet.x * tile, inlet.y * tile);
                    float vx = upstream.x - x, vy = upstream.y - y;
                    float distance = (float) Math.hypot(vx, vy);
                    float fraction = distance == 0 ? 0 : Math.min((count + 1) * .5f, .44f + length / (2 * distance));
                    box.setCentered(x + vx * fraction, y + vy * fraction, w, h);
                } else {
                    box.setCentered(x + dx * preferred, y + dy * preferred, w, h);
                    // Only earlier destination readings can displace a destination.
                    for (int i = 0; i <= 8 && used.size() > markers; i++) {
                        float distance = i == 0 ? preferred
                                : (i % 2 == 1 ? limit * (9 - i) / 8 : preferred * (8 - i) / 8);
                        box.setCentered(x + dx * distance, y + dy * distance, w, h);
                        boolean clear = true;
                        for (int k = markers; k < used.size(); k++)
                            if (used.get(k).overlaps(box)) {
                                clear = false;
                                break;
                            }
                        if (clear)
                            break;
                        box.setCentered(x + dx * preferred, y + dy * preferred, w, h);
                    }
                }
                fits = true;
            }
            int stepX = e.tx - e.x, stepY = e.ty - e.y;
            var prev = edges.get(Point2.pack(e.x - stepX, e.y - stepY));
            var after = edges.get(next(e));
            boolean back = prev != null && next(prev) == key(e) && prev.kind == 0;
            boolean forward = after != null && after.kind == 0 && after.tx - after.x == stepX
                    && after.ty - after.y == stepY;
            for (int i = 0; !fits && i < (screen ? 1 : 5); i++) {
                float offset = (i % 2 == 0 ? -1 : 1) * ((i + 1) / 2) * .5f * tile;
                if (i > 0 && (offset < 0 ? !back : !forward))
                    continue;
                if (!overview && (offset - length / 2 < (back ? -1.5f : -.5f) * tile
                        || offset + length / 2 > (forward ? 1.5f : .5f) * tile))
                    continue;
                if (overview) {
                    box.setCentered(x + stepX * offset, y + stepY * offset, w, h);
                    if (screen
                            ? box.x < 0 || box.y < 0 || box.x + w > Core.graphics.getWidth()
                                    || box.y + h > Core.graphics.getHeight()
                            : Math.abs(box.x + w / 2 - Core.camera.position.x) + w / 2 > Core.camera.width / 2
                                    || Math.abs(box.y + h / 2 - Core.camera.position.y) + h / 2 > Core.camera.height
                                            / 2)
                        continue;
                } else
                    box.setCentered(x + stepX * offset, y + stepY * offset, w, h);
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
            box.grow(a.priority == 4 ? Math.max(50 * px, 5 * span) : 6 * px);
            used.add(box);
            if (!screen && (Math.abs(x - Core.camera.position.x) > Core.camera.width / 2 + tile
                    || Math.abs(y - Core.camera.position.y) > Core.camera.height / 2 + tile))
                continue;
            if (!screen && !mod.compat.DepthustryView.terrainStrokes()) {
                var point = Core.camera.project(x * zoomRatio + offsetX, y * zoomRatio + offsetY);
                var center = Core.camera.unproject(Math.round(point.x), Math.round(point.y));
                x = center.x;
                y = center.y;
            }
            cache.setColor(selected(key(e)) ? arc.graphics.Color.gold
                    : a.priority < 0 ? arc.graphics.Color.orange
                            : (a.text.equals("0.00") || a.text.equals("~0.00")) ? arc.graphics.Color.lightGray
                                    : a.local ? arc.graphics.Color.white : arc.graphics.Color.cyan);
            glyph = cache.setText(a.text, 0, 0);
            for (int page = 0; page < digits.getRegions().size; page++) {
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
