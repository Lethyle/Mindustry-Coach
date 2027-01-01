/*
 * Keep route changes for case exports without formatting coordinates during planning.
 *
 * Referenced by RouteCompaction and CandidateHistory.
 * Uses LayoutResult and RouteQuality.
 */
package mod.planning.layout;

import java.util.*;

public final class CompactionLog {
    private static final int budget = 64 * 1024;
    private final List<Change> changes = new ArrayList<>();
    private int remaining = budget;
    private boolean truncated;

    // Replace a contiguous range in the last accepted route. Indices preserve
    // order even when a proposal deletes a run or temporarily duplicates a tile.
    private static final class Change {
        final String action, failure;
        final boolean accepted;
        final int first, removed, bridges;
        final float overload, penalty;
        final int[][] rows;

        Change(String action, String failure, boolean accepted, LayoutResult r, int first, int removed, int added) {
            this.action = action;
            this.failure = failure;
            this.accepted = accepted;
            this.first = first;
            this.removed = removed;
            bridges = r.bridgeCount;
            overload = r.overload;
            penalty = r.penalty;
            rows = new int[added][];
            for (int i = 0; i < added; i++)
                rows[i] = r.links.get(first + i).clone();
        }

        void apply(List<int[]> route) {
            route.subList(first, first + removed).clear();
            route.addAll(first, Arrays.asList(rows));
        }
    }

    // Only needed while compacting. The solver can mutate rows in place.
    private List<int[]> current = new ArrayList<>();

    CompactionLog(LayoutResult initial) {
        record("Before", null, true, initial);
    }

    void finish() {
        current = null;
    }

    public int estimatedBytes() {
        return budget - remaining;
    }

    void record(String action, String failure, boolean accepted, LayoutResult proposal) {
        if (truncated)
            return;
        var links = proposal.links;
        int first = 0, end = links.size(), oldEnd = current.size();
        while (first < end && first < oldEnd && Arrays.equals(current.get(first), links.get(first)))
            first++;
        while (end > first && oldEnd > first && Arrays.equals(current.get(oldEnd - 1), links.get(end - 1))) {
            end--;
            oldEnd--;
        }
        int bytes = 96 + (failure == null ? 0 : 2 * failure.length());
        for (int i = first; i < end; i++)
            bytes += 32 + Integer.BYTES * links.get(i).length;
        if (bytes > remaining) {
            truncated = true;
            return;
        }
        remaining -= bytes;
        var change = new Change(action, failure, accepted, proposal, first, oldEnd - first, end - first);
        changes.add(change);
        if (accepted)
            change.apply(current);
    }

    static boolean trial(LayoutResult source, String action, LayoutResult proposal, RouteQuality quality,
            boolean accepted) {
        if (source.log != null)
            source.log.record(action, accepted ? null : quality.failure, accepted, proposal);
        return accepted;
    }

    public static void geometry(StringBuilder text, Iterable<int[]> rows) {
        boolean first = true;
        for (var row : rows) {
            if (!first)
                text.append(';');
            text.append(Arrays.toString(row));
            first = false;
        }
    }

    public void appendTo(StringBuilder text) {
        List<int[]> route = new ArrayList<>();
        for (var change : changes) {
            var trial = change.accepted ? route : new ArrayList<>(route);
            change.apply(trial);
            text.append(change.action);
            if (change != changes.get(0))
                text.append(change.accepted ? " accepted"
                        : change.failure == null ? " rejected by cost or capacity" : " invalid: " + change.failure);
            text.append(" links=").append(trial.size()).append(" bridges=").append(change.bridges).append(" overload=")
                    .append(change.overload).append(" penalty=").append(change.penalty).append('\n');
            geometry(text, trial);
            text.append('\n');
        }
        if (truncated)
            text.append("Trace limit reached\n");
    }
}
