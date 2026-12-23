package mod.planning.layout;

import java.util.Arrays;

/**
 * Reverse shortest-path forest. Each retained tile points strictly closer to a
 * destination.
 */
public final class CollectionRoutes {
    private final LayoutGrid site;
    private final int[] next, queue, depth, directions;
    final boolean[] used;
    private final int[] maxSteps, seeds, targets;
    private int seedCount, range;
    private boolean protect, installedOnly;
    boolean jumpOccupied;
    float reuseDemand;

    private boolean reuse(int p) {
        return reuseDemand > 0 && site.residual[p] >= reuseDemand && site.installedPath[p];
    }

    private final boolean[] receiver;
    int linkCount, sacrificed;

    private boolean open(int p) {
        return (!installedOnly || site.installedPath[p]) && (!protect || !site.protectedTiles[p])
                && (range > 1 ? site.bridgeFree[p] : site.free[p]);
    }

    public CollectionRoutes(LayoutGrid site) {
        this.site = site;
        next = new int[site.size];
        queue = new int[site.size];
        receiver = new boolean[site.size];
        depth = new int[site.size];
        used = new boolean[site.size];
        directions = new int[] { 1, site.width, -1, -site.width };
        maxSteps = new int[4 * site.size];
        seeds = new int[site.size];
        targets = new int[site.size];
        for (int y = 1; y < site.height - 1; y++)
            for (int x = 1; x < site.width - 1; x++) {
                int p = y * site.width + x;
                maxSteps[4 * p] = site.width - 2 - x;
                maxSteps[4 * p + 1] = site.height - 2 - y;
                maxSteps[4 * p + 2] = x - 1;
                maxSteps[4 * p + 3] = y - 1;
                for (int d : directions)
                    if (site.destination[p + d] && site.allows(p, d)
                            && (site.requiredTarget[p] == 0 || site.requiredTarget[p] == p + d)) {
                        seeds[seedCount++] = p;
                        targets[p] = p + d;
                        break;
                    }
            }
    }

    /** Build a reusable forest for arbitrary sources and destinations. */
    public void connect(boolean[] occupied, boolean[] reserved, int range, boolean protect) {
        connect(occupied, reserved, range, protect, false);
    }

    private void connect(boolean[] occupied, boolean[] reserved, int range, boolean protect, boolean installedOnly) {
        this.installedOnly = installedOnly;
        this.range = range;
        this.protect = protect;
        Arrays.fill(next, -1);
        Arrays.fill(receiver, false);
        Arrays.fill(used, false);
        linkCount = sacrificed = 0;
        int tail = 0;
        if (reuseDemand > 0)
            for (int p = 0; p < site.size; p++)
                if (reuse(p) && !occupied[p] && (reserved == null || !reserved[p]) && site.requiredTarget[p] > 0) {
                    next[p] = site.requiredTarget[p];
                    depth[p] = 0;
                    queue[tail++] = p;
                }
        for (int i = 0; i < seedCount; i++) {
            int p = seeds[i];
            if (next[p] >= 0 || !open(p) || occupied[p] || (reserved != null && reserved[p]))
                continue;
            next[p] = targets[p];
            depth[p] = 1;
            queue[tail++] = p;
        }
        int head = 0;
        while (true) {
            for (; head < tail; head++) {
                int p = queue[head];
                for (int i = 0; i < directions.length; i++) {
                    int d = directions[i];
                    if (receiver[p] || reuse(p) && next[p] == p + d)
                        continue;
                    if (site.destination[next[p]] && next[p] - p == d)
                        continue;
                    if (range == 1 && site.axis[p] != 0 && next[p] - p != -d)
                        continue;
                    int limit = Math.min(range, maxSteps[p * 4 + i]);
                    for (int step = 1; step <= limit; step++) {
                        int q = p + step * d;
                        if (range == 1 && !site.allows(q, d))
                            continue;
                        if (next[q] >= 0 || !open(q) || occupied[q] || (reserved != null && reserved[q]))
                            continue;
                        if (installedOnly && site.requiredTarget[q] == 0)
                            continue;
                        if (site.requiredTarget[q] != 0 && site.requiredTarget[q] != p)
                            continue;
                        next[q] = p;
                        depth[q] = depth[p] + 1;
                        queue[tail++] = q;
                    }
                }
            }
            // Only cross an obstruction after exhausting ordinary belt paths.
            if (range != 1 || installedOnly || !site.hasSpans && !jumpOccupied)
                break;
            int previous = tail;
            for (int index = 0; index < previous; index++) {
                int p = queue[index];
                if (reuse(p) || receiver[p] || !site.bridgeFree[p] || site.destination[next[p]]
                        || Math.abs(next[p] - p) != 1 && Math.abs(next[p] - p) != site.width)
                    continue;
                for (int i = 0; i < 4; i++) {
                    int q = site.spans[4 * p + i];
                    if (jumpOccupied && (q == 0 || next[q] >= 0 || occupied[q] || reserved != null && reserved[q])) {
                        q = 0;
                        for (int k = 2; k <= Math.min(site.bridgeRange, maxSteps[4 * p + i]); k++) {
                            int t = p + k * directions[i];
                            if (next[t] < 0 && !occupied[t] && (reserved == null || !reserved[t]) && site.bridgeFree[t]
                                    && site.axis[t] == 0 && open(t)) {
                                q = t;
                                break;
                            }
                        }
                    }
                    if (q == 0 || next[q] >= 0 || occupied[q] || !open(q) || reserved != null && reserved[q])
                        continue;
                    if (next[p] == p + directions[i])
                        continue;
                    next[q] = p;
                    receiver[p] = true;
                    depth[q] = depth[p] + 2;
                    queue[tail++] = q;
                    break;
                }
            }
            if (tail == previous)
                break;
        }
    }

    /**
     * An adjacent belt alone is insufficient. Trace actual directed connections to
     * a destination.
     */
    public static boolean allServed(LayoutGrid site) {
        if (site.fixed.isEmpty() || !site.requireRoute)
            return false;
        boolean[] empty = new boolean[site.size];
        CollectionRoutes paths = new CollectionRoutes(site);
        paths.connect(empty, null, 1, false, true);
        CollectionRoutes spans = null;
        for (int p : site.fixed) {
            boolean direct = false;
            for (int d : site.rim)
                if (site.destination[p + d]) {
                    direct = true;
                    break;
                }
            if (direct || paths.attach(p, false))
                continue;
            if (site.bridgeRange <= 1)
                return false;
            if (spans == null) {
                spans = new CollectionRoutes(site);
                spans.connect(empty, null, site.bridgeRange, false, true);
            }
            if (!spans.attach(p, false))
                return false;
        }
        return true;
    }

    public boolean attach(int origin, boolean commit) {
        int choice = -1, cost = Integer.MAX_VALUE;
        for (int i = 0; i < site.rim.length; i++) {
            int q = origin + site.rim[i], d = site.outward[i];
            if (next[q] < 0 || range == 1 && (site.axis[q] != 0 || receiver[q] && activeSpan(q)))
                continue;
            if (range > 1 && site.destination[next[q]])
                continue;
            int delta = next[q] - q;
            if (Integer.signum(delta) == -Integer.signum(d) && (Math.abs(delta) < site.width) == (Math.abs(d) == 1))
                continue;
            int score = depth[q] + (used[q] ? 0 : 2);
            if (score < cost) {
                cost = score;
                choice = q;
            }
        }
        if (choice < 0)
            return false;
        if (!commit)
            return true;
        while (!site.destination[choice] && !reuse(choice) && !used[choice]) {
            used[choice] = true;
            linkCount++;
            if (site.protectedTiles[choice])
                sacrificed++;
            choice = next[choice];
        }
        return true;
    }

    public void record(LayoutResult layout) {
        if (range > 1) {

            layout.bridgeCount += linkCount;
            layout.bridgesOnOre = sacrificed;
        }
        for (int p = 0; p < used.length; p++)
            if (used[p]) {
                int q = next[p];
                boolean jump = range == 1 && Math.abs(q - p) != 1 && Math.abs(q - p) != site.width;
                boolean exit = range == 1 && receiver[p] && activeSpan(p);
                if (jump || exit)
                    layout.bridgeCount++;
                layout.links.add(new int[] { site.x(p), site.y(p), site.x(q), site.y(q), site.destination[q] ? 1 : 0,
                        jump || range > 1 ? 1 : exit ? 3 : site.junction[p] ? 2 : 0 });
            }
    }

    private boolean activeSpan(int p) {
        if (jumpOccupied)
            for (int d = 0; d < 4; d++) {
                for (int step = 2; step <= Math.min(site.bridgeRange, maxSteps[p * 4 + d]); step++) {
                    int q = p + step * directions[d];
                    if (used[q] && next[q] == p)
                        return true;
                }
            }
        for (int i = 0; i < 4; i++) {
            int q = site.spans[4 * p + i];
            if (q != 0 && used[q] && next[q] == p)
                return true;
        }
        return false;
    }
}
