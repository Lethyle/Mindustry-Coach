/*
 * Try short connections between collectors while preserving their delivery exits.
 *
 * Referenced by DeliveryEdit.
 * Uses MiningLayout, MiningSite, ProductionGraph.
 */
package mod.mining;

import java.util.*;
import mindustry.content.Blocks;
import mod.planning.layout.*;
import mod.planning.layout.ProductionGraph.Link;
import static arc.math.geom.Point2.pack;

/**
 * Try short crossfeeds between independent collectors. Keep both exits usable.
 */
final class CollectionBalance {
    private static final int RANGE = 10;
    private final MiningSite site;
    private final MiningLayout base;
    private final Map<Integer, Link> belts = new LinkedHashMap<>();
    private final BitSet drills = new BitSet(), busy = new BitSet(), live = new BitSet(), idle = new BitSet();
    private final int[] dirs;

    private int pos(int x, int y) {
        return (y - site.bottom) * site.width + x - site.left;
    }

    CollectionBalance(MiningLayout base, MiningSite site) {
        this.site = site;
        this.base = base;
        dirs = new int[] { 1, site.width, -1, -site.width };
        for (var a : base.links) {
            int p = pos(a[0], a[1]);
            if (p < 0 || p >= site.size || site.x(p) != a[0])
                throw new IllegalArgumentException("Outside collection window");
            busy.set(p);
        }
        for (var a : base.drills)
            for (int cell : site.cells)
                drills.set(pos(a[0] + site.offset, a[1] + site.offset) + cell);
        busy.or(drills);
        var graph = base.graph();
        for (var output : graph.outputs) {
            Link e = output.exit;
            (base.connected(e) ? live : idle).set(pos(e.x, e.y));
            busy.set(pos(e.tx, e.ty));
        }
        // Collection links are topologically ordered.
        for (int i = graph.collection.size() - 1; i >= 0; i--) {
            Link e = graph.collection.get(i);
            int p = pos(e.x, e.y), q = pos(e.tx, e.ty);
            if (live.get(q))
                live.set(p);
            if (idle.get(q))
                idle.set(p);
            if (e.kind == 0)
                belts.put(p, e);
        }
        live.andNot(idle);
        live.and(bitsetOfBelts());
    }

    // A receiving router must have exactly one possible discharge. In particular,
    // never expose a side to a foreign belt or a bridge sender.
    private boolean merge(MiningLayout layout, Link e) {
        if (e.kind != 0 || layout.devices.containsKey(pack(e.x, e.y)) || layout.devices.containsKey(pack(e.tx, e.ty)))
            return false;
        int p = pos(e.x, e.y), next = pos(e.tx, e.ty), inputs = 0;
        if (!site.free[p] || site.installedPath[p])
            return false;
        for (int d : dirs) {
            int n = p + d;
            if (n == next)
                continue;
            if (drills.get(n)) {
                inputs++;
                continue;
            }
            boolean input = false;
            for (Link a : layout.graph().collection)
                if (pos(a.x, a.y) == n && (a.kind == 3 || a.kind == 0) && pos(a.tx, a.ty) == p
                        && !layout.devices.containsKey(pack(a.x, a.y)))
                    input = true;
            if (input)
                inputs++;
            else if (!clear(n))
                return false;
        }
        return inputs >= 2 && (belts.containsKey(next)
                || layout.graph().delivery.stream().anyMatch(a -> a.kind == 0 && pos(a.x, a.y) == next));
    }

    private BitSet bitsetOfBelts() {
        var set = new BitSet();
        for (int p : belts.keySet())
            set.set(p);
        return set;
    }

    private int distance(int p, int q) {
        return Math.abs(site.x(p) - site.x(q)) + Math.abs(site.y(p) - site.y(q));
    }

    private boolean clear(int p) {
        return site.free[p] && !busy.get(p) && !site.destination[p] && !site.installedPath[p] && !site.protectedTiles[p]
                && !site.junction[p] && site.requiredTarget[p] == 0;
    }

    private boolean safe(int p, int first, int next) {
        for (int d : dirs) {
            int n = p + d;
            if (n == first || n == next)
                continue;
            var adjacent = belts.get(n);
            if (adjacent != null && pos(adjacent.tx, adjacent.ty) == p)
                continue;
            if (!clear(n))
                return false;
        }
        return true;
    }

    List<MiningLayout> variants(int width, byte[] blocked) {
        var proposals = new ArrayList<List<int[]>>();
        var prev = new int[site.size];
        for (var entry : belts.entrySet()) {
            int p = entry.getKey();
            var e = entry.getValue();
            if (!idle.get(p) || base.reserved.contains(pack(e.x, e.y)) || !site.free[p])
                continue;
            int next = pos(e.tx, e.ty);
            for (int d : dirs) {
                int start = p + d;
                if (start == next || !clear(start) || !safe(p, start, next))
                    continue;
                int end = RouteCoordination.path(site, start, 0, prev, false,
                        n -> distance(p, n) <= RANGE && distance(p, n) > 1 && clear(n), live::get);
                if (end < 0)
                    continue;
                var target = belts.get(end);
                if (pos(target.tx, target.ty) == prev[end])
                    continue;
                var path = new ArrayList<int[]>();
                for (int n = end; n != start; n = prev[n]) {
                    int u = prev[n];
                    if (!site.allows(u, n - u) || site.throughPort(u, n))
                        break;
                    path.add(new int[] { site.x(u), site.y(u), site.x(n), site.y(n), 0, 0 });
                }
                if (path.isEmpty() || path.size() > RANGE)
                    continue;
                Collections.reverse(path);
                if (pos(path.get(0)[0], path.get(0)[1]) != start)
                    continue;
                path.add(0, new int[] { e.x, e.y });
                proposals.add(path);
            }
        }
        // Try the smallest changes first and keep discovery order for equal lengths.
        proposals.sort(Comparator.comparingInt(List::size));
        var variants = new ArrayList<MiningLayout>();
        var tried = new HashSet<Integer>();
        for (var path : proposals) {
            if (tried.size() >= 2)
                break;
            int[] at = path.get(0);
            if (!tried.add(pack(at[0], at[1])))
                continue;
            Link origin = belts.get(pos(at[0], at[1]));
            var branch = new ArrayList<Link>();
            for (var a : path.subList(1, path.size()))
                branch.add(new Link(a[0], a[1], a[2], a[3], 0, 0, site.beltRate));
            var exit = belts.get(pos(origin.tx, origin.ty));
            // At a final merge, turn the former exit into the router. Leave
            // an open side of that router for reconnecting the spare line.
            if (exit != null && base.reserved.contains(pack(exit.x, exit.y)) && feeds(exit, origin)) {
                int p = pos(origin.x, origin.y);
                var head = branch.get(0);
                for (int d : dirs) {
                    int n = p + d;
                    if (!clear(n) || !site.allows(p, d) || n == pos(head.x, head.y)
                            || branch.stream().anyMatch(a -> pos(a.x, a.y) == n))
                        continue;
                    var port = new Link(origin.x, origin.y, site.x(n), site.y(n), Link.SPLITTER, exit.flow,
                            exit.capacity);
                    var inlet = new Link(exit.x, exit.y, origin.x, origin.y, 0, exit.flow, exit.capacity);
                    var graph = base.graph().moveOutput(exit, inlet, origin, port, branch);
                    add(variants, graph, port, branch, Blocks.router, width, blocked, inlet);
                    break;
                }
            } else {
                var graph = base.graph().bypass(origin, branch);
                for (var device : Arrays.asList(Blocks.underflowGate, Blocks.overflowGate, Blocks.router))
                    add(variants, graph, origin, branch, device, width, blocked, null);
            }
        }
        return variants;
    }

    private boolean feeds(Link exit, Link origin) {
        int p = pos(exit.x, exit.y);
        if (!site.free[p] || !site.allows(p, pos(origin.x, origin.y) - p))
            return false;
        int inputs = 0;
        for (int d : dirs) {
            int n = p + d;
            if (n == pos(origin.x, origin.y) || n == pos(exit.tx, exit.ty) || clear(n))
                continue;
            var input = belts.get(n);
            if (input != null && pos(input.tx, input.ty) == p)
                inputs++;
            else if (!drills.get(n))
                return false;
        }
        return inputs > 0;
    }

    private void add(List<MiningLayout> variants, ProductionGraph graph, Link split, List<Link> branch,
            mindustry.world.Block device, int width, byte[] blocked, Link inlet) {
        var m = base.copy();
        int id = pack(split.x, split.y);
        var head = branch.get(0);
        m.forks = Collections.singletonMap(id, Collections.singletonList(pack(head.x, head.y)));
        m.devices = Collections.singletonMap(id, device);
        if (inlet != null) {
            m.reserved = Collections.singleton(id);
            m.links.replaceAll(
                    a -> a[0] == inlet.x && a[1] == inlet.y ? new int[] { inlet.x, inlet.y, inlet.tx, inlet.ty, 0, 0 }
                            : a[0] == split.x && a[1] == split.y
                                    ? new int[] { split.x, split.y, split.tx, split.ty, 0, 0 }
                                    : a);
        }
        for (var e : branch)
            m.links.add(new int[] { e.x, e.y, e.tx, e.ty, 0, 0 });
        m.replaceGraph(graph);
        m.plan = MiningPlanAdapter.describe(m, width, blocked, site);
        variants.add(m);
        if (!m.devices.containsValue(Blocks.router))
            return;
        for (var output : graph.outputs) {
            var e = output.exit;
            if (!m.connected(e) || !merge(m, e))
                continue;
            var compressed = compress(m, e);
            variants.add(compressed);
        }
    }

    private static MiningLayout compress(MiningLayout m, Link e) {
        var compressed = m.copy();
        var devices = new LinkedHashMap<>(m.devices);
        devices.put(pack(e.x, e.y), Blocks.router);
        compressed.devices = Collections.unmodifiableMap(devices);
        compressed.replaceGraph(m.graph());
        compressed.plan = compressed.describe.apply(compressed);
        return compressed;
    }
}
