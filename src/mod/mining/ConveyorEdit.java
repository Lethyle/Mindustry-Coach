/*
 * Bind a belt gesture to its draft and validate the preview before committing a copy.
 *
 * Referenced by GameGUI, PlacementRenderer, EditGesture.
 * Uses SegmentEdit, CollectionEdit, BridgeMove, BeltSplice, EditRoutingWindow, EditCommit.
 */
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

    final MiningLayout draft;
    private final List<int[]> offset;
    public final boolean branch, endpoint, extending;
    private final long version = mod.HeatmapGenerator.changeVersion();
    final Map<Integer, Link> edges = new HashMap<>(), incoming = new HashMap<>();
    final Set<Integer> fixed = new HashSet<>(), rim = new HashSet<>(), occupied = new HashSet<>();
    private final Set<Integer> producers = new HashSet<>();
    final Set<Link> replaced = new LinkedHashSet<>();
    private final Map<Integer, Boolean> clearance = new HashMap<>();
    final boolean local;
    Link first, last;
    Link handoff, mergedAt;
    // The diamond marks a construction stage. The belt underneath can still move.
    ProductionGraph.Output crossed;
    Delivery target;
    private EditRoutingWindow window;
    List<int[]> path = Collections.emptyList();
    private List<Block> devices = Collections.emptyList();

    public static String branchHint() {
        return BranchDevices.branchHint();
    }

    public String explanation() {
        if (movingDevice())
            return "Choose a clear belt on the same conveyor line";
        if (bridge())
            return "No clear bridge connection here";
        return EditFeedback.explanation(result(), restricted, branch);
    }

    public String researchHint;
    public boolean slide, restricted;

    public Link corner() {
        var before = incoming.get(key(origin));
        if (branch || endpoint || output() || fixed.contains(key(origin)) || before == null
                || fixed.contains(key(before)) || before.kind != 0
                || (before.x == before.tx) == (origin.x == origin.tx))
            return null;
        return before;
    }

    public List<Link> highlight() {
        Link start = grab();
        int center = key(start);
        if (movingDevice())
            return Collections.singletonList(start);
        if (start.kind != 0 && !isolation(start) || base.devices.containsKey(center))
            return Collections.singletonList(start);
        // At a merge, the highlight includes every inlet even though the route stays
        // anchored.
        var run = new LinkedHashSet<Link>();
        run.add(start);
        boolean dragging = sliding() && target != null && !path.isEmpty() && !unchanged();
        for (int d = 0; d < 4; d++) {
            var end = highlightArm(run, start, d);
            if (dragging && end != start && !fixed.contains(center) && (d % 2 == 1) == (origin.x == origin.tx)) {
                highlightArm(run, end, (d + 1) % 4);
                highlightArm(run, end, (d + 3) % 4);
            }
        }
        return new ArrayList<>(run);
    }

    private Link highlightArm(Set<Link> run, Link start, int direction) {
        Link end = start;
        boolean downstream = next(start) == near(key(start), direction);
        while (true) {
            int p = near(key(end), direction);
            Link e = edges.get(p);
            if (e == null || fixed.contains(p) || (downstream ? next(end) != p : next(e) != key(end)) || !run.add(e))
                return end;
            end = e;
        }
    }

    public boolean unchanged() {
        return "unchanged".equals(rejection);
    }

    public boolean bridge() {
        return !extending && (origin.kind == 1 || origin.kind == 3);
    }

    public boolean sliding() {
        return !bridge() && !movingDevice() && slide && !branch && !endpoint && handoff == null;
    }

    public boolean movingDevice() {
        return !extending && !branch && base.devices.containsKey(key(origin));
    }

    public boolean onBelt(int x, int y) {
        return edges.containsKey(pack(x, y));
    }

    boolean joined;

    public boolean joining() {
        return joined;
    }

    public boolean pickDevice() {
        int pos = key(pressed);
        if ((!branch && !movingDevice()) || pressed != origin || !current() || base.parkedLinks().contains(pos))
            return false;
        devices = BranchEdit.choices(this, pressed);
        return !devices.isEmpty();
    }

    public MiningLayout finishDevice(Block block) {
        return current() && devices.contains(block) ? BranchEdit.configure(this, pressed, block) : null;
    }

    public boolean output() {
        return handoff != null;
    }

    public static ConveyorEdit begin(MiningLayout layout, int x, int y, boolean branch) {
        if (layout.describe == null || !layout.editable())
            return null;
        int pos = pack(x, y);
        // A queued or built handoff fixes the first tile and its output face.
        if (!branch && layout.reserved.contains(pos))
            for (var output : layout.graph().outputs) {
                var exit = output.exit;
                if (key(exit) == pos)
                    return new ConveyorEdit(layout, exit, false, true, null, Collections.emptyList());
            }
        if (QueueTiles.contains(pos) || Vars.world.build(x, y) != null)
            return null;
        for (var step : layout.plan.steps)
            if (step.x == x && step.y == y
                    && (step.block == layout.input.belt
                            || !branch && (step.block == Blocks.itemBridge || step.block == Blocks.junction)
                            || layout.devices.containsKey(pack(x, y)))
                    && step.output != null) {
                for (var group : Arrays.asList(layout.graph().delivery, layout.graph().collection))
                    for (Link e : group)
                        if (e.x == x && e.y == y
                                && (e.kind == 0 || !branch && (e.kind == 1 || e.kind == 2 || e.kind == 3)
                                        || layout.devices.containsKey(key(e)))) {
                            var edit = new ConveyorEdit(layout, e, branch, step.output.terminal, null,
                                    Collections.emptyList());
                            return e.kind == 2 && !edit.isolation(e) ? null : edit;
                        }
            }
        return null;
    }

    static int key(Link e) {
        return pack(e.x, e.y);
    }

    static int next(Link e) {
        return pack(e.tx, e.ty);
    }

    static int near(int p, int d) {
        return pack(Point2.x(p) + arc.math.geom.Geometry.d4x(d), Point2.y(p) + arc.math.geom.Geometry.d4y(d));
    }

    ConveyorEdit(MiningLayout layout, Link e, boolean split, boolean terminal, ConveyorEdit parent,
            List<int[]> offset) {
        base = parent == null ? layout : parent.base;
        pressed = parent == null ? e : parent.pressed;
        draft = layout;
        this.offset = offset;
        origin = first = last = e;
        branch = split;
        extending = !split && terminal && layout.reserved.contains(key(e));
        endpoint = extending || !split && terminal && !movingDevice();
        var graph = layout.graph();
        local = !branch && !extending && graph.collection.contains(origin);
        for (var group : Arrays.asList(graph.collection, graph.delivery))
            for (var link : group) {
                int p = key(link);
                edges.put(p, link);
                occupied.add(p);
                if (incoming.put(next(link), link) != null)
                    fixed.add(next(link));
                if (QueueTiles.contains(p) || link.kind != 0 && link.kind != 2 || base.devices.containsKey(p)
                        || Vars.world.build(link.x, link.y) != null)
                    fixed.add(p);
                if (link != origin && branch && link.kind == 3)
                    for (int d = 0; d < 4; d++)
                        occupied.add(near(p, d));
            }
        // Side outlets are anchored at the device but their first belt can turn.
        for (var fork : base.forks.entrySet())
            for (int side : fork.getValue()) {
                Link parentLink = edges.get(fork.getKey());
                if (parentLink != null && incoming.putIfAbsent(side, parentLink) != null)
                    fixed.add(side);
            }
        for (var out : graph.collectionEnds()) {
            if (out == origin && !bridge() && !split && !endpoint && !movingDevice() && layout.connected(origin)
                    && graph.delivery.contains(edges.get(next(origin))) && !layout.deliveryOnly)
                handoff = out;
            if (!split && !endpoint && !layout.deliveryOnly && out != origin && out.kind == 0
                    && !fixed.contains(key(out)) && layout.connected(out)
                    && graph.delivery.contains(edges.get(next(out))))
                continue;
            fixed.add(key(out));
            if (!extending || out != origin)
                occupied.add(next(out));
        }

        for (var drill : layout.drills)
            for (int i = 0; i < layout.drill.size; i++)
                for (int j = 0; j < layout.drill.size; j++) {
                    int p = pack(drill[0] + layout.drill.sizeOffset + i, drill[1] + layout.drill.sizeOffset + j);
                    occupied.add(p);
                    producers.add(p);
                    for (int d = 0; d < 4; d++)
                        rim.add(near(p, d));
                }
        var straight = new HashSet<Integer>();
        if (!split && !endpoint) {
            for (Link link = origin; link != null && parallel(link) && !fixed.contains(key(link))
                    && straight.add(key(link));)
                link = incoming.get(key(link));
            for (Link link = edges.get(next(origin)); link != null && parallel(link) && !fixed.contains(key(link))
                    && straight.add(key(link));)
                link = edges.get(next(link));
        }
        // Keep a protective junction's unused outlet empty on later edits.
        for (Link link : edges.values()) {
            if (link.kind != 2)
                continue;
            if (straight.contains(key(link)) && isolation(link))
                continue;
            fixed.add(key(link));
            int side = link.x == link.tx ? 0 : 1;
            for (int d = side; d < 4; d += 2) {
                int opposite = near(key(link), (d + 2) % 4);
                if (!edges.containsKey(opposite) && emitsInto(key(link), d))
                    occupied.add(opposite);
            }
        }
        for (var a : base.links)
            if (a[4] != 0 && !(endpoint && a[0] == origin.x && a[1] == origin.y)
                    && Vars.world.build(a[2], a[3]) == null)
                occupied.add(pack(a[2], a[3]));
        for (var old : Vars.player.unit().plans())
            if (!old.breaking && old.block != null)
                for (int i = 0; i < old.block.size; i++)
                    for (int j = 0; j < old.block.size; j++)
                        occupied.add(pack(old.x + old.block.sizeOffset + i, old.y + old.block.sizeOffset + j));
        if (split || extending || movingDevice())
            return;
        splice();
    }

    private void splice() {
        var graph = draft.graph();
        // Only a direct drag on the pickup row can move it away from its producer.
        boolean belt = !branch && !endpoint && handoff == null && !base.deliveryOnly;
        boolean movePickup = !endpoint && handoff == null && rim.contains(key(origin)) && origin.kind != 2;
        // Merges, bridge ends and output contacts bound the splice.
        for (int i = 0; i < edges.size() && !fixed.contains(key(first))
                && (movePickup || first.kind == 2 || !rim.contains(key(first))); i++) {
            var prev = incoming.get(key(first));
            if (prev == null || fixed.contains(key(prev)) || !belt && graph.collection.contains(prev) != local)
                break;
            first = prev;
        }
        if (!endpoint)
            for (int i = 0; i < edges.size(); i++) {
                var after = edges.get(next(last));
                if (after == null || !movePickup && after.kind != 2 && rim.contains(key(after))
                        || fixed.contains(key(after))
                        || !belt && graph.collection.contains(after) != (local && handoff == null)
                        || !edges.containsKey(next(after)))
                    break;
                last = after;
            }
        for (var cur = first; cur != null; cur = edges.get(next(cur))) {
            replaced.add(cur);
            if (cur == last)
                break;
        }
        if (belt)
            for (var out : graph.outputs)
                if (replaced.contains(out.exit))
                    crossed = out;
        for (var link : replaced)
            occupied.remove(key(link));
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
        if (movingDevice())
            return replaced.contains(edges.get(pack(x, y))) || (x == origin.x && y == origin.y)
                    || (target != null && x == target.x && y == target.y);
        if (!offset.isEmpty())
            return (pressed.x == x && pressed.y == y) || (offset.get(0)[0] == x && offset.get(0)[1] == y);
        int pos = pack(x, y);
        if (restored != null)
            return reverseRemoved.contains(edges.get(pos));
        if (patch != null)
            return patch.removed.contains(edges.get(pos)) && !retained.contains(pos);
        return (replaced.contains(edges.get(pos)) || redirected.contains(edges.get(pos))) && !retained.contains(pos);
    }

    boolean free(int pos) {
        return free(pos, handoff != null || local && !branch && !endpoint && !slide);
    }

    boolean producerAt(int pos) {
        return producers.contains(pos);
    }

    boolean free(int pos, boolean pickup) {
        if (occupied.contains(pos) || !pickup && rim.contains(pos))
            return false;
        return clearance.computeIfAbsent(pos, p -> {
            int x = Point2.x(p), y = Point2.y(p);
            if (Vars.world.build(x, y) != null || !Build.validPlace(base.input.belt, Vars.player.team(), x, y, 0))
                return false;
            for (int d = 0; d < 4; d++) {
                int neighbor = near(p, d);
                if ((!extending || p != next(origin) || neighbor != key(origin))
                        && TransportNetwork.emits(Vars.world.build(neighbor), x, y, null))
                    return false;
            }
            return true;
        });
    }

    String rejection;

    public String result() {
        return rejection != null ? rejection : target == null ? "started" : "valid";
    }

    boolean reject(String reason) {
        rejection = reason;
        return false;
    }

    boolean parallel(Link e) {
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

    static boolean line(List<Integer> tiles, int x, int y) {
        int p = tiles.get(tiles.size() - 1), cx = Point2.x(p), cy = Point2.y(p);
        if (x != cx && y != cy)
            return false;
        while (cx != x || cy != y) {
            cx += Integer.compare(x, cx);
            cy += Integer.compare(y, cy);
            int q = pack(cx, cy);
            // Only an immediate reversal can be cancelled without introducing a loop.
            if (tiles.size() > 1 && tiles.get(tiles.size() - 2) == q)
                tiles.remove(tiles.size() - 1);
            else if (tiles.contains(q))
                return false;
            else
                tiles.add(q);
        }
        return true;
    }

    private boolean isolation(Link link) {
        int p = key(link);
        if (link.kind != 2 || fixed.contains(p) || base.reserved.contains(p) || base.forks.containsKey(p)
                || edges.get(p) != link || !edges.containsKey(next(link)))
            return false;
        Link before = incoming.get(p);
        if (before == null || key(before) != p - (next(link) - p))
            return false;
        int side = link.x == link.tx ? 0 : 1;
        for (int d = side; d < 4; d += 2) {
            int neighbor = near(p, d);
            Link adjacent = edges.get(neighbor);
            if (adjacent != null && next(adjacent) == p)
                return false;
            int opposite = near(p, (d + 2) & 3);
            if (emitsInto(p, d) && (edges.containsKey(opposite) || Vars.world.build(opposite) != null
                    || QueueTiles.contains(opposite)))
                return false;
        }
        return true;
    }

    public MiningLayout convertJunction() {
        if (!current() || !isolation(origin) || QueueTiles.contains(key(origin))
                || Vars.world.build(key(origin)) != null
                || !Build.validPlace(base.input.belt, Vars.player.team(), origin.x, origin.y, 0))
            return null;
        var copy = base.copy();
        int p = key(origin);
        for (int i = 0; i < copy.links.size(); i++) {
            int[] a = copy.links.get(i);
            if (pack(a[0], a[1]) != p)
                continue;
            int[] belt = a.clone();
            belt[5] = 0;
            copy.links.set(i, belt);
            var manual = new LinkedHashSet<>(base.manual);
            manual.add(p);
            copy.manual = Collections.unmodifiableSet(manual);
            var graph = base.graph().withLinkKind(origin, 0);
            var group = local ? graph.collection : graph.delivery;
            for (Link e : group)
                if (key(e) == p)
                    copy.replaceGraph(graph.withPickups(Collections.singletonList(e), copy.input));
            copy.handEdited = true;
            copy.strategy = "Rerouted";
            return EditCommit.rebuild(copy);
        }
        return null;
    }

    final SegmentEdit segments = new SegmentEdit(this);

    private boolean emitsInto(int pos, int d) {
        int from = near(pos, d);
        return producers.contains(from)
                || TransportNetwork.emits(Vars.world.build(from), Point2.x(pos), Point2.y(pos), null);
    }

    // The safety buffer becomes available past the producer. Occupied tiles stay
    // blocked.
    int slideCell(int pos, boolean vertical, boolean allowJunction) {
        if (segments.slideFree(pos))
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

        // A junction accepts items if the opposite tile has a building, even one that
        // rejects them.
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

    final Set<Integer> junctions = new HashSet<>(), retained = new HashSet<>();

    // The new approach cannot retrace the retained section.
    List<Integer> reconnect(EditRoutingWindow w, int cursor, boolean reverse, boolean building) {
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
            if (p != key(origin) && ((patch == null ? replaced : patch.removed).contains(edges.get(p))
                    || redirected.contains(edges.get(p))) && !unchanged.contains(p))
                return true;
        return false;
    }

    private final CollectionEdit collection = new CollectionEdit(this);
    BeltSplice patch;
    private MiningLayout restored;
    Set<Link> reverseRemoved = Collections.emptySet();
    List<Link> boundary = Collections.emptyList();
    List<Integer> movedOutlets = Collections.emptyList();

    public List<Integer> previewOutlets() {
        return movedOutlets;
    }

    final Set<Link> redirected = new LinkedHashSet<>();

    EditRoutingWindow routingWindow(Delivery dest, int x, int y, int ex, int ey) {
        int margin = Math.max(10, dest.size + 1);
        int left = Math.max(0, Math.min(x, Math.min(ex, dest.x)) - margin),
                bottom = Math.max(0, Math.min(y, Math.min(ey, dest.y)) - margin);
        int right = Math.min(Vars.world.width() - 1, Math.max(x, Math.max(ex, dest.x)) + margin),
                top = Math.min(Vars.world.height() - 1, Math.max(y, Math.max(ey, dest.y)) + margin);
        // Tile-aligned bounds let nearby pointer events reuse the same buffers.
        left = left / 16 * 16;
        bottom = bottom / 16 * 16;
        right = Math.min(Vars.world.width() - 1, right | 15);
        top = Math.min(Vars.world.height() - 1, top | 15);
        if (window == null || window.left != left - 1 || window.bottom != bottom - 1 || window.width != right - left + 3
                || window.height != top - bottom + 3)
            window = new EditRoutingWindow(this, left, bottom, right, top);
        window.forbidden.clear();
        return window;
    }

    private boolean repairOutlet(Link pick) {
        if (!BeltSplice.extendOutlet(this, pick) && !(slide && !restricted && target.building == null
                && !base.deliveryOnly && collection.relabel(pick, true)))
            return false;
        redirected.clear();
        retained.clear();
        junctions.clear();
        rejection = null;
        return true;
    }

    // Reserving the outlet too early can force a U-turn on the last belt.
    public int approachDirection(Delivery ground) {
        int cursor = pack(ground.x, ground.y);
        var w = routingWindow(ground, first.x, first.y, ground.x, ground.y);
        var tiles = endpoint ? reconnect(w, cursor, false, false) : null;
        if (tiles == null)
            tiles = w.route(key(first), cursor, false);
        if (tiles == null || tiles.size() < 2)
            return -1;
        int previous = tiles.get(tiles.size() - 2);
        return mindustry.world.Tile.relativeTo(Point2.x(previous), Point2.y(previous), ground.x, ground.y);
    }

    // A lateral drag can join an adjacent route only after the separating gap is
    // closed.
    private boolean slideInto(Link receiver) {
        if (local || crossed != null || handoff != null || restricted || receiver == null || replaced.contains(receiver)
                || receiver.kind != 0 && !base.devices.containsKey(key(receiver))
                || Math.abs(receiver.x - grab().x) + Math.abs(receiver.y - grab().y) != 1
                || next(receiver) == key(grab()) || next(grab()) == key(receiver))
            return false;
        var prefix = new ArrayList<Integer>();
        for (Link e : replaced) {
            prefix.add(key(e));
            if (e == grab())
                break;
        }
        if (prefix.isEmpty() || prefix.get(prefix.size() - 1) != key(grab()))
            return false;
        var tail = EditCommit.exclusive(base, key(grab()), Collections.singleton(next(grab())));
        if (tail.contains(receiver) || tail.stream().anyMatch(e -> e.kind != 0 || Vars.world.build(key(e)) != null
                || QueueTiles.contains(key(e)) || base.devices.containsKey(key(e))))
            return false;
        replaced.removeIf(e -> !prefix.contains(key(e)));
        replaced.addAll(tail);
        prefix.add(key(receiver));
        return join(prefix);
    }

    private boolean join(List<Integer> tiles) {
        var links = new ArrayList<int[]>();
        for (int i = 1; i < tiles.size(); i++) {
            int p = tiles.get(i - 1), n = tiles.get(i);
            links.add(
                    new int[] { Point2.x(p), Point2.y(p), Point2.x(n), Point2.y(n), 0, junctions.contains(p) ? 2 : 0 });
        }
        joined = true;
        path = Collections.unmodifiableList(links);
        return true;
    }

    public boolean receiverAt(int x, int y) {
        int p = pack(x, y);
        var link = edges.get(p);
        return (endpoint || branch) && link != null && !replaced.contains(link) && link != origin
                && (link.kind == 0 || base.devices.containsKey(p));
    }

    public Delivery facing(Delivery option) {
        if (option.building == null && option.rotation >= 0 && receiverAt(option.tx(), option.ty()))
            return Delivery.inlet(option.tx(), option.ty(), option.rotation);
        return option;
    }

    private Delivery requestedPort;

    public boolean previewBuilding(Delivery dest) {
        if (dest == null || dest.building == null || !(branch || endpoint))
            return preview(dest);
        if (dest.equals(requestedPort) && current())
            return !path.isEmpty();
        boolean valid = previewPorts(dest);
        requestedPort = dest;
        return valid;
    }

    private boolean previewPorts(Delivery dest) {
        if (preview(dest))
            return true;
        var ports = new ArrayList<Delivery>();
        for (int i = 0; i < dest.size; i++) {
            ports.add(new Delivery(dest.building, dest.left - 1, dest.bottom + i, 0));
            ports.add(new Delivery(dest.building, dest.left + i, dest.bottom - 1, 1));
            ports.add(new Delivery(dest.building, dest.left + dest.size, dest.bottom + i, 2));
            ports.add(new Delivery(dest.building, dest.left + i, dest.bottom + dest.size, 3));
        }
        int x = dest.rotation < 0 ? origin.x : dest.x, y = dest.rotation < 0 ? origin.y : dest.y;
        ports.sort(Comparator.comparingInt(p -> Math.abs(p.x - x) + Math.abs(p.y - y)));
        for (var port : ports)
            if ((dest.rotation < 0 || dest.rotation == port.rotation) && !port.equals(dest) && preview(port))
                return true;
        return preview(dest);
    }

    public boolean preview(Delivery dest) {
        requestedPort = null;
        if (joined && sliding() && !Objects.equals(target, dest)) {
            replaced.clear();
            splice();
        }
        if (version == mod.HeatmapGenerator.changeVersion()) {
            if (Objects.equals(dest, target))
                return !path.isEmpty();
            if (base.reverseDrag == null && sliding() && !path.isEmpty() && patch == null && target != null
                    && dest != null && !edges.containsKey(pack(dest.x, dest.y)) && target.building == null
                    && dest.building == null && target.rotation == dest.rotation
                    && (origin.x == origin.tx ? target.x == dest.x && dest.x != origin.x
                            : target.y == dest.y && dest.y != origin.y)) {
                target = dest;
                return !path.isEmpty();
            }
        }
        // Failed previews can leave provisional crossings and pickups behind.
        joined = false;
        researchHint = null;
        patch = null;
        restored = null;
        boundary = Collections.emptyList();
        mergedAt = null;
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
        int cursor = pack(dest.x, dest.y);
        if (movingDevice())
            return cursor == key(origin) ? reject("unchanged")
                    : BranchEdit.previewMove(this, cursor) || reject("blocked-device-move");
        if (base.reverseDrag != null) {
            restored = base.reverseDrag.preview(this, cursor);
            if (restored != null)
                return true;
        }
        if (bridge()) {
            if (dest.x == origin.x && dest.y == origin.y)
                return reject("unchanged");
            return dest.building == null && BridgeMove.preview(this, cursor) || reject("bridge-blocked");
        }
        int from = extending ? next(origin) : key(first), end = next(last);
        boolean moving = endpoint || branch;
        if (handoff != null && !restricted && dest.building == null && !edges.containsKey(cursor))
            return collection.detour(cursor);
        // An axial drag can still collapse a loop at a merge.
        if (BeltSplice.tryMove(this, cursor))
            return true;
        if (sliding() && (origin.x == origin.tx ? dest.x == origin.x : dest.y == origin.y))
            return reject("unchanged");
        if (handoff != null && cursor != key(origin) && base.graph().collectionEnds().contains(edges.get(cursor)))
            return collection.merge(edges.get(cursor)) || reject("protected-anchor");
        // Boundary-only moves preserve the delivery corridor and manual belt edits.
        if (handoff != null && cursor != key(origin) && collection.relabel(edges.get(cursor)))
            return true;
        if (handoff != null && cursor != key(origin) && base.graph().collection.contains(edges.get(cursor)))
            return collection.moveUpstream(edges.get(cursor)) || repairOutlet(edges.get(cursor));
        if (cursor == key(origin))
            return reject("unchanged");
        if (!moving
                && (dest.building != null || handoff == null && fixed.contains(key(origin)) || !edges.containsKey(end)))
            return reject("protected-anchor");
        Link receiver = edges.get(cursor);
        boolean receiving = receiverAt(dest.x, dest.y);
        if (dest.inlet && !receiving)
            return reject("blocked-merge");
        if (receiving) {
            var route = routingWindow(dest, Point2.x(from), Point2.y(from), dest.x, dest.y);
            if (branch && (cursor == next(origin)
                    || base.forks.getOrDefault(from, Collections.emptyList()).contains(cursor)
                    || base.parkedLinks().contains(from) || !edges.containsKey(next(origin))))
                return reject("inactive-or-terminal");
            route.forbidden.add(next(receiver));
            if (branch)
                route.forbidden.add(next(origin));
            int goal = cursor;
            if (dest.inlet) {
                goal = near(cursor, (dest.rotation + 2) % 4);
                if (route.forbidden.contains(goal) || goal != from && !free(goal))
                    return reject("blocked-merge");
                route.forbidden.add(cursor);
            }
            if (extending && !free(from))
                return reject("occupied-waypoint");
            var leg = endpoint && !extending ? reconnect(route, goal, false, false)
                    : from == goal ? new ArrayList<>(Collections.singletonList(from))
                            : route.route(from, goal, false, !extending);
            if (leg == null)
                return reject("no-route");
            if (dest.inlet)
                leg.add(cursor);
            if (leg.size() < 2 || next(receiver) == leg.get(leg.size() - 2)
                    || !validateDevices(leg, from, false, route))
                return reject("blocked-merge");
            return join(leg);
        }
        if (moving && !dest.valid(MiningDemand.item(base.graph().resource), base.input.belt))
            return reject("invalid-discharge");
        boolean shifting = sliding();
        if (slide && handoff != null && !occupied.contains(cursor) && collection.slideInlet(dest))
            return true;
        int x = Point2.x(from), y = Point2.y(from), ex = moving ? dest.x : Point2.x(end),
                ey = moving ? dest.y : Point2.y(end);
        // Only free routing needs space beyond the swept strip.
        var w = shifting ? null : routingWindow(dest, x, y, ex, ey);
        if (extending && !free(from))
            return reject("occupied-waypoint");
        boolean port = moving && dest.building != null && dest.rotation >= 0;
        if (!shifting && dest.rotation >= 0
                && ((port ? occupied.contains(cursor) || rim.contains(cursor)
                        : !(moving || handoff != null ? free(cursor) : w.passable(cursor)))
                        || !extending && cursor == from || !moving && cursor == end))
            return reject("occupied-waypoint");
        if (branch && (!edges.containsKey(next(origin)) || base.parkedLinks().contains(key(origin))))
            return reject("inactive-or-terminal");
        if (endpoint && !extending && fixed.contains(key(origin)))
            return reject("fixed-end");
        if (port)
            w.reserveInlet(cursor);
        if (moving && dest.building == null) {
            int forward = pack(dest.tx(), dest.ty());
            if (forward == from || occupied.contains(forward) || rim.contains(forward))
                return reject("blocked-discharge");
            // The approach must leave the discharge tile free.
            w.forbidden.add(forward);
        }
        List<Integer> tiles;
        if (shifting) {
            if (slideInto(receiver))
                return true;
            tiles = segments.slideRun(dest);
            if (receiver != null && !replaced.contains(receiver) && tiles == null) {
                boolean vertical = origin.x == origin.tx;
                int distance = vertical ? dest.x - origin.x : dest.y - origin.y;
                for (int n = Math.abs(distance) - 1; n > 0 && tiles == null; n--) {
                    int offset = Integer.signum(distance) * n;
                    tiles = segments.slideRun(new Delivery(null, vertical ? origin.x + offset : dest.x,
                            vertical ? dest.y : origin.y + offset, dest.rotation));
                }
            }
            if (tiles == null && MiningDemand.available(Blocks.junction))
                tiles = segments.bendSlide(dest, true);
            if (tiles == null)
                tiles = segments.bendSlide(dest, false);
            if (tiles == null)
                return BeltSplice.fallback(this, cursor) || reject("blocked-slide");
        } else if (moving) {
            tiles = endpoint && !extending ? reconnect(w, cursor, false, dest.rotation < 0) : null;
            if (tiles == null)
                tiles = w.route(from, cursor, dest.rotation < 0, !extending);
            if (tiles == null)
                return reject("no-route");
            if (dest.rotation >= 0)
                tiles.add(pack(dest.tx(), dest.ty()));
            if (branch && tiles.size() < 3)
                return reject("short-branch");
        } else {
            tiles = throughWaypoint(w, from, cursor, end);
            if (tiles == null)
                return reject("waypoint-unreachable");
            // Junctions and priority blocks depend on the incoming direction.
            if ((edges.get(end).kind != 0 || base.devices.containsKey(end)) && tiles.get(tiles.size() - 2) != key(last))
                return reject("protected-approach");
        }
        if (!validateDevices(tiles, from, shifting, w))
            return false;
        var result = new ArrayList<int[]>();
        for (int i = 0; i < tiles.size() - 1; i++) {
            int p = tiles.get(i), n = tiles.get(i + 1);
            result.add(new int[] { Point2.x(p), Point2.y(p), Point2.x(n), Point2.y(n),
                    moving && i + 2 == tiles.size() ? 1 : 0, junctions.contains(p) ? 2 : 0 });
        }
        if (!extending)
            checkJunctionShortcut(dest, tiles, x, y, ex, ey, from);
        if (shifting && !selectPreviewRun(result))
            return false;
        path = Collections.unmodifiableList(result);
        return true;
    }

    // Preview bounds include retained tiles on the straight but exclude shared
    // tails.
    private boolean selectPreviewRun(List<int[]> result) {
        int low = 0, high = result.size();
        while (low < high && sameLink(result.get(low)))
            low++;
        while (high > low && sameLink(result.get(high - 1)))
            high--;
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
        return true;
    }

    // Research hints cannot invalidate a legal preview.
    private void checkJunctionShortcut(Delivery dest, List<Integer> tiles, int x, int y, int ex, int ey, int from) {
        if (endpoint && dest.rotation >= 0 && !Blocks.junction.unlockedNowHost()
                && Blocks.junction.environmentBuildable() && !Blocks.junction.isBanned()
                && tiles.size() > Math.abs(x - ex) + Math.abs(y - ey) + 2) {
            for (boolean horizontal : new boolean[] { true, false }) {
                List<Integer> candidate = new ArrayList<>();
                candidate.add(from);
                if (!line(candidate, horizontal ? ex : x, horizontal ? y : ey) || !line(candidate, ex, ey))
                    continue;
                int crossings = 0;
                for (int i = 1; i < candidate.size() - 1; i++) {
                    int p = candidate.get(i);
                    if (free(p))
                        continue;
                    Link cross = edges.get(p), input = incoming.get(p);
                    if (cross == null || input == null || cross.kind != 0 || fixed.contains(p) || rim.contains(p)
                            || !edges.containsKey(next(cross)) || cross.tx - input.x != 2 * (cross.tx - cross.x)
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
    }

    // Slides validate crossings when reconnecting the anchors.
    boolean validateDevices(List<Integer> tiles, int from, boolean shifting, EditRoutingWindow w) {
        if (branch) {
            for (int i = 2; i < tiles.size(); i++)
                if (Math.abs(Point2.x(tiles.get(i)) - origin.x) + Math.abs(Point2.y(tiles.get(i)) - origin.y) == 1)
                    return reject("splitter-loop");
            var available = new ArrayList<>(BranchEdit.choices(this, origin));
            if (base.devices.containsKey(from))
                available.retainAll(Collections.singleton(base.devices.get(from)));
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
        return true;
    }

    private List<Integer> throughWaypoint(EditRoutingWindow w, int from, int cursor, int end) {
        List<Integer> tiles;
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
        return tiles;
    }

    public mindustry.type.Item filter;

    public MiningLayout finish(Block device) {
        if (!current() || path.isEmpty() || (branch ? !devices.contains(device) : device != null))
            return null;
        if (restored != null)
            return restored;
        if (movingDevice())
            return BranchEdit.commitMove(this);
        var result = EditCommit.apply(this, device);
        ReverseDrag.remember(this, result);
        return result;
    }

    public static MiningLayout disconnect(MiningLayout base, Link exit) {
        return EditCommit.disconnect(base, exit);
    }

    public static MiningLayout removeBranch(MiningLayout base, int x, int y) {
        return EditCommit.removeBranch(base, x, y);
    }
}
