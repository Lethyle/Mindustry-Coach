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
    // The corner tile can differ from the link chosen by the drag axis.
    private Link grab;

    public Link grab() {
        return grab == null ? pressed : grab;
    }

    public void grabFrom(ConveyorEdit start) {
        grab = start.pressed;
    }

    private final MiningLayout draft;
    private final List<int[]> offset;
    public final boolean branch, endpoint;
    private final long version = mod.HeatmapGenerator.changeVersion();
    private final Map<Integer, Link> edges = new HashMap<>(), incoming = new HashMap<>();
    private final Set<Integer> fixed = new HashSet<>(), rim = new HashSet<>(), occupied = new HashSet<>();
    private final Set<Integer> producers = new HashSet<>();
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
            case "unsafe-junction":
                return "Junction needs a clear, straight crossing";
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
                return restricted ? "Corners blocked. Release Shift to simplify"
                        : "Segment blocked. Hold Alt to route through cursor";
            default:
                return branch ? "No clear branch from this belt" : "No clear route through that tile";
        }
    }

    public String researchHint;
    public boolean slide, restricted;

    public Link corner() {
        var before = incoming.get(key(origin));
        if (branch || endpoint || output() || fixed.contains(key(origin)) || rim.contains(key(origin))
                || before == null || !replaced.contains(before) || rim.contains(key(before))
                || before.kind != 0 || (before.x == before.tx) == (origin.x == origin.tx))
            return null;
        return before;
    }

    public List<Link> highlight() {
        var before = corner();
        var both = new ArrayList<>(segment());
        // A link owns its start tile. Include the turn at its other end too.
        if (!both.isEmpty()) {
            Link end = edges.get(next(both.get(both.size() - 1)));
            if (end != null && end.kind == 0 && !fixed.contains(key(end)))
                both.add(end);
        }
        while (before != null && replaced.contains(before) && (before.x == before.tx) != (origin.x == origin.tx)) {
            both.add(before);
            before = incoming.get(key(before));
        }
        return both;
    }

    public boolean unchanged() {
        return "unchanged".equals(rejection);
    }

    public boolean sliding() {
        return slide && !branch && !endpoint && handoff == null;
    }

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
                    producers.add(p);
                    for (int d = 0; d < 4; d++)
                        rim.add(near(p, d));
                }
        // Keep a protective junction's unused outlet empty on later edits.
        for (Link link : edges.values()) {
            if (link.kind != 2)
                continue;
            int side = link.x == link.tx ? 0 : 1;
            for (int d = side; d < 4; d += 2) {
                int opposite = near(key(link), (d + 2) % 4);
                if (!edges.containsKey(opposite) && emitsInto(key(link), d))
                    occupied.add(opposite);
            }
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
        splice();
    }

    private void splice() {
        var graph = draft.graph();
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

    public boolean retained(int[] step) {
        return retained.contains(pack(step[0], step[1]));
    }

    private boolean sameLink(int[] step) {
        Link e = edges.get(pack(step[0], step[1]));
        return e != null && e.tx == step[2] && e.ty == step[3] && e.kind == step[5];
    }

    public boolean replaced(int x, int y) {
        if (!offset.isEmpty())
            return (pressed.x == x && pressed.y == y) || (offset.get(0)[0] == x && offset.get(0)[1] == y);
        int pos = pack(x, y);
        return (replaced.contains(edges.get(pos)) || redirected.contains(edges.get(pos))) && !retained.contains(pos);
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

        final boolean canCross = MiningDemand.available(Blocks.junction);

        final Set<Integer> checked = new HashSet<>();

        boolean passable(int tile) {
            if (ConveyorEdit.this.free(tile))
                return true;
            if (!canCross)
                return false;
            int p = index(tile);
            if (checked.add(tile)) {
                int cell = slideCell(tile, false, true);
                axis[p] = cell == SegmentSlide.ALONG ? 1 : cell == SegmentSlide.ACROSS ? width : 0;
                junction[p] = axis[p] > 0;
                protectedTiles[p] = junction[p];
            }
            return junction[p];
        }

        boolean crossing(int tile) {
            int x = Point2.x(tile) - left, y = Point2.y(tile) - bottom;
            return x > 0 && y > 0 && x < width - 1 && y < height - 1 && junction[index(tile)];
        }

        List<Integer> route(int from, int to, boolean building) {
            int start = index(from), goal = index(to);
            int left = building ? ConveyorEdit.this.target.left : x(goal),
                    bottom = building ? ConveyorEdit.this.target.bottom : y(goal);
            int side = building ? ConveyorEdit.this.target.size : 1;
            int end = RouteCoordination.path(this, start, 0, prev, false, p -> {
                int tile = world(p);
                return !forbidden.contains(tile) && passable(tile);
            }, p -> building ? ConveyorEdit.this.target.inside(x(p), y(p)) : p == goal,
                    p -> Math.max(0, Math.max(left - x(p), x(p) - left - side + 1))
                            + Math.max(0, Math.max(bottom - y(p), y(p) - bottom - side + 1)),
                    null, true);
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

    // Only expand across unbuilt isolation junctions on this same straight.
    // A real crossing, merge or device always stays anchored.
    private void includeIsolation() {
        if (local || !sliding() || restricted)
            return;
        boolean changed = false;
        for (boolean upstream : new boolean[] { true, false }) {
            Link e = origin;
            while (true) {
                e = upstream ? incoming.get(key(e)) : edges.get(next(e));
                if (e == null || !parallel(e) || !draft.graph().delivery.contains(e))
                    break;
                int p = key(e);
                if (!fixed.contains(p))
                    continue;
                if (e.kind != 2 || !base.manual.contains(p) || Vars.world.build(p) != null
                        || base.devices.containsKey(p) || rim.contains(p))
                    break;
                int side = e.x == e.tx ? 0 : 1;
                if (!emitsInto(p, side) && !emitsInto(p, side + 2))
                    break;
                if (edges.containsKey(near(p, side)) || edges.containsKey(near(p, side + 2)))
                    break;
                fixed.remove(p);
                changed = true;
            }
        }
        if (changed) {
            replaced.clear();
            splice();
        }
    }

    private boolean slideFree(int pos) {
        return free(pos, local && handoff == null);
    }

    // Absorb a neighbouring parallel run only once its connecting leg
    // has shrunk to zero. Stop at a reversal or an untouched outer bend.
    private Link extend(Link edge, boolean upstream, boolean vertical, int target) {
        Link result = edge, outer = edge;
        int start = vertical ? edge.x : edge.y;
        int sign = Integer.signum(target - start);
        int limit = Math.abs(target - start), furthest = 0;
        // A short reverse step at the core can lead back into the same
        // staircase. Look past it, but never cross a return leg or a merge.
        Link e = edge;
        for (int i = 0; i < replaced.size(); i++) {
            e = upstream ? incoming.get(key(e)) : edges.get(next(e));
            if (e == null || !replaced.contains(e))
                break;
            if ((e.x == e.tx) != vertical)
                continue;
            if (!parallel(e))
                break;
            int depth = ((vertical ? e.x : e.y) - start) * sign;
            if (depth > limit || depth < furthest && furthest > 0)
                return result;
            outer = e;
            if (depth >= furthest) {
                furthest = depth;
                result = e;
            }
        }
        // If the far connector continues away from the mouse, it can
        // lengthen directly instead of retaining intermediate little steps.
        int anchor = upstream ? (vertical ? first.x : first.y) : (vertical ? last.tx : last.ty);
        int other = vertical ? outer.x : outer.y;
        return (anchor - other) * sign < 0 && (other - start) * sign < 0 ? outer : result;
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
        if (sliding() && !restricted) {
            int at = vertical ? dest.x : dest.y;
            Link head = extend(a, true, vertical, at), tail = extend(b, false, vertical, at);
            if (head != a || tail != b) {
                var joined = joinSlide(head, tail, Arrays.asList(pack(vertical ? at : head.x, vertical ? head.y : at),
                        pack(vertical ? at : tail.tx, vertical ? tail.ty : at), next(tail)),
                        MiningDemand.available(Blocks.junction));
                if (joined != null)
                    return joined;
                // Keep the entire swept staircase when one end hits terrain.
                // The old single-leg fallback produced a long hairpin here.
                int baseLine = vertical ? a.x : a.y;
                int left = vertical ? head.x : head.y, right = vertical ? tail.tx : tail.ty;
                baseLine = at < baseLine ? Math.max(baseLine, Math.max(left, right))
                        : Math.min(baseLine, Math.min(left, right));
                int length = Math.abs(vertical ? tail.ty - head.y : tail.tx - head.x);
                int startDepth = Math.abs((vertical ? head.x : head.y) - baseLine);
                int endDepth = Math.abs((vertical ? tail.tx : tail.ty) - baseLine);
                for (int pass = MiningDemand.available(Blocks.junction) ? 1 : 0; pass >= 0; pass--) {
                    boolean cross = pass == 1;
                    var strip = new SegmentSlide(vertical ? baseLine : head.x, vertical ? head.y : baseLine,
                            a.tx - a.x, a.ty - a.y, length, at - baseLine,
                            p -> slideCell(p, vertical, cross), startDepth, endDepth, false);
                    var path = strip.route();
                    if (path != null && (joined = joinSlide(head, tail, path, cross)) != null)
                        return joined;
                }
            }
        }
        return joinSlide(a, b, Arrays.asList(pack(a.x + dx, a.y + dy), pack(b.tx + dx, b.ty + dy), next(b)), false);
    }

    private boolean emitsInto(int pos, int d) {
        int from = near(pos, d);
        return producers.contains(from)
                || TransportNetwork.emits(Vars.world.build(from), Point2.x(pos), Point2.y(pos), null);
    }

    // Classify a blocked tile separately from the empty safety buffer around
    // a producer. Only the latter can be reclaimed after passing the producer.
    private int slideCell(int pos, boolean vertical, boolean allowJunction) {
        if (slideFree(pos))
            return SegmentSlide.OPEN;
        if (occupied.contains(pos))
            return SegmentSlide.WALL;
        int x = Point2.x(pos), y = Point2.y(pos);
        var team = Vars.player.team();
        var live = Vars.world.build(pos);
        if (live != null) {
            if (!allowJunction || rim.contains(pos) || !PlacementRules.crossable(live, team, base.input.belt))
                return SegmentSlide.WALL;
            return (live.rotation % 2 == 0) == vertical ? SegmentSlide.ALONG : SegmentSlide.ACROSS;
        }
        if (!Build.validPlace(base.input.belt, team, x, y, 0))
            return SegmentSlide.WALL;
        if (!allowJunction || !Build.validPlace(Blocks.junction, team, x, y, 0))
            return SegmentSlide.CLEARANCE;

        // A junction can accept a producer's item if there is ANY building
        // opposite it, even one that will never consume the item.
        for (int d = 0; d < 4; d++) {
            if (!emitsInto(pos, d))
                continue;
            int opposite = near(pos, (d + 2) % 4);
            if (occupied.contains(opposite) || Vars.world.build(opposite) != null)
                return SegmentSlide.CLEARANCE;
            return (d % 2 == 0) == vertical ? SegmentSlide.ALONG : SegmentSlide.ACROSS;
        }
        return SegmentSlide.CLEARANCE;
    }

    private final Set<Integer> junctions = new HashSet<>(), retained = new HashSet<>();

    private List<Integer> bendSlide(Delivery dest, boolean allowJunction) {
        var straight = segment();
        if (straight.isEmpty())
            return null;
        Link a = straight.get(0), b = straight.get(straight.size() - 1);
        boolean vertical = a.x == a.tx;
        int delta = vertical ? dest.x - a.x : dest.y - a.y;
        var strip = new SegmentSlide(a.x, a.y, a.tx - a.x, a.ty - a.y, straight.size(), delta,
                p -> slideCell(p, vertical, allowJunction));
        int column = (grab().x - a.x) * (a.tx - a.x) + (grab().y - a.y) * (a.ty - a.y);
        var shifted = sliding() ? strip.route(column) : strip.route();
        return shifted == null ? null : joinSlide(a, b, shifted, allowJunction);
    }

    // Both the rigid translation and the obstacle-aware route splice into
    // the same anchors. Collapse overlapping return legs before validation.
    private List<Integer> joinSlide(Link a, Link b, List<Integer> shifted, boolean allowJunction) {
        boolean vertical = a.x == a.tx;
        List<Integer> tiles = new ArrayList<>();
        tiles.add(key(first));
        boolean inside = false;
        for (Link e : replaced) {
            if (e == a) {
                inside = true;
                for (int p : shifted)
                    if (!line(tiles, Point2.x(p), Point2.y(p)))
                        return null;
            }
            if (!inside && !line(tiles, e.tx, e.ty))
                return null;
            if (e == b)
                inside = false;
        }
        if (tiles.size() < 2 || tiles.get(0) != key(first) || tiles.get(tiles.size() - 1) != next(last))
            return null;
        var anchor = edges.get(next(last));
        if (anchor != null && (anchor.kind != 0 || base.devices.containsKey(key(anchor)))
                && tiles.get(tiles.size() - 2) != key(last))
            return null;
        for (Link e : replaced)
            if (rim.contains(key(e)) && !tiles.contains(key(e)))
                return null;
        var protection = new HashSet<Integer>();
        for (int i = 1; i + 1 < tiles.size(); i++) {
            int p = tiles.get(i);
            Link old = edges.get(p);
            if (old != null && old.kind == 2 && replaced.contains(old)) {
                if (tiles.get(i + 1) != next(old) || tiles.get(i - 1) != p - (next(old) - p))
                    return null;
                protection.add(p);
                continue;
            }
            if (slideFree(p) || replaced.contains(edges.get(p)))
                continue;
            if (!allowJunction)
                return null;
            int prev = tiles.get(i - 1), after = tiles.get(i + 1);
            int kind = slideCell(p, vertical, allowJunction);
            if (after - p != p - prev || kind != ((Point2.x(p) == Point2.x(after)) == vertical
                    ? SegmentSlide.ALONG
                    : SegmentSlide.ACROSS))
                return null;
            int side = Point2.x(p) == Point2.x(after) ? 0 : 1;
            if (tiles.contains(near(p, side)) || tiles.contains(near(p, side + 2)))
                return null;
            protection.add(p);
        }
        junctions.addAll(protection);
        return tiles;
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

    // A handoff is a boundary between collection and delivery. Moving it
    // along an already connected run need not change any conveyor.
    private boolean relabel(Link pick) {
        if (pick == null || first != origin || pick.kind != 0 || base.devices.containsKey(key(pick))
                || base.graph().outputs.stream().anyMatch(port -> port.exit == pick))
            return false;
        var keep = new ArrayList<Link>();
        if (!replaced.contains(pick)) {
            var graph = base.graph();
            for (Link e = pick; e != origin; e = edges.get(next(e))) {
                if (e == null || !graph.collection.contains(e) || e.kind != 0 || keep.contains(e)
                        || Vars.world.build(key(e)) != null || base.devices.containsKey(key(e))
                        || e != pick && (fixed.contains(key(e)) || rim.contains(key(e))))
                    return false;
                keep.add(e);
            }
            if (rim.contains(key(origin)))
                return false;
            Link side = null;
            for (Link e : edges.values()) {
                if (next(e) != key(origin) || keep.contains(e))
                    continue;
                if (side != null || keep.size() != 1 || !parallel(pick) || parallel(e)
                        || fixed.contains(key(e)) || !graph.collection.contains(e))
                    return false;
                side = e;
            }
            // Slide a single side feeder into the new merge instead of
            // reversing the trunk and routing it around its former exit.
            if (side != null) {
                var inlet = new ConveyorEdit(base, side, false, false, null, Collections.emptyList());
                inlet.occupied.remove(key(pick));
                var tiles = inlet.slideRun(target);
                if (tiles == null || tiles.size() < 3 || tiles.get(tiles.size() - 2) != key(pick))
                    return false;
                redirected.addAll(inlet.replaced);
                redirected.add(pick);
                return joinInlet(tiles);
            }
            redirected.addAll(keep);
        }
        keep.addAll(replaced);
        var run = new ArrayList<int[]>();
        for (Link e : keep)
            run.add(new int[] { e.x, e.y, e.tx, e.ty, 0, e.kind });
        path = Collections.unmodifiableList(run);
        return true;
    }

    // Translate the first delivery leg with the merge. Extend the next
    // straight back to meet it, leaving the rest of the delivery intact.
    private List<int[]> translatedOutlet(Link pick) {
        int dx = pick.tx - pick.x, dy = pick.ty - pick.y;
        for (Link e : redirected)
            if (e.tx - e.x != dx || e.ty - e.y != dy)
                return null;
        Link e = origin;
        while (e != null && replaced.contains(e) && e.tx - e.x == dx && e.ty - e.y == dy)
            e = edges.get(next(e));
        if (e == null || !replaced.contains(e))
            return null;
        int ux = e.tx - e.x, uy = e.ty - e.y;
        if (ux * dx + uy * dy != 0)
            return null;
        int distance = 0;
        while (e != null && replaced.contains(e) && e.tx - e.x == ux && e.ty - e.y == uy) {
            distance++;
            e = edges.get(next(e));
        }
        if (e == null || !replaced.contains(e) || e.tx - e.x != dx || e.ty - e.y != dy)
            return null;
        var tiles = new ArrayList<Integer>();
        tiles.add(key(pick));
        if (!line(tiles, pick.x + distance * ux, pick.y + distance * uy) || !line(tiles, e.x, e.y))
            return null;
        var run = new ArrayList<int[]>();
        for (int i = 1; i < tiles.size(); i++) {
            int p = tiles.get(i - 1), q = tiles.get(i);
            if (i > 1 && (!free(p) || redirected.contains(edges.get(p)) || p == key(origin)))
                return null;
            run.add(new int[] { Point2.x(p), Point2.y(p), Point2.x(q), Point2.y(q), 0, 0 });
        }
        for (; e != null && replaced.contains(e); e = edges.get(next(e))) {
            if (tiles.contains(next(e)))
                return null;
            run.add(new int[] { e.x, e.y, e.tx, e.ty, 0, e.kind });
            if (e == last)
                return run;
        }
        return null;
    }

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
        var translated = translatedOutlet(pick);
        if (translated != null) {
            run.addAll(translated);
            path = Collections.unmodifiableList(run);
            return true;
        }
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
            run.add(new int[] { Point2.x(v), Point2.y(v), Point2.x(q), Point2.y(q), 0, w.crossing(v) ? 2 : 0 });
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
        if (tiles == null && MiningDemand.available(Blocks.junction))
            tiles = inlet.bendSlide(dest, true);
        junctions.addAll(inlet.junctions);
        if (tiles == null || tiles.size() < 3 || tiles.get(tiles.size() - 2) != pack(dest.x, dest.y))
            return false;
        redirected.addAll(inlet.replaced);
        return joinInlet(tiles);
    }

    private boolean joinInlet(List<Integer> tiles) {
        var run = new ArrayList<int[]>();
        for (int i = 1; i < tiles.size(); i++) {
            int p = tiles.get(i - 1), q = tiles.get(i);
            run.add(new int[] { Point2.x(p), Point2.y(p), Point2.x(q), Point2.y(q), 0, junctions.contains(p) ? 2 : 0 });
        }
        for (Link e : replaced)
            run.add(new int[] { e.x, e.y, e.tx, e.ty, 0, 0 });
        path = Collections.unmodifiableList(run);
        return true;
    }

    private Window routingWindow(Delivery dest, int x, int y, int ex, int ey) {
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
        window.forbidden.clear();
        return window;
    }

    public boolean preview(Delivery dest) {
        if (version == mod.HeatmapGenerator.changeVersion()) {
            if (Objects.equals(dest, target))
                return !path.isEmpty();
            // The longitudinal coordinate is only useful for diagnostics.
            if (sliding() && target != null && dest != null && target.building == null && dest.building == null
                    && target.rotation == dest.rotation
                    && (origin.x == origin.tx ? target.x == dest.x : target.y == dest.y)) {
                target = dest;
                return !path.isEmpty();
            }
        }
        researchHint = null;
        redirected.clear();
        junctions.clear();
        retained.clear();
        rejection = null;
        target = dest;
        path = Collections.emptyList();
        devices = Collections.emptyList();
        if (dest == null || version != mod.HeatmapGenerator.changeVersion()
                || dest.rotation < 0 && dest.building == null)
            return reject("invalid-target");
        includeIsolation();
        int from = key(first), cursor = pack(dest.x, dest.y), end = next(last);
        boolean moving = endpoint || branch;
        if (sliding() && (origin.x == origin.tx ? dest.x == origin.x : dest.y == origin.y))
            return reject("unchanged");
        if (handoff != null && cursor != key(origin) && relabel(edges.get(cursor)))
            return true;
        if (handoff != null && cursor != key(origin) && base.graph().collection.contains(edges.get(cursor)))
            return moveUpstream(edges.get(cursor));
        if (cursor == key(origin)
                || (!moving && (dest.building != null || handoff == null && fixed.contains(key(origin))
                        || !edges.containsKey(end))))
            return reject("protected-anchor");
        if (moving && !dest.valid(MiningDemand.item(base.graph().resource), base.input.belt))
            return reject("invalid-discharge");
        boolean shifting = sliding();
        if (shifting && rim.contains(key(origin)))
            return reject("active-pickup");
        if (slide && handoff != null && !occupied.contains(cursor) && slideInlet(dest))
            return true;
        int x = Point2.x(from), y = Point2.y(from), ex = moving ? dest.x : Point2.x(end),
                ey = moving ? dest.y : Point2.y(end);
        var w = shifting ? null : routingWindow(dest, x, y, ex, ey);
        if (!shifting && dest.rotation >= 0 && (!(moving || handoff != null ? free(cursor) : w.passable(cursor))
                || cursor == from || !moving && cursor == end))
            return reject("occupied-waypoint");
        if (branch && (!edges.containsKey(next(origin)) || base.parkedLinks().contains(key(origin))))
            return reject("inactive-or-terminal");
        if (endpoint && (fixed.contains(key(origin))))
            return reject("fixed-end");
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
            if (tiles == null && MiningDemand.available(Blocks.junction))
                tiles = bendSlide(dest, true);
            if (tiles == null)
                tiles = bendSlide(dest, false);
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
        if (!shifting)
            for (int i = 1; i + 1 < tiles.size(); i++) {
                int p = tiles.get(i);
                if (!w.crossing(p))
                    continue;
                int delta = tiles.get(i + 1) - p;
                int side = Point2.x(p) == Point2.x(tiles.get(i + 1)) ? 0 : 1;
                if (delta != p - tiles.get(i - 1) || tiles.contains(near(p, side)) || tiles.contains(near(p, side + 2)))
                    return reject("unsafe-junction");
                junctions.add(p);
            }
        var result = new ArrayList<int[]>();
        for (int i = 0; i < tiles.size() - 1; i++) {
            int p = tiles.get(i), n = tiles.get(i + 1);
            result.add(new int[] { Point2.x(p), Point2.y(p), Point2.x(n), Point2.y(n),
                    moving && i + 2 == tiles.size() ? 1 : 0, junctions.contains(p) ? 2 : 0 });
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
        if (shifting) {
            // Only the untouched prefix and suffix are outside the preview.
            int low = 0, high = result.size();
            while (low < high && sameLink(result.get(low)))
                low++;
            while (high > low && sameLink(result.get(high - 1)))
                high--;
            // A surviving feeder can now be part of the moved straight.
            // Highlight back to its first turn without changing those links.
            if (low < high) {
                int[] firstChanged = result.get(low);
                while (low > 0) {
                    int[] prev = result.get(low - 1);
                    if (prev[2] - prev[0] != firstChanged[2] - firstChanged[0]
                            || prev[3] - prev[1] != firstChanged[3] - firstChanged[1])
                        break;
                    low--;
                }
            }
            // The first retained corner has a new incoming face.
            if (high > 0 && high < result.size()) {
                int[] prev = result.get(high - 1);
                while (high < result.size()) {
                    int[] next = result.get(high++);
                    if (next[2] - next[0] != prev[2] - prev[0] || next[3] - next[1] != prev[3] - prev[1])
                        break;
                }
            }
            for (int i = 0; i < result.size(); i++)
                if (i < low || i >= high)
                    retained.add(pack(result.get(i)[0], result.get(i)[1]));
            if (retained.size() == replaced.size() && retained.size() == result.size())
                return reject("unchanged");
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
            run.add(new Link(a[0], a[1], a[2], a[3], a[5], branch ? 0 : origin.flow, origin.capacity));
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
