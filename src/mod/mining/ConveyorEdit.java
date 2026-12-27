package mod.mining;

import arc.math.geom.Point2;
import java.util.*;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.world.*;
import mod.planning.*;
import mod.planning.layout.*;
import mod.planning.layout.ProductionGraph.Link;
import static arc.math.geom.Point2.pack;

/**
 * One pointer gesture, bound to the exact draft and world revision. The preview
 * and final queue use the same path. Never mutate the published link arrays.
 */
public final class ConveyorEdit {
    public final MiningLayout base;
    public final Link origin, pressed;
    private final MiningLayout draft;
    private final List<int[]> offset;
    public final boolean branch, endpoint;
    private final long version = mod.HeatmapGenerator.changeVersion();
    private final Map<Integer, Link> edges = new HashMap<>(), incoming = new HashMap<>();
    private final Set<Integer> fixed = new HashSet<>(), rim = new HashSet<>(), occupied = new HashSet<>();
    private final Set<Link> replaced = new LinkedHashSet<>();
    private final Map<Integer, Boolean> clearance = new HashMap<>();
    private final boolean local;
    private Link first, last;
    private ProductionGraph.Output handoff;
    private Delivery target;
    private Window window;
    private List<int[]> path = Collections.emptyList();
    private List<Block> devices = Collections.emptyList();

    private static Block[] splitters() {
        return new Block[] { Blocks.router, Blocks.overflowGate, Blocks.underflowGate, Blocks.sorter,
                Blocks.invertedSorter };
    }

    public static String branchHint() {
        boolean locked = false;
        for (Block b : splitters()) {
            if (MiningDemand.available(b))
                return null;
            if (!b.unlockedNowHost() && !b.isBanned() && b.environmentBuildable())
                locked = true;
        }
        return locked ? "Research a router, gate or sorter to branch" : "No branch blocks allowed here";
    }

    public String explanation() {
        switch (result()) {
            case "no-available-device":
                String hint = branchHint();
                return hint == null ? "No splitter fits this connection" : hint;
            case "occupied-waypoint":
                return "This tile is occupied or beside a drill";
            case "short-branch":
                return "Drag farther to create a branch";
            case "splitter-loop":
                return "Branch would feed back into itself";
            case "protected-anchor":
                return "This connection must stay in place";
            case "blocked-discharge":
                return "Output tile is blocked";
            case "active-pickup":
                return "Keep this belt connected to its drills";
            case "blocked-slide":
                return "Segment blocked. Shift+drag to reroute";
            default:
                return branch ? "No clear branch from this belt" : "No clear route through that tile";
        }
    }

    public String researchHint;
    public boolean slide;

    public boolean output() {
        return handoff != null;
    }

    public static ConveyorEdit begin(MiningLayout layout, int x, int y, boolean branch) {
        if (layout.describe == null || !layout.editable() || Vars.world.build(x, y) != null)
            return null;
        for (var step : layout.plan.steps)
            if (step.x == x && step.y == y
                    && (step.block == layout.input.belt || branch && layout.devices.containsKey(pack(x, y)))
                    && step.output != null) {
                for (var group : Arrays.asList(layout.graph().delivery, layout.graph().collection))
                    for (Link e : group)
                        if (e.x == x && e.y == y && (e.kind == 0 || branch && layout.devices.containsKey(key(e))))
                            return new ConveyorEdit(layout, e, branch, step.output.terminal, null,
                                    Collections.emptyList())
                                    .isolateBranch();
            }
        return null;
    }

    private static int key(Link e) {
        return pack(e.x, e.y);
    }

    private static int next(Link e) {
        return pack(e.tx, e.ty);
    }

    private static int near(int p, int d) {
        return pack(Point2.x(p) + arc.math.geom.Geometry.d4x(d), Point2.y(p) + arc.math.geom.Geometry.d4y(d));
    }

    private ConveyorEdit(MiningLayout layout, Link e, boolean split, boolean terminal,
            ConveyorEdit parent, List<int[]> offset) {
        base = parent == null ? layout : parent.base;
        pressed = parent == null ? e : parent.pressed;
        draft = layout;
        this.offset = offset;
        origin = first = last = e;
        branch = split;
        endpoint = !split && terminal;
        var graph = layout.graph();
        local = !branch && graph.collection.contains(origin);
        for (var group : Arrays.asList(graph.collection, graph.delivery))
            for (var link : group) {
                int p = key(link);
                edges.put(p, link);
                occupied.add(p);
                if (incoming.put(next(link), link) != null)
                    fixed.add(next(link));
                if (link.kind != 0 || base.devices.containsKey(p) || Vars.world.build(link.x, link.y) != null)
                    fixed.add(p);
                if (link != origin && (link.kind == 3 || base.devices.containsKey(p)))
                    for (int d = 0; d < 4; d++)
                        occupied.add(near(p, d));
            }
        for (var out : graph.outputs) {
            if (out.exit == origin && !split && !endpoint && layout.connected(origin)
                    && graph.delivery.contains(edges.get(next(origin))) && !layout.deliveryOnly)
                handoff = out;
            fixed.add(key(out.exit));
            occupied.add(next(out.exit));
        }
        base.forks.values().forEach(fixed::addAll);
        for (var drill : layout.drills)
            for (int i = 0; i < layout.drill.size; i++)
                for (int j = 0; j < layout.drill.size; j++) {
                    int p = pack(drill[0] + layout.drill.sizeOffset + i, drill[1] + layout.drill.sizeOffset + j);
                    occupied.add(p);
                    for (int d = 0; d < 4; d++)
                        rim.add(near(p, d));
                }
        for (var a : base.links)
            if (a[4] != 0 && Vars.world.build(a[2], a[3]) == null)
                occupied.add(pack(a[2], a[3]));
        for (var old : Vars.player.unit().plans())
            if (!old.breaking && old.block != null)
                for (int i = 0; i < old.block.size; i++)
                    for (int j = 0; j < old.block.size; j++)
                        occupied.add(pack(old.x + old.block.sizeOffset + i, old.y + old.block.sizeOffset + j));
        if (split)
            return;
        // Limit the splice to the uninterrupted run. Preserve all merge points,
        // pickups, bridge ends, outlet identities and the downstream anchor.
        for (int i = 0; i < edges.size() && !fixed.contains(key(first)) && !rim.contains(key(first)); i++) {
            var prev = incoming.get(key(first));
            if (prev == null || fixed.contains(key(prev)) || graph.collection.contains(prev) != local)
                break;
            first = prev;
        }
        if (!endpoint)
            for (int i = 0; i < edges.size(); i++) {
                var after = edges.get(next(last));
                if (after == null || rim.contains(key(after)) || fixed.contains(key(after))
                        || graph.collection.contains(after) != (local && handoff == null)
                        || !edges.containsKey(next(after)))
                    break;
                last = after;
            }
        for (var cur = first; cur != null; cur = edges.get(next(cur))) {
            replaced.add(cur);
            if (cur == last)
                break;
        }
        for (var link : replaced)
            occupied.remove(key(link));
    }

    // A splitter can discharge sideways into a parallel live line. Move a
    // straight section one tile away, preserving feed and discharge direction.
    private ConveyorEdit isolateBranch() {
        int p = key(origin);
        if (!branch || !sideConflict(p) || !base.graph().delivery.contains(origin)
                || fixed.contains(p) || rim.contains(p) || base.parkedLinks().contains(p))
            return this;
        var feed = incoming.get(p);
        var out = edges.get(next(origin));
        if (feed == null || out == null || feed.kind != 0 || out.kind != 0
                || !base.graph().delivery.contains(feed) || !base.graph().delivery.contains(out)
                || fixed.contains(key(feed)) || fixed.contains(key(out)) || rim.contains(key(feed))
                || next(out) == p
                || feed.x + out.x != 2 * origin.x || feed.y + out.y != 2 * origin.y)
            return this;
        int dir = mindustry.world.Tile.relativeTo(origin.x, origin.y, out.x, out.y);
        for (int d : new int[] { (dir + 1) % 4, (dir + 3) % 4 }) {
            int a = near(key(feed), d), b = near(p, d), c = near(key(out), d);
            if (!free(a) || !free(b) || !free(c) || !free(near(b, d)))
                continue;
            var shifted = base.copy();
            var remove = new LinkedHashSet<>(Arrays.asList(feed, origin));
            shifted.links.removeIf(l -> remove.contains(edges.get(pack(l[0], l[1]))));
            var run = new ArrayList<Link>();
            var preview = new ArrayList<int[]>();
            int prev = key(feed);
            for (int n : new int[] { a, b, c, key(out) }) {
                var link = new Link(Point2.x(prev), Point2.y(prev), Point2.x(n), Point2.y(n), 0,
                        origin.flow, origin.capacity);
                run.add(link);
                int[] step = { link.x, link.y, link.tx, link.ty, 0, 0 };
                shifted.links.add(step);
                preview.add(step);
                prev = n;
            }
            shifted.replaceGraph(base.graph().splice(remove, run, false, null));
            var edit = new ConveyorEdit(shifted, run.get(2), true, false, this, preview);
            edit.occupied.add(p);
            return edit;
        }
        return this;
    }

    private boolean sideConflict(int from) {
        for (int d = 0; d < 4; d++) {
            int p = near(from, d);
            var other = edges.get(p);
            if (p != next(origin) && !base.forks.getOrDefault(from, Collections.emptyList()).contains(p)
                    && (other != null && next(other) != from || Vars.world.build(p) != null))
                return true;
        }
        return false;
    }

    public List<int[]> offset() {
        return offset;
    }

    public boolean current() {
        return version == mod.HeatmapGenerator.changeVersion() && base == mod.HeatmapGenerator.layout
                && !mod.HeatmapGenerator.awaitingPlan();
    }

    public List<int[]> path() {
        return path;
    }

    public List<Block> devices() {
        return devices;
    }

    public Delivery target() {
        return target;
    }

    public boolean replaced(int x, int y) {
        if (!offset.isEmpty())
            return (pressed.x == x && pressed.y == y) || (offset.get(0)[0] == x && offset.get(0)[1] == y);
        return replaced.contains(edges.get(pack(x, y))) || redirected.contains(edges.get(pack(x, y)));
    }

    private boolean free(int pos) {
        return free(pos, false);
    }

    private boolean free(int pos, boolean pickup) {
        if (occupied.contains(pos) || !pickup && rim.contains(pos))
            return false;
        return clearance.computeIfAbsent(pos, p -> {
            int x = Point2.x(p), y = Point2.y(p);
            if (Vars.world.build(x, y) != null || !Build.validPlace(base.input.belt, Vars.player.team(), x, y, 0))
                return false;
            for (int d = 0; d < 4; d++)
                if (TransportNetwork.emits(Vars.world.build(near(p, d)), x, y, null))
                    return false;
            return true;
        });
    }

    // Route in a local window using the same stable path ordering as collection.
    private final class Window extends LayoutGrid {
        final int[] prev;
        final Set<Integer> forbidden = new HashSet<>();

        Window(int x, int y, int right, int top) {
            super(x - 1, y - 1, right - x + 3, top - y + 3, 1, 0);
            prev = new int[size];
            for (int j = 1; j < height - 1; j++)
                Arrays.fill(free, j * width + 1, j * width + width - 1, true);
        }

        int index(int p) {
            return (Point2.y(p) - bottom) * width + Point2.x(p) - left;
        }

        int world(int p) {
            return pack(x(p), y(p));
        }

        List<Integer> route(int from, int to, boolean building) {
            int start = index(from), goal = index(to);
            int left = building ? ConveyorEdit.this.target.left : x(goal),
                    bottom = building ? ConveyorEdit.this.target.bottom : y(goal);
            int side = building ? ConveyorEdit.this.target.size : 1;
            int end = RouteCoordination.path(this, start, 0, prev, false, p -> {
                int tile = world(p);
                return !forbidden.contains(tile) && ConveyorEdit.this.free(tile);
            }, p -> building ? ConveyorEdit.this.target.inside(x(p), y(p)) : p == goal,
                    p -> Math.max(0, Math.max(left - x(p), x(p) - left - side + 1))
                            + Math.max(0, Math.max(bottom - y(p), y(p) - bottom - side + 1)));
            if (end < 0)
                return null;
            var result = new ArrayList<Integer>();
            for (int p = end;; p = prev[p]) {
                result.add(world(p));
                if (p == start)
                    break;
            }
            Collections.reverse(result);
            return result;
        }
    }

    private String rejection;

    public String result() {
        return rejection != null ? rejection : target == null ? "started" : "valid";
    }

    private boolean reject(String reason) {
        rejection = reason;
        return false;
    }

    private boolean parallel(Link e) {
        return e.tx - e.x == origin.tx - origin.x && e.ty - e.y == origin.ty - origin.y;
    }

    public List<Link> segment() {
        List<Link> run = new ArrayList<>(replaced);
        int start = run.indexOf(origin), stop = start;
        if (start < 0)
            return Collections.emptyList();
        while (start > 0 && parallel(run.get(start - 1)))
            start--;
        while (stop + 1 < run.size() && parallel(run.get(stop + 1)))
            stop++;
        return run.subList(start, stop + 1);
    }

    private boolean line(List<Integer> tiles, int x, int y) {
        int p = tiles.get(tiles.size() - 1), cx = Point2.x(p), cy = Point2.y(p);
        if (x != cx && y != cy)
            return false;
        while (cx != x || cy != y) {
            cx += Integer.compare(x, cx);
            cy += Integer.compare(y, cy);
            int q = pack(cx, cy);
            if (tiles.size() > 1 && tiles.get(tiles.size() - 2) == q)
                tiles.remove(tiles.size() - 1);
            else if (tiles.contains(q))
                return false;
            else
                tiles.add(q);
        }
        return true;
    }

    private boolean slideFree(int pos) {
        return free(pos, local && handoff == null);
    }

    private List<Integer> slideRun(Delivery dest) {
        var straight = segment();
        if (straight.isEmpty())
            return null;
        Link a = straight.get(0), b = straight.get(straight.size() - 1);
        boolean vertical = origin.x == origin.tx;
        int dx = vertical ? dest.x - a.x : 0, dy = vertical ? 0 : dest.y - a.y;
        if (dx == 0 && dy == 0)
            return null;
        List<Integer> tiles = new ArrayList<>();
        tiles.add(key(first));
        for (Link e : replaced) {
            if (e == a && (!line(tiles, a.x + dx, a.y + dy) || !line(tiles, b.tx + dx, b.ty + dy)))
                return null;
            if ((!straight.contains(e) || e == b) && !line(tiles, e.tx, e.ty))
                return null;
        }
        if (tiles.size() < 2 || tiles.get(0) != key(first) || tiles.get(tiles.size() - 1) != next(last))
            return null;
        for (int i = 1; i < tiles.size() - 1; i++)
            if (!slideFree(tiles.get(i)))
                return null;
        for (Link e : replaced)
            if (rim.contains(key(e)) && !tiles.contains(key(e)))
                return null;
        return tiles;
    }

    // Retain both ends when obstacles prevent translating a whole straight.
    private List<Integer> bendSlide(Delivery dest) {
        var straight = segment();
        boolean vertical = origin.x == origin.tx;
        int offset = vertical ? dest.x - origin.x : dest.y - origin.y;
        if (offset == 0 || straight.isEmpty())
            return null;
        int pivot = straight.indexOf(origin);
        if (pivot < 0 || !slideFree(shift(origin, offset, vertical)))
            return null;
        int start = pivot, stop = pivot;
        // The shifted interval must contain the grabbed cross-section.
        while (start > 0 && slideFree(shift(straight.get(start - 1), offset, vertical)))
            start--;
        while (stop + 1 < straight.size() && slideFree(shift(straight.get(stop + 1), offset, vertical)))
            stop++;
        while (start <= pivot && !connector(straight.get(start), offset, vertical))
            start++;
        while (stop >= pivot && !connector(straight.get(stop), offset, vertical))
            stop--;
        if (start >= stop || start > pivot || stop < pivot)
            return null;
        List<Integer> tiles = new ArrayList<>();
        tiles.add(key(first));
        for (Link e : replaced) {
            if (e == straight.get(start)) {
                int a = shift(e, offset, vertical), b = shift(straight.get(stop), offset, vertical);
                if (!line(tiles, Point2.x(a), Point2.y(a)) || !line(tiles, Point2.x(b), Point2.y(b)))
                    return null;
            }
            if (e == straight.get(stop) && !line(tiles, e.x, e.y))
                return null;
            int index = straight.indexOf(e);
            if ((index < start || index >= stop) && !line(tiles, e.tx, e.ty))
                return null;
        }
        for (int i = 1; i + 1 < tiles.size(); i++)
            if (!slideFree(tiles.get(i)) && !replaced.contains(edges.get(tiles.get(i))))
                return null;
        return tiles;
    }

    private int shift(Link e, int delta, boolean vertical) {
        return pack(e.x + (vertical ? delta : 0), e.y + (vertical ? 0 : delta));
    }

    private boolean connector(Link e, int offset, boolean vertical) {
        for (int i = offset; i != 0; i -= Integer.signum(offset))
            if (!slideFree(shift(e, i, vertical)))
                return false;
        return true;
    }

    // Splice from the nearest eligible part of the old line. Keep the opposite
    // end intact and forbid doubling back through the retained portion.
    private List<Integer> reconnect(Window w, int cursor, boolean reverse, boolean building) {
        var order = new ArrayList<>(replaced);
        if (reverse)
            Collections.reverse(order);
        int best = Integer.MAX_VALUE, at = 0;
        for (int i = 0; i < order.size(); i++) {
            Link e = order.get(i);
            int dist = Math.abs(e.x - Point2.x(cursor)) + Math.abs(e.y - Point2.y(cursor));
            if (e.x <= w.left || e.y <= w.bottom || e.x >= w.left + w.width - 1 || e.y >= w.bottom + w.height - 1
                    || w.forbidden.contains(key(e)))
                continue;
            if (dist < best) {
                at = i;
                best = dist;
            }
        }
        if (best == Integer.MAX_VALUE)
            return null;
        var keep = new ArrayList<Integer>();
        for (int i = 0; i < at; i++)
            keep.add(key(order.get(i)));
        w.forbidden.addAll(keep);
        var leg = key(order.get(at)) == cursor ? new ArrayList<>(Collections.singletonList(cursor))
                : w.route(key(order.get(at)), cursor, building);
        w.forbidden.removeAll(keep);
        if (leg == null)
            return null;
        keep.addAll(leg);
        if (reverse)
            Collections.reverse(keep);
        return keep;
    }

    public boolean changesManual() {
        if (base.manual.isEmpty() || path.isEmpty() || branch || !endpoint && handoff == null)
            return false;
        var unchanged = new HashSet<Integer>();
        for (var a : path) {
            int p = pack(a[0], a[1]);
            var e = edges.get(p);
            if (e != null && next(e) == pack(a[2], a[3]))
                unchanged.add(p);
        }
        for (int p : base.manual)
            if (p != key(origin) && (replaced.contains(edges.get(p)) || redirected.contains(edges.get(p)))
                    && !unchanged.contains(p))
                return true;
        return false;
    }

    private final Set<Link> redirected = new LinkedHashSet<>();

    // Reverse the path from the chosen feeder to its original merge. Side feeds
    // still reach the same output, and only its delivery suffix needs routing.
    private boolean moveUpstream(Link pick) {
        if (first != origin)
            return reject("protected-anchor");
        var graph = base.graph();
        var run = new ArrayList<int[]>();
        for (Link e = pick; e != origin; e = edges.get(next(e))) {
            if (e == null || !graph.collection.contains(e) || e.kind != 0 || !redirected.add(e)
                    || base.devices.containsKey(key(e)) || Vars.world.build(e.x, e.y) != null)
                return reject("protected-anchor");
            run.add(new int[] { e.tx, e.ty, e.x, e.y, 0, 0 });
        }
        Collections.reverse(run);
        Link anchor = edges.get(next(last));
        if (anchor == null || anchor.kind != 0 || base.devices.containsKey(key(anchor))
                || base.devices.containsKey(key(origin)))
            return reject("protected-anchor");
        var receiver = Vars.world.build(anchor.tx, anchor.ty);
        boolean flexible = receiver instanceof mindustry.world.blocks.storage.CoreBlock.CoreBuild
                && anchor.kind == 0 && !fixed.contains(key(anchor)) && base.destination == null
                && !base.assignments.containsKey(key(origin)) && !base.terminals.containsKey(key(anchor));
        if (flexible && base.manual.isEmpty()) {
            for (int d = 0; d < 4; d++) {
                int at = key(pick);
                for (int n = 0; n <= replaced.size() + 1; n++) {
                    int q = near(at, d);
                    if (Vars.world.build(q) == receiver) {
                        redirected.add(anchor);
                        for (int v = key(pick); v != q; v = near(v, d)) {
                            int w = near(v, d);
                            run.add(new int[] { Point2.x(v), Point2.y(v), Point2.x(w), Point2.y(w), w == q ? 1 : 0,
                                    0 });
                        }
                        path = Collections.unmodifiableList(run);
                        return true;
                    }
                    if (q == key(origin) || (!free(q) && q != key(anchor)))
                        break;
                    at = q;
                }
            }
        }
        int x = pick.x, y = pick.y;
        var w = new Window(Math.min(x, anchor.x) - 2, Math.min(y, anchor.y) - 2,
                Math.max(x, anchor.x) + 2, Math.max(y, anchor.y) + 2);
        w.forbidden.add(key(origin));
        var leg = reconnect(w, key(pick), true, false);
        if (leg != null)
            leg.add(key(anchor));
        else
            leg = w.route(key(pick), key(anchor), false);
        if (leg == null)
            return reject("waypoint-unreachable");
        for (int i = 1; i < leg.size(); i++) {
            int v = leg.get(i - 1), q = leg.get(i);
            run.add(new int[] { Point2.x(v), Point2.y(v), Point2.x(q), Point2.y(q), 0, 0 });
        }
        path = Collections.unmodifiableList(run);
        return true;
    }

    // When dragging a corner output backwards along its discharge axis, slide
    // its single feeder and keep the original downstream run intact.
    private boolean slideInlet(Delivery dest) {
        Link feed = incoming.get(key(origin));
        if (feed == null || fixed.contains(key(feed)) || rim.contains(key(feed))
                || !base.graph().collection.contains(feed)
                || (feed.x == feed.tx) == (origin.x == origin.tx)
                || (origin.x == origin.tx ? dest.x != origin.x : dest.y != origin.y))
            return false;
        for (Link e : edges.values())
            if (e != feed && next(e) == key(origin))
                return false;
        var inlet = new ConveyorEdit(base, feed, false, false, null, Collections.emptyList());
        if (inlet.last != feed)
            return false;
        var tiles = inlet.slideRun(dest);
        if (tiles == null || tiles.size() < 3 || tiles.get(tiles.size() - 2) != pack(dest.x, dest.y))
            return false;
        redirected.addAll(inlet.replaced);
        var run = new ArrayList<int[]>();
        for (int i = 1; i < tiles.size(); i++) {
            int p = tiles.get(i - 1), q = tiles.get(i);
            run.add(new int[] { Point2.x(p), Point2.y(p), Point2.x(q), Point2.y(q), 0, 0 });
        }
        for (Link e : replaced)
            run.add(new int[] { e.x, e.y, e.tx, e.ty, 0, 0 });
        path = Collections.unmodifiableList(run);
        return true;
    }

    public boolean preview(Delivery dest) {
        if (version == mod.HeatmapGenerator.changeVersion() && Objects.equals(dest, target))
            return !path.isEmpty();
        researchHint = null;
        redirected.clear();
        rejection = null;
        target = dest;
        path = Collections.emptyList();
        devices = Collections.emptyList();
        if (dest == null || version != mod.HeatmapGenerator.changeVersion()
                || dest.rotation < 0 && dest.building == null)
            return reject("invalid-target");
        int from = key(first), cursor = pack(dest.x, dest.y), end = next(last);
        boolean moving = endpoint || branch;
        if (handoff != null && cursor != key(origin) && base.graph().collection.contains(edges.get(cursor)))
            return moveUpstream(edges.get(cursor));
        if (cursor == key(origin)
                || (!moving && (dest.building != null || handoff == null && fixed.contains(key(origin))
                        || !edges.containsKey(end))))
            return reject("protected-anchor");
        if (moving && !dest.valid(MiningDemand.item(base.graph().resource), base.input.belt))
            return reject("invalid-discharge");
        boolean shifting = slide && !moving && handoff == null;
        if (shifting && rim.contains(key(origin)))
            return reject("active-pickup");
        if (slide && handoff != null && !occupied.contains(cursor) && slideInlet(dest))
            return true;
        if (!shifting && dest.rotation >= 0 && (!free(cursor) || cursor == from || !moving && cursor == end))
            return reject("occupied-waypoint");
        if (branch && (!edges.containsKey(next(origin)) || base.parkedLinks().contains(key(origin))))
            return reject("inactive-or-terminal");
        if (endpoint && (fixed.contains(key(origin))))
            return reject("fixed-end");
        int x = Point2.x(from), y = Point2.y(from), ex = moving ? dest.x : Point2.x(end),
                ey = moving ? dest.y : Point2.y(end);
        int margin = Math.max(10, dest.size + 1);
        int left = Math.max(0, Math.min(x, Math.min(ex, dest.x)) - margin),
                bottom = Math.max(0, Math.min(y, Math.min(ey, dest.y)) - margin);
        int right = Math.min(Vars.world.width() - 1, Math.max(x, Math.max(ex, dest.x)) + margin),
                top = Math.min(Vars.world.height() - 1, Math.max(y, Math.max(ey, dest.y)) + margin);
        // Snap window dimensions to a tile grid so adjacent pointer events reuse
        // buffers.
        left = left / 16 * 16;
        bottom = bottom / 16 * 16;
        right = Math.min(Vars.world.width() - 1, right | 15);
        top = Math.min(Vars.world.height() - 1, top | 15);
        if (window == null || window.left != left - 1 || window.bottom != bottom - 1 || window.width != right - left + 3
                || window.height != top - bottom + 3)
            window = new Window(left, bottom, right, top);
        var w = window;
        w.forbidden.clear();
        if (moving && dest.building == null) {
            int forward = pack(dest.tx(), dest.ty());
            if (forward == from || occupied.contains(forward) || rim.contains(forward))
                return reject("blocked-discharge");
            w.forbidden.add(forward);
        }
        // Keep the new branch from curling back into its own splitter.
        if (branch && sideConflict(from))
            return reject("splitter-neighbor");
        List<Integer> tiles;
        if (shifting) {
            tiles = slideRun(dest);
            if (tiles == null)
                tiles = bendSlide(dest);
            if (tiles == null)
                return reject("blocked-slide");
        } else if (moving) {
            tiles = endpoint ? reconnect(w, cursor, false, dest.rotation < 0) : null;
            if (tiles == null)
                tiles = w.route(from, cursor, dest.rotation < 0);
            if (tiles == null)
                return reject("no-route");
            if (dest.rotation >= 0)
                tiles.add(pack(dest.tx(), dest.ty()));
            if (branch && tiles.size() < 3)
                return reject("short-branch");
        } else {
            // Try both leg orders. Never revisit a tile or fold back at the waypoint.
            tiles = null;
            if (handoff != null && first == origin) {
                w.forbidden.add(from);
                tiles = reconnect(w, cursor, true, false);
                if (tiles != null) {
                    tiles.add(end);
                    w.forbidden.clear();
                    w.forbidden.addAll(tiles);
                    var head = w.route(from, cursor, false);
                    if (head == null)
                        tiles = null;
                    else
                        tiles.addAll(0, head.subList(0, head.size() - 1));
                }
            }
            for (int pass = 0, tries = tiles == null ? 2 : 0; pass < tries; pass++) {
                w.forbidden.clear();
                int a = pass == 0 ? from : end, b = pass == 0 ? end : from;
                w.forbidden.add(b);
                var leg = w.route(a, cursor, false);
                if (leg == null)
                    continue;
                w.forbidden.clear();
                w.forbidden.addAll(leg);
                var tail = w.route(cursor, b, false);
                if (tail == null)
                    continue;
                leg.addAll(tail.subList(1, tail.size()));
                if (pass == 1)
                    Collections.reverse(leg);
                if (tiles == null || leg.size() < tiles.size())
                    tiles = leg;
            }
            if (tiles == null)
                return reject("waypoint-unreachable");
            // Junctions and priority blocks depend on the incoming direction.
            if ((edges.get(end).kind != 0 || base.devices.containsKey(end)) && tiles.get(tiles.size() - 2) != key(last))
                return reject("protected-approach");
        }
        if (branch) {
            for (int i = 2; i < tiles.size(); i++)
                if (Math.abs(Point2.x(tiles.get(i)) - origin.x) + Math.abs(Point2.y(tiles.get(i)) - origin.y) == 1)
                    return reject("splitter-loop");
            var available = new ArrayList<Block>();
            var feed = incoming.get(from);
            for (Block block : splitters()) {
                if (!MiningDemand.available(block)
                        || !Build.validPlace(block, Vars.player.team(), origin.x, origin.y, 0))
                    continue;
                if (base.devices.containsKey(from)) {
                    if (base.devices.get(from) == block)
                        available.add(block);
                    continue;
                }
                if (block != Blocks.router
                        && (feed == null || feed.kind != 0 || rim.contains(from) || fixed.contains(from)))
                    continue;
                available.add(block);
            }
            if (available.isEmpty())
                return reject("no-available-device");
            devices = Collections.unmodifiableList(available);
        }
        var result = new ArrayList<int[]>();
        for (int i = 0; i < tiles.size() - 1; i++) {
            int p = tiles.get(i), n = tiles.get(i + 1);
            result.add(new int[] { Point2.x(p), Point2.y(p), Point2.x(n), Point2.y(n),
                    moving && i + 2 == tiles.size() ? 1 : 0, 0 });
        }
        if (endpoint && dest.rotation >= 0 && !Blocks.junction.unlockedNowHost()
                && Blocks.junction.environmentBuildable() && !Blocks.junction.isBanned()
                && tiles.size() > Math.abs(x - ex) + Math.abs(y - ey) + 2) {
            // Compare short orthogonal alternatives only after a legal route is ready.
            for (boolean horizontal : new boolean[] { true, false }) {
                List<Integer> candidate = new ArrayList<>();
                candidate.add(from);
                if (!line(candidate, horizontal ? ex : x, horizontal ? y : ey)
                        || !line(candidate, ex, ey))
                    continue;
                int crossings = 0;
                for (int i = 1; i < candidate.size() - 1; i++) {
                    int p = candidate.get(i);
                    if (free(p))
                        continue;
                    Link cross = edges.get(p), input = incoming.get(p);
                    if (cross == null || input == null || cross.kind != 0 || fixed.contains(p)
                            || rim.contains(p) || !edges.containsKey(next(cross))
                            || cross.tx - input.x != 2 * (cross.tx - cross.x)
                            || cross.ty - input.y != 2 * (cross.ty - cross.y)
                            || candidate.get(i + 1) - p != p - candidate.get(i - 1)
                            || (cross.x == cross.tx) == (Point2.x(candidate.get(i + 1)) == cross.x)) {
                        crossings = -1;
                        break;
                    }
                    crossings++;
                }
                if (crossings > 0) {
                    researchHint = "Junction research may shorten this crossing";
                    break;
                }
            }
        }
        path = Collections.unmodifiableList(result);
        return true;
    }

    public mindustry.type.Item filter;

    public MiningLayout finish(Block device) {
        if (!current() || path.isEmpty() || (branch ? !devices.contains(device) : device != null))
            return null;
        var m = draft.copy();
        m.handEdited = true;
        m.strategy = branch ? "Branch" : "Rerouted";
        var removedLinks = new LinkedHashSet<>(replaced);
        removedLinks.addAll(redirected);
        var manual = new LinkedHashSet<>(base.manual);
        for (var e : removedLinks)
            manual.remove(key(e));
        for (var a : path) {
            int p = pack(a[0], a[1]);
            var old = edges.get(p);
            if (old == null || next(old) != pack(a[2], a[3]) || base.manual.contains(p))
                manual.add(p);
        }
        m.manual = Collections.unmodifiableSet(manual);
        m.links.removeIf(a -> removedLinks.contains(edges.get(pack(a[0], a[1]))));
        var run = new ArrayList<Link>();
        if (branch) {
            var forks = new LinkedHashMap<>(base.forks);
            var devices = new LinkedHashMap<>(base.devices);
            var sides = new ArrayList<>(forks.getOrDefault(key(origin), Collections.emptyList()));
            sides.add(pack(path.get(0)[2], path.get(0)[3]));
            forks.put(key(origin), Collections.unmodifiableList(sides));
            if (filter != null && device instanceof mindustry.world.blocks.distribution.Sorter) {
                var filters = new LinkedHashMap<>(base.filters);
                filters.put(key(origin), filter);
                m.filters = Collections.unmodifiableMap(filters);
            }
            devices.put(key(origin), device);
            m.forks = Collections.unmodifiableMap(forks);
            m.devices = Collections.unmodifiableMap(devices);
        }
        for (int[] a : path.subList(branch ? 1 : 0, path.size())) {
            run.add(new Link(a[0], a[1], a[2], a[3], 0, branch ? 0 : origin.flow, origin.capacity));
            m.links.add(a);
        }
        if (branch || endpoint) {
            var targets = new LinkedHashMap<>(base.terminals);
            if (endpoint)
                targets.remove(key(origin));
            targets.put(key(run.get(run.size() - 1)), target);
            m.terminals = Collections.unmodifiableMap(targets);
        }
        if (handoff != null) {
            int index = 0;
            while (index < run.size() && key(run.get(index)) != pack(target.x, target.y))
                index++;
            if (index == run.size())
                return null;
            var assignments = new LinkedHashMap<>(base.assignments);
            if (assignments.containsKey(key(origin)))
                assignments.put(key(run.get(index)), assignments.remove(key(origin)));
            m.assignments = Collections.unmodifiableMap(assignments);
            m.replaceGraph(base.graph().relocate(handoff, removedLinks, run, index));
        } else
            m.replaceGraph(draft.graph().splice(replaced, run, local,
                    branch ? origin : null));
        if (local && slide)
            m.replaceGraph(m.graph().withPickups(run, m.input));
        return rebuild(m);
    }

    /** Delete only an explicitly added leaf. Keep the parent and sibling routes. */
    public static MiningLayout removeBranch(MiningLayout base, int x, int y) {
        int terminal = pack(x, y);
        if (!base.terminals.containsKey(terminal) || base.describe == null)
            return null;
        var edges = new HashMap<Integer, Link>();
        for (var e : base.graph().delivery)
            edges.put(key(e), e);
        for (var entry : base.forks.entrySet())
            for (int side : entry.getValue()) {
                var removed = new LinkedHashSet<Link>();
                for (var e = edges.get(side); e != null && e.kind == 0 && removed.add(e); e = edges.get(next(e))) {
                    if (Vars.world.build(e.x, e.y) != null)
                        break;
                    if (key(e) != terminal)
                        continue;
                    var m = base.copy();
                    var branches = new LinkedHashMap<>(base.forks);
                    var remaining = new ArrayList<>(entry.getValue());
                    remaining.remove(Integer.valueOf(side));
                    if (remaining.isEmpty())
                        branches.remove(entry.getKey());
                    else
                        branches.put(entry.getKey(), Collections.unmodifiableList(remaining));
                    m.forks = Collections.unmodifiableMap(branches);
                    var targets = new LinkedHashMap<>(base.terminals);
                    targets.remove(terminal);
                    m.terminals = Collections.unmodifiableMap(targets);
                    m.links.removeIf(a -> removed.contains(edges.get(pack(a[0], a[1]))));
                    m.replaceGraph(base.graph().splice(removed, Collections.emptyList(), false, null));
                    m.handEdited = true;
                    return rebuild(m);
                }
            }
        return null;
    }

    private static MiningLayout rebuild(MiningLayout m) {
        m.plan = m.describe.apply(m);
        if (m.deliveryOnly)
            m.plan = m.plan.deliveryOnly(m.graph());
        else if (m.transport)
            m.plan = m.plan.transportOnly();
        m.cost = m.plan.remainingCost();
        return m;
    }
}
