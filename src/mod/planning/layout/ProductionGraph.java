/*
 * Partition validated links into collection and delivery with explicit handoffs.
 *
 * Referenced by CollectorNetworkSearch, MiningLayout, CollectorRouting.
 * Uses LayoutGrid, LayoutResult, RouteQuality.
 */
package mod.planning.layout;

import java.util.*;

/**
 * Immutable partition of one validated, directed transport network. Each output
 * marks the editable boundary. Delivery belts can also receive drill output.
 */
public final class ProductionGraph {
    public final int resource;
    public final List<Producer> producers;
    public final List<Link> collection;
    public final List<Output> outputs;
    public final List<Link> delivery;

    private ProductionGraph(int resource, List<Producer> producers, List<Link> collection, List<Output> outputs,
            List<Link> delivery) {
        this.resource = resource;
        this.producers = producers;
        this.collection = collection;
        this.outputs = outputs;
        this.delivery = delivery;
    }

    // A delivery route may collect several feeders.
    private volatile Set<Link> collectionEnds;

    public Set<Link> collectionEnds() {
        var cached = collectionEnds;
        if (cached != null)
            return cached;
        var ends = new LinkedHashSet<Link>();
        for (var output : outputs)
            ends.add(output.exit);
        var routes = new HashSet<Long>();
        for (var e : delivery)
            routes.add(key(e.x, e.y));
        for (var e : collection)
            if (e.kind == 0 && routes.contains(key(e.tx, e.ty)))
                ends.add(e);
        return collectionEnds = Collections.unmodifiableSet(ends);
    }

    // Propagate the last measured rate upstream within each uninterrupted
    // stream. Merges and producer contacts start a new stream at their tile.
    Map<Link, Float> displayRates(Map<Link, Float> raw) {
        return displayRates(raw, Double.NaN);
    }

    Map<Link, Float> displayRates(Map<Link, Float> raw, double received) {
        if (raw == null)
            return null;
        Map<Long, Link> previous = new HashMap<>();
        Set<Long> boundaries = new HashSet<>();
        for (var producer : producers)
            for (var contact : producer.contacts)
                boundaries.add(key(contact[0], contact[1]));
        for (var part : Arrays.asList(collection, delivery))
            for (Link e : part) {
                long target = key(e.tx, e.ty);
                if (previous.put(target, e) != null)
                    boundaries.add(target);
            }
        Map<Link, Float> result = new IdentityHashMap<>(raw);
        // Builder inserts links in topological order, but the collection /
        // delivery partition can separate them. Walk backwards from each end.
        Set<Link> interior = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Link e : raw.keySet()) {
            long at = key(e.x, e.y);
            Link upstream = previous.get(at);
            if (!boundaries.contains(at) && upstream != null && upstream.kind != Link.SPLITTER
                    && upstream.capacity == e.capacity && raw.containsKey(upstream))
                interior.add(upstream);
            else
                previous.remove(at);
        }
        for (Link end : raw.keySet())
            if (!interior.contains(end))
                for (Link e = end; e != null; e = previous.get(key(e.x, e.y)))
                    result.put(e, raw.get(end));
        // A finite window can drain inventory accumulated during warmup.
        // Bound sustained exports by production, preserving the measured split.
        double supply = 0, exported = 0;
        for (var producer : producers)
            supply += producer.supply;
        // The simulation counts actual sink arrivals. Spare splitters can also
        // look like endpoints even when their side discharge feeds another port.
        if (Double.isFinite(received))
            exported = received;
        else
            for (var out : outputs)
                exported += result.getOrDefault(out.exit, out.exit.flow);
        if (exported > supply && supply > 0 && outputs.stream().allMatch(o -> result.containsKey(o.exit))) {
            float factor = (float) (supply / exported);
            for (var out : outputs)
                result.put(out.exit, result.get(out.exit) * factor);
            for (var e : delivery)
                if (result.containsKey(e))
                    result.put(e, result.get(e) * factor);
        }
        return result;
    }

    public static final class Producer {
        public final int x;
        public final int y;
        public final float supply;
        final List<int[]> contacts = new ArrayList<>();

        private void contact(int x, int y, int left, int bottom, int side) {
            contacts.add(new int[] { x, y, Integer.compare(x, Math.max(left, Math.min(x, left + side - 1))),
                    Integer.compare(y, Math.max(bottom, Math.min(y, bottom + side - 1))) });
        }

        private Producer(int x, int y, float supply) {
            this.x = x;
            this.y = y;
            this.supply = supply;
        }
    }

    public static final class Link {
        public static final int SPLITTER = 4;
        public final int x;
        public final int y;
        public final int tx;
        public final int ty;
        public final int kind;
        public final float flow;
        public final float capacity;
        public final float demand;

        public Link(int x, int y, int tx, int ty, int kind, float flow, float capacity) {
            this(x, y, tx, ty, kind, flow, capacity, flow);
        }

        private Link(int x, int y, int tx, int ty, int kind, float flow, float capacity, float demand) {
            this.demand = demand;
            this.x = x;
            this.y = y;
            this.tx = tx;
            this.ty = ty;
            this.kind = kind;
            this.flow = flow;
            this.capacity = capacity;
        }
    }

    public static final class Output {
        public final Link exit;
        public final List<Producer> upstream;

        private Output(Link exit, List<Producer> upstream) {
            this.exit = exit;
            this.upstream = upstream;
        }
    }

    /**
     * Reverse independent straight pickup rows as a candidate. The normal route
     * evaluator recalculates flow and validates every downstream tile.
     */
    public Optional<ProductionGraph> reverseRows() {
        Map<Long, Link> at = new HashMap<>();
        for (Link a : collection) {
            if (a.kind != 0)
                return Optional.empty();
            at.put(key(a.x, a.y), a);
        }
        List<Link> rows = new ArrayList<>();
        List<Output> ports = new ArrayList<>();
        for (Output o : outputs) {
            Link a = o.exit;
            int dx = a.tx - a.x, dy = a.ty - a.y;
            Link last = null;
            while (a != null && a.tx - a.x == dx && a.ty - a.y == dy) {
                if (at.remove(key(a.x, a.y)) == null)
                    return Optional.empty();
                last = new Link(a.x, a.y, a.x - dx, a.y - dy, 0, o.exit.flow, a.capacity);
                rows.add(last);
                a = at.get(key(last.tx, last.ty));
            }
            if (last == null)
                return Optional.empty();
            ports.add(new Output(last, o.upstream));
        }
        return at.isEmpty()
                ? Optional.of(
                        new ProductionGraph(resource, producers, freeze(rows), freeze(ports), Collections.emptyList()))
                : Optional.empty();
    }

    private static long key(int x, int y) {
        return ((long) x << 32) | (y & 0xffffffffL);
    }

    /**
     * Re-evaluate a replacement downstream network with fixed production and
     * collectors. Invalid continuations fail without touching the old plan.
     */
    public ProductionGraph withDelivery(LayoutGrid grid, List<Link> replacement) {
        LayoutResult plan = new LayoutResult();
        for (Producer a : producers) {
            int x = a.x + grid.offset - grid.left, y = a.y + grid.offset - grid.bottom;
            if (x < 1 || y < 1 || x + grid.side >= grid.width || y + grid.side >= grid.height)
                throw new IllegalArgumentException("Producer outside routing window");
            plan.placements.add(new int[] { a.x, a.y });
        }
        for (List<Link> part : Arrays.asList(collection, replacement)) {
            for (Link a : part) {
                int p = (a.y - grid.bottom) * grid.width + a.x - grid.left;
                int q = (a.ty - grid.bottom) * grid.width + a.tx - grid.left;
                if (a.x < grid.left + 1 || a.x >= grid.left + grid.width - 1 || a.y < grid.bottom + 1
                        || a.y >= grid.bottom + grid.height - 1 || a.tx < grid.left || a.tx >= grid.left + grid.width
                        || a.ty < grid.bottom || a.ty >= grid.bottom + grid.height || a.kind < 0 || a.kind > 3
                        || !grid.allows(p, q - p) || grid.requiredTarget[p] != 0 && grid.requiredTarget[p] != q
                        || a.kind == 0 && !grid.free[p] && !grid.installedPath[p]
                        || a.kind == 2 && !grid.junction[p] && !grid.existingJunctions.get(p)
                        || a.kind == 1 && (!grid.bridgeFree[p] || !grid.bridgeFree[q] || a.tx != a.x && a.ty != a.y
                                || Math.abs(a.tx - a.x) + Math.abs(a.ty - a.y) > grid.bridgeRange)
                        || a.kind != 1 && Math.abs(a.tx - a.x) + Math.abs(a.ty - a.y) != 1)
                    throw new IllegalArgumentException("Invalid route geometry");
                plan.links.add(new int[] { a.x, a.y, a.tx, a.ty, grid.destination[q] ? 1 : 0, a.kind });
            }
        }
        return analyze(grid, plan, resource);
    }

    /**
     * Preserve immutable producer contacts and handoffs for independently routed
     * tails.
     */
    public ProductionGraph tails(List<Link> runs) {
        return new ProductionGraph(resource, producers, collection, outputs, freeze(runs));
    }

    /** Preserve output order while moving the spare handoff onto a new splitter. */
    public ProductionGraph moveOutput(Link exit, Link inlet, Link turn, Link port, List<Link> branch) {
        var local = new ArrayList<>(collection);
        local.remove(turn);
        int index = local.indexOf(exit);
        local.set(index, inlet);
        local.add(index + 1, port);
        local.addAll(branch);
        var ports = new ArrayList<>(outputs);
        ports.replaceAll(o -> o.exit == exit ? new Output(port, o.upstream) : o);
        return new ProductionGraph(resource, producers, freeze(local), freeze(ports), delivery);
    }

    /**
     * A local bypass leaves both export sockets and their delivery runs in place.
     */
    public ProductionGraph bypass(Link splitter, List<Link> branch) {
        return splice(Collections.emptySet(), branch, true, splitter);
    }

    /**
     * Splice a plain run between fixed contacts, or add a new discharge at a
     * splitter.
     */
    public ProductionGraph relocate(Output port, Set<Link> replaced, List<Link> run, int index) {
        return moveBoundary(port.exit, replaced, run, index);
    }

    public ProductionGraph moveBoundary(Link exit, Set<Link> replaced, List<Link> run, int index) {
        var local = new ArrayList<>(collection);
        var routes = new ArrayList<>(delivery);
        local.removeAll(replaced);
        routes.removeAll(replaced);
        local.addAll(run.subList(0, index + 1));
        routes.addAll(run.subList(index + 1, run.size()));
        var ports = new ArrayList<>(outputs);
        ports.replaceAll(o -> o.exit == exit ? new Output(run.get(index), o.upstream) : o);
        return new ProductionGraph(resource, producers, freeze(local), freeze(ports), freeze(routes));
    }

    public ProductionGraph splice(Set<Link> replaced, List<Link> run, boolean local, Link split) {
        var pickups = new ArrayList<>(collection);
        var routes = new ArrayList<>(delivery);
        var ports = new ArrayList<>(outputs);
        if (split != null) {
            var list = pickups.contains(split) ? pickups : routes;
            var fork = new Link(split.x, split.y, split.tx, split.ty, Link.SPLITTER, split.flow, split.capacity);
            list.set(list.indexOf(split), fork);
            ports.replaceAll(o -> o.exit == split ? new Output(fork, o.upstream) : o);
        }
        var part = local ? pickups : routes;
        part.removeAll(replaced);
        part.addAll(run);
        return new ProductionGraph(resource, producers, freeze(pickups), freeze(ports), freeze(routes));
    }

    public ProductionGraph withLinkKind(Link link, int kind) {
        var local = new ArrayList<>(collection);
        var routes = new ArrayList<>(delivery);
        var ports = new ArrayList<>(outputs);
        var replacement = new Link(link.x, link.y, link.tx, link.ty, kind, link.flow, link.capacity);
        var part = local.contains(link) ? local : routes;
        part.set(part.indexOf(link), replacement);
        ports.replaceAll(o -> o.exit == link ? new Output(replacement, o.upstream) : o);
        return new ProductionGraph(resource, producers, freeze(local), freeze(ports), freeze(routes));
    }

    private Set<Long> pickupTiles(List<Link> links) {
        Set<Long> tiles = new HashSet<>();
        for (Link e : links)
            if (e.kind != 2)
                tiles.add(key(e.x, e.y));
        return tiles;
    }

    public int missingPickups(boolean collectionOnly) {
        var tiles = pickupTiles(collection);
        if (!collectionOnly)
            tiles.addAll(pickupTiles(delivery));
        int count = 0;
        for (Producer p : producers)
            if (outputs.stream().noneMatch(o -> o.exit.kind < 0 && o.upstream.contains(p))
                    && p.contacts.stream().noneMatch(c -> tiles.contains(key(c[0], c[1]))))
                count++;
        return count;
    }

    // A move can remove the last outlet. Never leave a stale contact for the
    // simulator to dereference. Preserve the order of surviving pickup faces.
    public ProductionGraph withPickups(List<Link> run, LayoutGrid grid) {
        Map<Producer, Producer> changed = new IdentityHashMap<>();
        var tiles = pickupTiles(collection);
        tiles.addAll(pickupTiles(delivery));
        for (Producer p : producers) {
            if (p.contacts.stream().allMatch(c -> tiles.contains(key(c[0], c[1]))))
                continue;
            Producer copy = new Producer(p.x, p.y, p.supply);
            for (int[] c : p.contacts)
                if (tiles.contains(key(c[0], c[1])))
                    copy.contacts.add(c);
            changed.put(p, copy);
        }
        for (Producer p : producers) {
            int left = p.x + grid.offset, bottom = p.y + grid.offset;
            for (Link e : run) {
                if (e.kind == 2)
                    continue;
                int dx = Math.max(0, Math.max(left - e.x, e.x - left - grid.side + 1));
                int dy = Math.max(0, Math.max(bottom - e.y, e.y - bottom - grid.side + 1));
                if (dx + dy != 1 || p.contacts.stream().anyMatch(c -> c[0] == e.x && c[1] == e.y))
                    continue;
                Producer copy = changed.computeIfAbsent(p, old -> {
                    Producer fresh = new Producer(old.x, old.y, old.supply);
                    fresh.contacts.addAll(old.contacts);
                    return fresh;
                });
                copy.contact(e.x, e.y, left, bottom, grid.side);
            }
        }
        if (changed.isEmpty())
            return this;
        var updated = new ArrayList<>(producers);
        updated.replaceAll(p -> changed.getOrDefault(p, p));
        var ports = new ArrayList<Output>();
        for (Output port : outputs) {
            var sources = new ArrayList<>(port.upstream);
            sources.replaceAll(p -> changed.getOrDefault(p, p));
            ports.add(new Output(port.exit, freeze(sources)));
        }
        return new ProductionGraph(resource, freeze(updated), collection, freeze(ports), delivery);
    }

    public static ProductionGraph analyze(LayoutGrid grid, LayoutResult plan, int resource) {
        var copy = new LayoutResult();
        copy.placements.addAll(plan.placements);
        copy.links.addAll(plan.links);
        var graph = new Builder(grid);
        var quality = new RouteQuality(grid);
        if (!quality.assess(copy, graph))
            throw new IllegalArgumentException(quality.failure);
        return graph.finish(resource);
    }

    private static <T> List<T> freeze(Collection<T> values) {
        return Collections.unmodifiableList(new ArrayList<>(values));
    }

    static final class Builder {
        final LayoutGrid g;
        final Map<Integer, Producer> producers = new LinkedHashMap<>();
        final Map<Integer, Set<Producer>> sources = new HashMap<>();
        final Map<Integer, Link> links = new LinkedHashMap<>();
        final List<Integer> ends = new ArrayList<>();
        final Map<Integer, Integer> previous = new HashMap<>();
        final Set<Integer> collecting = new HashSet<>();
        final List<Output> outputs = new ArrayList<>();

        Builder(LayoutGrid grid) {
            g = grid;
        }

        void producer(int p) {
            producers.put(p, new Producer(g.anchorX(p), g.anchorY(p), g.unitRate * g.score[p]));
        }

        void direct(int p, int q, float amount) {
            var a = producers.get(p);
            outputs.add(new Output(
                    new Link(a.x, a.y, g.x(q), g.y(q), -1, amount, g.destination[q] ? amount : g.residual[q]),
                    Collections.singletonList(a)));
        }

        void contact(int p, int q) {
            int x = g.x(q), y = g.y(q);
            producers.get(p).contact(x, y, g.x(p), g.y(p), g.side);
            collecting.add(q);
            sources.computeIfAbsent(q, k -> new LinkedHashSet<>()).add(producers.get(p));
        }

        void link(int p, int q, int kind, float flow, float capacity, float demand, boolean continues) {
            links.put(p, new Link(g.x(p), g.y(p), g.x(q), g.y(q), kind, flow, capacity, demand));
            if (!continues) {
                ends.add(p);
                return;
            }
            if (previous.put(q, p) != null)
                collecting.add(q);
            var upstream = sources.get(p);
            if (upstream != null) {
                var other = sources.putIfAbsent(q, upstream);
                if (other != null)
                    other.addAll(upstream);
            }
        }

        ProductionGraph finish(int resource) {
            Set<Integer> tails = new HashSet<>();
            for (int end : ends) {
                if (!sources.containsKey(end))
                    continue; // existing infrastructure repair
                int p = end;
                while (!collecting.contains(p) && previous.containsKey(p)) {
                    // A chain must stay connected through its receiving block.
                    if (links.get(p).kind == 3)
                        break;
                    tails.add(p);
                    p = previous.get(p);
                }
                outputs.add(new Output(links.get(p), freeze(sources.get(p))));
            }
            List<Link> local = new ArrayList<>(), delivery = new ArrayList<>();
            links.forEach((p, link) -> (tails.contains(p) ? delivery : local).add(link));
            return new ProductionGraph(resource, freeze(producers.values()), freeze(local), freeze(outputs),
                    freeze(delivery));
        }
    }
}
