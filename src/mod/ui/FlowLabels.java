/*
 * Choose label anchors on the plan and project rates at the current camera scale.
 *
 * Referenced by CovePlan, PlacementRenderer, PlanDetails, MiningPanel.
 * Uses MiningLayout, BuildPlan, OverlaySettings.
 */
package mod.ui;

import arc.Core;
import arc.graphics.g2d.*;
import arc.math.geom.Point2;
import arc.math.geom.Rect;
import java.util.*;
import java.util.concurrent.CompletableFuture;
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
    private final Map<Integer, Link> inlets = new HashMap<>();
    private final Map<Link, String> placed = new HashMap<>();
    private final Set<Integer> merges = new HashSet<>();
    private final Map<Integer, Link> edges = new HashMap<>();
    private final Map<Integer, Link> legs = new HashMap<>();
    private FontCache cache;
    private static Font digits;

    // A separate numeric atlas keeps label sampling independent of the HUD font and
    // UI scale.
    private static CompletableFuture<DigitAtlas> pendingDigits;

    private static final class DigitAtlas {
        final PixmapPacker packer;
        final Font.FontData data;

        DigitAtlas(PixmapPacker packer, Font.FontData data) {
            this.packer = packer;
            this.data = data;
        }

        Font upload() {
            var regions = new arc.struct.Seq<TextureRegion>();
            var filter = arc.graphics.Texture.TextureFilter.linear;
            try {
                packer.updateTextureRegions(regions, filter, filter, false);
                Font font = new Font(data, regions, false);
                font.setOwnsTexture(true);
                return font;
            } finally {
                packer.dispose();
            }
        }
    }

    static boolean digitsReady() {
        return pendingDigits == null || pendingDigits.isDone();
    }

    static void preloadDigits() {
        if (digits == null && pendingDigits == null) {
            pendingDigits = CompletableFuture.supplyAsync(FlowLabels::rasterize, Vars.mainExecutor);
            arc.Events.on(mindustry.game.EventType.DisposeEvent.class, event -> {
                if (pendingDigits != null)
                    pendingDigits.thenAccept(atlas -> atlas.packer.dispose());
            });
        }
    }

    private static DigitAtlas rasterize() {
        var generator = new FreeTypeFontGenerator(Core.files.internal("fonts/font.woff"));
        var packer = new PixmapPacker(256, 256, 1, false, new PixmapPacker.SkylineStrategy());
        try {
            var params = parameters();
            params.packer = packer;
            return new DigitAtlas(packer, generator.generateData(params));
        } catch (RuntimeException | Error failure) {
            packer.dispose();
            throw failure;
        } finally {
            generator.dispose();
        }
    }

    private static FreeTypeFontGenerator.FreeTypeFontParameter parameters() {
        var params = new FreeTypeFontGenerator.FreeTypeFontParameter();
        params.characters = "0123456789.~ -";
        params.size = 38;
        params.borderWidth = 2.8f;
        params.borderColor = arc.graphics.Color.black;
        params.minFilter = params.magFilter = arc.graphics.Texture.TextureFilter.linear;
        return params;
    }

    void prepareDigits() {
        if (cache != null)
            return;
        if (digits != null) {
            cache = new FontCache(digits, false);
            return;
        }
        var pending = pendingDigits;
        pendingDigits = null;
        if (pending == null || pending.isCompletedExceptionally()) {
            var generator = new FreeTypeFontGenerator(Core.files.internal("fonts/font.woff"));
            try {
                digits = generator.generateFont(parameters());
            } finally {
                generator.dispose();
            }
        } else
            digits = pending.join().upload();
        cache = new FontCache(digits, false);
        arc.Events.on(mindustry.game.EventType.DisposeEvent.class, event -> digits.dispose());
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

    private boolean repeated(Label candidate) {
        Link cursor = candidate.edge;
        for (int hop = 0; hop < 4; hop++) {
            if (merges.contains(key(cursor)))
                break;
            Link before = inlets.get(key(cursor));
            if (before == null || before.kind == Link.SPLITTER || before.kind == 1 || before.kind == 2)
                break;
            if (candidate.text.equals(placed.get(before)))
                return true;
            cursor = before;
        }
        return false;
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

    static final class Network {
        final List<Link> links = new ArrayList<>(), exits = new ArrayList<>();
        final Set<Link> delivery = new HashSet<>();
        final Set<Integer> terminals = new HashSet<>(), open = new HashSet<>(), crossings = new HashSet<>();
        Map<Integer, List<Integer>> forks = Collections.emptyMap();
        Set<Integer> devices = new HashSet<>(), parked = Collections.emptySet();
        Map<Link, Float> rates;
        boolean simulated, hasConsumers;
        java.util.function.Predicate<Link> connected = e -> true;
    }

    void prepare(BuildPlan plan, PlanProgress progress, MiningLayout layout) {
        clear(layout);
        if (layout == null || !layout.editable())
            return;
        Network n = new Network();
        var graph = layout.graph();
        for (int i = 0; i < plan.steps.size(); i++) {
            var step = plan.steps.get(i);
            if (progress.state(i) == PlanStep.State.OPEN)
                n.open.add(Point2.pack(step.x, step.y));
        }
        for (var a : layout.links)
            if (a[4] != 0)
                n.terminals.add(Point2.pack(a[0], a[1]));
        n.links.addAll(graph.collection);
        n.links.addAll(graph.delivery);
        n.delivery.addAll(graph.delivery);
        for (var output : graph.outputs)
            n.exits.add(output.exit);
        n.devices = layout.devices.keySet();
        n.forks = layout.forks;
        n.parked = layout.parkedLinks();
        n.rates = layout.evaluation == null ? null : layout.evaluation.displayed;
        n.simulated = layout.simulated();
        n.hasConsumers = !layout.terminals.isEmpty();
        n.connected = e -> layout.receiver(e.tx, e.ty) != null;
        prepare(n);
    }

    private void clear(MiningLayout layout) {
        labels.clear();
        ends.clear();
        edges.clear();
        inlets.clear();
        merges.clear();
        owners.clear();
        legs.clear();
        if (owner != layout) {
            focus = null;
            pinned.clear();
            owner = layout;
        }
    }

    void prepare(Network n) {
        previewMode = -1;
        var incoming = new HashMap<Integer, Integer>();
        for (Link link : n.links)
            edges.put(key(link), link);
        var open = n.open;
        var terminals = n.terminals;
        var delivery = n.delivery;
        var rates = n.rates;
        for (var e : edges.values()) {
            if (incoming.merge(next(e), 1, Integer::sum) > 1)
                merges.add(next(e));
            if (e.kind != 1)
                inlets.putIfAbsent(next(e), e);
        }
        for (var exit : n.exits) {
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
                for (int fork : n.forks.getOrDefault(key(e), Collections.emptyList()))
                    if (edges.containsKey(fork))
                        pending.add(edges.get(fork));
            }
        }
        var outlets = new HashSet<Integer>();
        n.forks.values().forEach(outlets::addAll);
        for (int p : n.devices)
            if (edges.containsKey(p))
                outlets.add(next(edges.get(p)));
        Set<Integer> parked = n.parked;
        for (var e : edges.values()) {
            int k = key(e);
            boolean terminal = terminals.contains(k);
            if (!terminal && !open.contains(k) || parked.contains(k) || n.devices.contains(k))
                continue;
            if (terminal)
                ends.add(e);
            int priority = n.devices.contains(next(e)) || outlets.contains(k) ? 0
                    : owners.get(k) == e ? 0
                            : !edges.containsKey(next(e)) ? 1
                                    : e.kind == 2 || e.kind == 3 || n.crossings.contains(k)
                                            || incoming.getOrDefault(k, 0) > 1 ? 2
                                                    : incoming.getOrDefault(next(e), 0) > 1 ? 3 : 4;

            float amount = rates == null ? e.flow : rates.getOrDefault(e, e.flow);
            if (!terminal && amount <= 0 && e.flow <= 0 && (rates == null || !rates.containsKey(e)))
                continue;
            if (!terminal && amount < .005f && e.flow > .1f && !n.hasConsumers) {
                // Mark the downstream end of a stalled run, not every tile.
                Link next = edges.get(next(e));
                if (rates != null && next != null && open.contains(key(next)) && next.flow > .1f
                        && rates.getOrDefault(next, next.flow) < .005f && owners.get(k) != e
                        && incoming.getOrDefault(k, 0) < 2)
                    continue;
                priority = owners.get(k) != null ? -1 : 2;
            }
            if (terminal) {
                priority = 1;
                if ((rates == null || !rates.containsKey(e)) && !n.connected.test(e))
                    amount = 0;
            }
            labels.add(new Label(e,
                    n.simulated && rates != null && rates.containsKey(e) ? number(amount) : "~" + number(amount),
                    !delivery.contains(e), priority, new Rect()));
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
            if (!n.forks.containsKey(key(edge)) && owners.containsKey(key(edge)))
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
        draw(collectionOnly, screen, offsetX, offsetY, zoomRatio, null);
    }

    private arc.struct.FloatSeq[] previewPages;
    private float previewTile, previewX, previewY, previewWidth, previewHeight;
    private int previewMode = -1;

    void drawPreview(float x, float y, float tile, Rect viewport) {
        int mode = OverlaySettings.mode();
        if (mode == 0) {
            placed.clear();
            previewMode = -1;
            return;
        }
        // Preview links and the numeric atlas are fixed. Cache the final pixel-aligned
        // quads.
        if (previewMode == mode && previewTile == tile && previewX == x && previewY == y
                && previewWidth == viewport.width && previewHeight == viewport.height) {
            for (int i = 0; i < previewPages.length; i++) {
                var page = previewPages[i];
                if (page.size > 0)
                    Draw.vert(digits.getRegions().get(i).texture, page.items, 0, page.size);
            }
            return;
        }
        if (cache == null)
            prepareDigits();
        if (previewPages == null) {
            previewPages = new arc.struct.FloatSeq[digits.getRegions().size];
            Arrays.setAll(previewPages, i -> new arc.struct.FloatSeq());
        }
        for (var page : previewPages)
            page.clear();
        previewMode = mode;
        previewTile = tile;
        previewX = x;
        previewY = y;
        previewWidth = viewport.width;
        previewHeight = viewport.height;
        draw(false, false, x, y, tile / Vars.tilesize, viewport);
    }

    private void draw(boolean collectionOnly, boolean screen, float offsetX, float offsetY, float zoomRatio,
            Rect viewport) {
        boolean preview = viewport != null;
        float cx = preview ? viewport.x + viewport.width / 2 - offsetX : Core.camera.position.x,
                cy = preview ? viewport.y + viewport.height / 2 - offsetY : Core.camera.position.y;
        float halfW = preview ? viewport.width / 2 : Core.camera.width / 2,
                halfH = preview ? viewport.height / 2 : Core.camera.height / 2;
        int mode = OverlaySettings.mode();
        if (mode == 0 || labels.isEmpty())
            return;
        if (cache == null)
            prepareDigits();
        used.clear();
        float px = screen || preview ? 1f : Core.camera.width / Core.graphics.getWidth(),
                tile = preview ? Vars.tilesize * zoomRatio : Vars.tilesize;
        float span = screen ? tile * Core.graphics.getWidth() / Core.camera.width : tile;
        for (var edge : edges.values()) {
            if (!ends.contains(edge) && edge.kind == 0 && owners.get(key(edge)) != edge)
                continue;
            var center = screen ? Core.camera.project(edge.x * tile, edge.y * tile)
                    : new arc.math.geom.Vec2(edge.x * tile, edge.y * tile);
            used.add(new Rect().setCentered(center.x, center.y, span * .85f, span * .85f));
        }
        int markers = used.size();
        placed.clear();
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
            if (ends.contains(e) && inlet == null)
                inlet = inlets.get(key(e));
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
            if (a.priority >= 2 && repeated(a))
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
                float preferred = count == 0 ? 0 : Math.min((count + 1) * span, .88f * span + along) / 2;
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
            int stepX = Integer.signum(e.tx - e.x), stepY = Integer.signum(e.ty - e.y);
            int back = 0, forward = 0;
            if (!fits && !screen) {
                // Search along one continuous run, stopping at turns, merges and devices.
                Link cursor = e;
                while (back < 3 && cursor.kind == 0 && !merges.contains(key(cursor))
                        && owners.get(key(cursor)) != cursor) {
                    Link prev = inlets.get(key(cursor));
                    if (prev == null || prev.kind != 0 || prev.x != cursor.x - stepX || prev.y != cursor.y - stepY)
                        break;
                    back++;
                    cursor = prev;
                }
                cursor = e;
                while (forward < 3 && cursor.kind != 1 && cursor.tx == cursor.x + stepX
                        && cursor.ty == cursor.y + stepY) {
                    Link after = edges.get(next(cursor));
                    if (after == null || after.kind != 0 || merges.contains(key(after))
                            || owners.get(key(after)) == after || ends.contains(after))
                        break;
                    forward++;
                    cursor = after;
                }
            }
            for (int i = 0; !fits && i < (screen ? 1 : 13); i++) {
                float offset = (i % 2 == 0 ? 1 : -1) * ((i + 1) / 2) * .5f * tile;
                if (i > 0 && (offset < -back * tile || offset > forward * tile))
                    continue;
                if (!overview
                        && (offset - length / 2 < (-back - .5f) * tile || offset + length / 2 > (forward + .5f) * tile))
                    continue;
                if (overview) {
                    box.setCentered(x + stepX * offset, y + stepY * offset, w, h);
                    if (screen
                            ? box.x < 0 || box.y < 0 || box.x + w > Core.graphics.getWidth()
                                    || box.y + h > Core.graphics.getHeight()
                            : Math.abs(box.x + w / 2 - cx) + w / 2 > halfW
                                    || Math.abs(box.y + h / 2 - cy) + h / 2 > halfH)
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
            placed.put(e, a.text);
            if (!screen && (Math.abs(x - cx) > halfW + tile || Math.abs(y - cy) > halfH + tile))
                continue;
            if (preview) {
                x = Math.round(x + offsetX);
                y = Math.round(y + offsetY);
            } else if (!screen && !mod.compat.DepthustryView.terrainStrokes()) {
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
                if (preview)
                    previewPages[page].addAll(vertices, 0, cache.getVertexCount(page));
            }
            cache.draw();
        }
    }
}
