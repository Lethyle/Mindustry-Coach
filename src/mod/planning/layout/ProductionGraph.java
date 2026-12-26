package mod.planning.layout;

import java.util.*;

/**
 * Immutable partition of one validated, directed transport network.
 * Each output is the final collecting tile before an independent delivery run.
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

    public static final class Producer {
        public final int x;
        public final int y;
        public final float supply;
        final List<int[]> contacts = new ArrayList<>();

        private Producer(int x, int y, float supply) {
            this.x = x;
            this.y = y;
            this.supply = supply;
        }
    }

    public static final class Link {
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
     * Reverse independent straight pickup rows as a candidate. The normal
     * route evaluator recalculates flow and validates every downstream tile.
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
        return at.isEmpty() ? Optional.of(new ProductionGraph(resource, producers, freeze(rows),
                freeze(ports), Collections.emptyList())) : Optional.empty();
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
                if (a.x < grid.left + 1 || a.x >= grid.left + grid.width - 1
                        || a.y < grid.bottom + 1 || a.y >= grid.bottom + grid.height - 1
                        || a.tx < grid.left || a.tx >= grid.left + grid.width
                        || a.ty < grid.bottom || a.ty >= grid.bottom + grid.height
                        || a.kind < 0 || a.kind > 3 || !grid.allows(p, q - p)
                        || grid.requiredTarget[p] != 0 && grid.requiredTarget[p] != q
                        || a.kind == 0 && !grid.free[p] && !grid.installedPath[p]
                        || a.kind == 2 && !grid.junction[p] && !grid.existingJunctions.get(p)
                        || a.kind == 1 && (!grid.bridgeFree[p] || !grid.bridgeFree[q]
                                || a.tx != a.x && a.ty != a.y
                                || Math.abs(a.tx - a.x) + Math.abs(a.ty - a.y) > grid.bridgeRange)
                        || a.kind != 1 && Math.abs(a.tx - a.x) + Math.abs(a.ty - a.y) != 1)
                    throw new IllegalArgumentException("Invalid route geometry");
                plan.links.add(new int[] { a.x, a.y, a.tx, a.ty, grid.destination[q] ? 1 : 0, a.kind });
            }
        }
        return analyze(grid, plan, resource);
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
            outputs.add(new Output(new Link(a.x, a.y, g.x(q), g.y(q), -1, amount,
                    g.destination[q] ? amount : g.residual[q]), Collections.singletonList(a)));
        }

        void contact(int p, int q) {
            int x = g.x(q), y = g.y(q);
            producers.get(p).contacts
                    .add(new int[] { x, y, Integer.compare(x, Math.max(g.x(p), Math.min(x, g.x(p) + g.side - 1))),
                            Integer.compare(y, Math.max(g.y(p), Math.min(y, g.y(p) + g.side - 1))) });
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
            return new ProductionGraph(resource, freeze(producers.values()), freeze(local),
                    freeze(outputs), freeze(delivery));
        }
    }
}
