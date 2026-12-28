/*
 * Record decisions during local layout replay without submitting construction.
 *
 * Referenced by PlanningCase, LayoutFixture, PlanDebug.
 * Uses LayoutResult, RouteQuality.
 */
package mod.planning.layout;

import java.util.*;
import java.io.*;

/**
 * Per-replay history, independent of the game world and native construction
 * queue.
 */
public final class LayoutTrace {
    public static final class Frame {
        public final String name;
        public final LayoutResult view = new LayoutResult();
        public float[] demand;

        Frame(LayoutResult r, String label) {
            name = label;
            view.coverage = r.coverage;
            for (int[] a : r.placements)
                view.placements.add(a.clone());
            for (int[] a : r.links)
                view.links.add(a.clone());
        }
    }

    public static final class Candidate {
        public final List<Frame> stages = new ArrayList<>();
        public String decision = "Unranked";
        public String metrics = "", breakdown = "";
    }

    public final List<Candidate> candidates = new ArrayList<>();
    private final IdentityHashMap<LayoutResult, Candidate> active = new IdentityHashMap<>();
    public Candidate selected;
    private int remaining = 250000;
    public int omitted;
    String routeNeighbors = "";

    public void begin(LayoutResult r, String label) {
        Candidate c = new Candidate();
        active.put(r, c);
        if (remaining > 0)
            candidates.add(c);
        stage(r, "Placement");
        c.stages.get(0).view.links.clear();
        if (!r.links.isEmpty())
            stage(r, label);
    }

    void stage(LayoutResult r, String label) {
        Candidate c = active.get(r);
        if (c == null)
            return;
        remaining -= r.links.size() + r.placements.size();
        c.stages.add(new Frame(r, label));
    }

    void discard(LayoutResult r) {
        Candidate c = active.remove(r);
        if (c != null)
            c.decision = "Skipped before scoring";
    }

    void assessed(LayoutResult r, boolean valid, boolean wins, RouteQuality quality, String criterion) {
        Candidate c = active.get(r);
        if (c == null)
            return;
        stage(r, valid ? "Flow assessment" : "Failed assessment");
        if (valid) {
            Frame f = c.stages.get(c.stages.size() - 1);
            f.demand = new float[r.links.size()];
            int i = 0;
            for (int[] a : r.links)
                f.demand[i++] = quality.demand(a[0], a[1]);
            c.breakdown = quality.breakdown;
            c.metrics = "ports " + r.ports + " / streams " + r.streams + " / estimated overload " + r.overload
                    + " / penalty " + r.penalty;
        }
        c.decision = !valid ? "Rejected / " + quality.failure : (wins ? "Led / " : "Lost / ") + criterion;
        if (wins) {
            if (selected != null && !candidates.contains(selected))
                omitted++;
            if (selected != null && selected.decision.startsWith("Selected / "))
                selected.decision = selected.decision.substring("Selected / ".length());
            selected = c;
        } else if (!candidates.contains(c))
            omitted++;
        active.remove(r);
    }

    void winner(LayoutResult r, String name) {
        if (selected == null) {
            selected = new Candidate();
            candidates.add(selected);
        }
        if (!candidates.contains(selected))
            candidates.add(selected);
        if (!selected.decision.startsWith("Selected"))
            selected.decision = "Selected / " + selected.decision;
        remaining -= r.links.size() + r.placements.size();
        if (remaining >= 0 || !name.equals("Shortcut")) {
            Frame snapshot = new Frame(r, name);
            for (Frame f : selected.stages)
                if (f.demand != null && same(f.view, r.placements, r.links)) {
                    snapshot.demand = f.demand;
                    break;
                }
            selected.stages.add(snapshot);
        } else
            omitted++;
    }

    public void finish() {
        active.clear();
    }

    public void published(List<int[]> placements, List<int[]> links, int coverage) {
        LayoutResult snapshot = new LayoutResult();
        snapshot.coverage = coverage;
        snapshot.placements.addAll(placements);
        snapshot.links.addAll(links);
        selected = new Candidate();
        selected.decision = "Published plan";
        selected.stages.add(new Frame(snapshot, "Published layout"));
        candidates.add(selected);
    }

    public static boolean same(LayoutResult r, List<int[]> placements, List<int[]> links) {
        return Arrays.deepEquals(r.placements.toArray(), placements.toArray())
                && Arrays.deepEquals(r.links.toArray(), links.toArray());
    }

    public void report(PrintWriter w) {
        w.println("Omitted records " + omitted);
        if (!routeNeighbors.isEmpty())
            w.println("Route neighbors (independent coverage) " + routeNeighbors);
        w.println("Edges [x,y,nextX,nextY,terminal,kind] 0 belt 1 sender 2 junction 3 receiver");
        int i = 0;
        for (Candidate c : candidates) {
            w.println("Candidate " + (++i) + " " + c.decision + " " + c.metrics);
            w.println(c.breakdown);
            int j = 0;
            for (Frame f : c.stages) {
                w.println("Stage " + (++j) + " " + f.name + " coverage " + f.view.coverage);
                w.println("Placements " + Arrays.deepToString(f.view.placements.toArray()));
                w.println("Links " + Arrays.deepToString(f.view.links.toArray()));
                if (f.demand != null)
                    w.println("Estimated incoming items/s " + Arrays.toString(f.demand));
            }
        }
    }
}
