/*
 * Score prospective transport using captured grid data on the worker.
 *
 * Referenced by CollectorNetworkSearch, LayoutSearch, CapacityRouter.
 * Uses LayoutResult, LayoutGrid, PlanTiming.
 */
package mod.planning.layout;

import java.util.*;

/**
 * Worker-side flow estimate. The grid contains game-thread placement and
 * capacity facts. Use mean production over all eligible contacts, independent
 * of construction order.
 */
final class RouteQuality {
    static final float bendCost = 1.5f;
    private final LayoutGrid g;
    private final int[] next, kind, inputs, side;
    private int[] queue;
    private final BitSet touched = new BitSet();
    private final float[] rate;
    private final boolean[] occupied;

    RouteQuality(LayoutGrid grid) {
        g = grid;
        next = new int[g.size];
        kind = new int[g.size];
        inputs = new int[g.size];
        side = new int[g.size];
        rate = new float[g.size];

        occupied = new boolean[g.size];
    }

    float demand(int x, int y) {
        return rate[pos(x, y)];
    }

    int pos(int x, int y) {
        return (y - g.bottom) * g.width + x - g.left;
    }

    private int direction(int delta) {
        return Integer.signum(delta) * (Math.abs(delta) < g.width ? 1 : g.width);
    }

    static boolean senderAccepts(LayoutGrid grid, int delta, int outward) {
        return Integer.signum(delta) * (Math.abs(delta) < grid.width ? 1 : grid.width) != -outward;
    }

    private boolean contact(int q, int outward) {
        return next[q] == 0 && g.residual[q] > 0 && g.requiredTarget[q] != q - outward
                || next[q] != 0 && kind[q] != 2 && kind[q] != 3 && senderAccepts(g, next[q] - q, outward);
    }

    // A receiving endpoint only accepts its linked sender.
    private boolean repair(LayoutResult r, int[] a, int p) {
        int[] dirs = { 1, g.width, -1, -g.width };
        for (int d : dirs) {
            int t = p + d;
            if (next[t] != 0 && kind[t] == 0 && next[t] != p && kind[p] == 0) {
                next[p] = t;
                a[2] = g.x(t);
                a[3] = g.y(t);
                return true;
            }
        }
        for (int d : dirs) {
            int t = p + d;
            if (!g.free[t] || occupied[t] || next[t] != 0 || g.axis[t] != 0 || g.installedPath[t]
                    || g.protectedTiles[t])
                continue;
            for (int e : dirs) {
                int u = t + e;
                if (u == p || next[u] == 0 || kind[u] != 0 || next[u] == p || next[u] == t)
                    continue;
                next[p] = t;
                a[2] = g.x(t);
                a[3] = g.y(t);
                touched.set(t);
                next[t] = u;
                kind[t] = 0;
                r.links.add(new int[] { g.x(t), g.y(t), g.x(u), g.y(u), 0, 0 });
                return true;
            }
        }
        return false;
    }

    // A one-tile slit beside another occupied run strands useful building area.
    private int gap(int p, int d) {
        int q = p + d;
        if (!g.free[q] || next[q] != 0 || occupied[q] || g.destination[q])
            return 0;
        int far = q + d;
        return next[far] != 0 || occupied[far] || g.installedPath[far] ? 1 : 0;
    }

    private boolean blockedDischarge(LayoutResult r, int receiver, int output) {
        for (int[] a : r.links)
            if (a[5] == 1 && pos(a[2], a[3]) == receiver && direction(pos(a[0], a[1]) - receiver) == output - receiver)
                return true;
        return false;
    }

    String failure, breakdown;

    private boolean reject(String reason) {
        failure = reason;
        return false;
    }

    boolean assess(LayoutResult r) {
        return assess(r, null);
    }

    boolean assess(LayoutResult r, ProductionGraph.Builder graph) {
        long started = System.nanoTime();
        try {
            failure = null;
            // Every write, including a partial repair or rejected trial, belongs
            // to a producer cell or a link source. Only reset those positions.
            for (int p = touched.nextSetBit(0); p >= 0; p = touched.nextSetBit(p + 1)) {
                next[p] = kind[p] = inputs[p] = side[p] = 0;
                rate[p] = 0;
                occupied[p] = false;
            }
            touched.clear();
            for (int[] a : r.placements) {
                int p = pos(a[0] + g.offset, a[1] + g.offset);
                for (int d : g.cells) {
                    touched.set(p + d);
                    occupied[p + d] = true;
                }
            }
            for (int[] a : r.links) {
                int p = pos(a[0], a[1]), q = pos(a[2], a[3]);
                if (occupied[p] || next[p] != 0 || occupied[q] || p == q)
                    return reject("Overlapping or duplicate tile");
                touched.set(p);
                next[p] = q;
                kind[p] = a[5];
                if (graph != null && a.length > 6 && a[6] == 1)
                    graph.collecting.add(p);
            }
            r.streams = 0;
            int span = 0, approaches = 0, gaps = 0, blockedPorts = 0, ports = 0, bends = 0, built = 0;
            for (int i = 0; i < r.links.size(); i++) {
                int[] a = r.links.get(i);
                int p = pos(a[0], a[1]), q = next[p];
                if (kind[p] == 1) {
                    if (kind[q] != 3 && kind[q] != 1)
                        return reject("Missing bridge receiver");
                } else if (kind[p] == 3 && blockedDischarge(r, p, q)) {
                    return reject("Discharge toward incoming bridge");
                } else if (kind[q] == 3 || kind[q] == 1 && direction(next[q] - q) == p - q) {
                    if (graph != null || kind[p] != 0 || g.installedPath[p] || !repair(r, a, p))
                        return reject("Invalid bridge input");
                }
            }
            for (int[] a : r.links) {
                int p = pos(a[0], a[1]), q = next[p];
                if (next[q] == 0)
                    r.streams++;
                if (g.needsConstruction(p, q, kind[p]))
                    built++;
                if (kind[p] == 1)
                    span += Math.abs(g.x(p) - g.x(q)) + Math.abs(g.y(p) - g.y(q)) - 2;
                if (!g.installedPath[p] && g.crossesApproach(p, q))
                    approaches++;
                if (!g.installedPath[p])
                    gaps += gap(p, 1) + gap(p, -1) + gap(p, g.width) + gap(p, -g.width);
                if (!g.installedPath[p] && g.throughPort(p, q))
                    blockedPorts++;
                if (a[5] == 2)
                    r.hasCrossing = true;
                if (g.destination[q])
                    ports++;
                else if (next[q] == 0 && g.residual[q] <= 0)
                    return reject("No downstream connection");
                if (next[q] != 0) {
                    inputs[q]++;
                    if (kind[p] != 1 && direction(next[q] - q) != q - p) {
                        if (kind[q] == 2 || next[q] == p)
                            return reject("Invalid junction turn or reversal");
                        side[q]++;
                        bends++;
                    }
                }
            }
            Map<Integer, Float> reused = new HashMap<>();
            for (int[] a : r.placements) {
                int p = pos(a[0] + g.offset, a[1] + g.offset);
                if (graph != null)
                    graph.producer(p);
                if (g.connected[p])
                    continue;
                int count = 0;
                for (int i = 0; i < g.rim.length; i++) {
                    int q = p + g.rim[i];
                    if (g.destination[q] || contact(q, g.outward[i]))
                        count++;
                }
                if (count == 0)
                    return reject("Producer has no outlet at " + a[0] + "," + a[1]);
                for (int i = 0; i < g.rim.length; i++) {
                    int q = p + g.rim[i];
                    float portion = g.unitRate * g.score[p] / count;
                    if (!contact(q, g.outward[i])) {
                        if (graph != null && g.destination[q])
                            graph.direct(p, q, portion);
                        continue;
                    }
                    if (graph != null) {
                        if (next[q] == 0)
                            graph.direct(p, q, portion);
                        else
                            graph.contact(p, q);
                    }
                    if (next[q] == 0) {
                        if (reused.merge(g.suffix[q], portion, Float::sum) > g.residual[q] + .00001f)
                            return reject("Existing route overloaded");
                        continue;
                    }
                    rate[q] += portion;
                    if (next[q] - q != g.outward[i])
                        side[q]++;
                }
            }
            if (queue == null || queue.length < r.links.size())
                queue = new int[r.links.size()];
            int head = 0, tail = 0;
            for (int[] a : r.links) {
                int p = pos(a[0], a[1]);
                if (inputs[p] == 0)
                    queue[tail++] = p;
            }
            float overload = 0, compression = 0;
            while (head < tail) {
                int p = queue[head++], q = next[p];
                float cap = g.residual[p] > 0 ? g.residual[p] : g.beltRate;
                if (g.residual[p] > 0 && rate[p] > cap + .00001f)
                    return reject("Existing conveyor overloaded " + kind[p] + " at " + g.x(p) + "," + g.y(p));
                float flow = Math.min(rate[p], cap);
                if (graph != null)
                    graph.link(p, q, kind[p], flow, cap, rate[p], next[q] != 0);
                overload += rate[p] - flow;
                // Side entry needs more space than rear entry. Contention affects ranking only.
                if (kind[p] == 0 && side[p] > 0 && rate[p] > 0 && cap > 0) {
                    float utilization = flow / cap;

                    compression += side[p] * utilization * utilization * utilization;

                }
                if (next[q] != 0) {
                    rate[q] += flow;
                    if (--inputs[q] == 0)
                        queue[tail++] = q;
                } else if (!g.destination[q]) {
                    float total = reused.merge(g.suffix[q], flow, Float::sum);
                    if (total > g.residual[q] + .00001f)
                        return reject("Shared downstream path overloaded");
                }
            }
            if (tail != r.links.size())
                return reject("Cycle in transport");
            if (g.trace != null)
                breakdown = "Blocked ports " + blockedPorts + " / compression " + compression + " / built " + built
                        + " / bridge blocks " + r.bridgeCount + " / bends " + bends + " / gaps " + gaps
                        + " / sacrificed " + r.sacrificed;
            r.ports = ports;
            r.overload = overload;
            r.penalty = blockedPorts * 24 + compression + built + r.bridgeCount * 3 + bends * bendCost + gaps * 1.1f
                    + span * 1.25f + approaches * 3;
            return true;
        } finally {
            mod.planning.PlanTiming.record("flow", System.nanoTime() - started);
        }
    }
}
