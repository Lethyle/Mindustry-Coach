/*
 * Preserve the original search for case exports, including discarded candidates.
 *
 * Referenced by CandidateRanking and MiningLayout.
 * Uses CompactionLog and immutable TransportNetwork paths.
 */
package mod.mining;

import java.util.*;
import mod.planning.layout.CompactionLog;
import mod.planning.layout.TransportNetwork.Path;

final class CandidateHistory {
    private static final int budget = 1024 * 1024;
    private final List<Snapshot> candidates = new ArrayList<>();
    private boolean truncated;
    long estimatedBytes;

    // Do not retain layouts, placement callbacks, simulation ledgers or world
    // snapshots.
    CandidateHistory(List<MiningLayout> generated) {
        long remaining = budget;
        for (var m : generated) {
            remaining -= 256L + 64L * (m.links.size() + m.drills.size() + m.handoffs.size())
                    + (m.plan == null ? 0 : 80L * m.plan.steps.size())
                    + (m.compaction == null ? 0 : m.compaction.estimatedBytes());
            if (remaining < 0) {
                truncated = true;
                break;
            }
            candidates.add(new Snapshot(m));
            estimatedBytes = budget - remaining;
        }
    }

    private static List<int[]> copy(List<int[]> rows) {
        var result = new ArrayList<int[]>(rows.size());
        for (var row : rows)
            result.add(row.clone());
        return result;
    }

    private static final class Snapshot {
        final String drill, belt;
        final int cost;
        final List<int[]> drills, links;
        final CompactionLog changes;
        final List<Path> paths;
        final int[] placement;
        final String[] blocks, configs;
        final int[] audit;

        Snapshot(MiningLayout m) {
            drill = m.drill == null ? null : m.drill.name;
            belt = m.input == null || m.input.belt == null ? null : m.input.belt.name;
            cost = m.cost;
            drills = copy(m.drills);
            links = copy(m.links);
            changes = m.compaction;
            paths = new ArrayList<>(m.handoffs.values());
            int count = m.plan == null ? 0 : m.plan.steps.size();
            placement = new int[3 * count];
            blocks = new String[count];
            configs = new String[count];
            for (int i = 0; i < count; i++) {
                var step = m.plan.steps.get(i);
                placement[3 * i] = step.x;
                placement[3 * i + 1] = step.y;
                placement[3 * i + 2] = step.rotation;
                blocks[i] = step.block.name;
                configs[i] = String.valueOf(step.config);
            }
            var report = m.evaluation == null ? null : m.evaluation.audit;
            audit = report == null ? null
                    : new int[] { report.startTick, report.endTick, report.converged ? 1 : 0, report.violations };
        }

        void appendTo(StringBuilder text) {
            text.append(" drill=").append(drill).append(" belt=").append(belt).append(" cost=").append(cost)
                    .append("\nDrills ");
            CompactionLog.geometry(text, drills);
            text.append('\n');
            if (changes != null)
                changes.appendTo(text);
            text.append("Final ");
            CompactionLog.geometry(text, links);
            text.append('\n');
            for (var path : paths) {
                text.append("Handoff ").append(path.pos).append(" core=").append(path.core).append(" spare=")
                        .append(path.capacity).append(" path=");
                for (; path != null; path = path.next)
                    text.append(path.pos).append(' ');
                text.append('\n');
            }
            for (int i = 0; i < blocks.length; i++)
                text.append(placement[3 * i]).append(',').append(placement[3 * i + 1]).append(',').append(blocks[i])
                        .append(',').append(placement[3 * i + 2]).append(',').append(configs[i]).append('\n');
            if (audit != null)
                text.append("startTick=").append(audit[0]).append("\nendTick=").append(audit[1]).append("\nseconds=")
                        .append((audit[1] - audit[0]) / 60).append("\nconverged=").append(audit[2] != 0)
                        .append("\nviolations=").append(audit[3]).append('\n');
        }
    }

    String export() {
        var text = new StringBuilder();
        int id = 0;
        for (var candidate : candidates) {
            text.append("Candidate ").append(++id);
            candidate.appendTo(text);
        }
        if (truncated)
            text.append("Candidate detail limit reached\n");
        return text.toString();
    }
}
