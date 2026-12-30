/*
 * Cache plan connections, junction masks and the current edit geometry.
 *
 * Referenced by PlacementRenderer.
 * Uses BuildPlan, OverlayDrawing.
 */
package mod.ui;

import static mod.ui.OverlayDrawing.*;
import mod.HeatmapGenerator;
import mod.planning.BuildPlan;
import mod.planning.PlanStep;

final class OverlayGeometry {
    final arc.struct.IntIntMap inputs = new arc.struct.IntIntMap();
    final arc.struct.IntIntMap bridgeInputs = new arc.struct.IntIntMap();
    final arc.struct.IntIntMap previewBridges = new arc.struct.IntIntMap();
    final arc.struct.IntIntMap faces = new arc.struct.IntIntMap();

    final arc.struct.IntIntMap previewFaces = new arc.struct.IntIntMap();

    private void connect(arc.struct.IntIntMap faces, int x, int y, int dir) {
        int k = arc.math.geom.Point2.pack(x, y);
        faces.put(k, faces.get(k, 0) | (1 << dir));
    }

    final arc.struct.IntSet junctions = new arc.struct.IntSet(), previewJunctions = new arc.struct.IntSet();
    final arc.struct.IntSet local = new arc.struct.IntSet(), exits = new arc.struct.IntSet();
    final arc.struct.IntSet highlightedRun = new arc.struct.IntSet();
    private mod.mining.ConveyorEdit highlightedEdit;
    private Object highlightedPath;
    final arc.struct.IntSet previewTiles = new arc.struct.IntSet();
    private java.util.List<int[]> drawnPath;

    void rebuild(BuildPlan plan, boolean diagnostic) {
        local.clear();
        exits.clear();
        if (!diagnostic && HeatmapGenerator.layout.editable()) {
            var graph = HeatmapGenerator.layout.graph();
            for (var a : graph.collection)
                local.add(arc.math.geom.Point2.pack(a.x, a.y));
            for (var e : graph.collectionEnds())
                if (e.kind >= 0)
                    exits.add(arc.math.geom.Point2.pack(e.x, e.y));
        }
        drawnPath = null;
        faces.clear();
        inputs.clear();
        bridgeInputs.clear();
        for (var st : plan.steps) {
            var out = st.output;
            if (out == null)
                continue;
            int dest = arc.math.geom.Point2.pack(out.x, out.y);
            if (out.span) {
                bridgeInputs.put(dest, direction(st.x, st.y, out.x, out.y));
            } else
                inputs.put(dest, st.outputDirection());
        }
        for (var st : plan.steps)
            if (st.output != null && !st.output.span) {
                int dir = st.outputDirection();
                if (dir >= 0) {
                    connect(faces, st.x, st.y, dir);
                    connect(faces, st.output.x, st.output.y, (dir + 2) % 4);
                }
            }
        var layout = HeatmapGenerator.layout;
        if (!diagnostic)
            for (var fork : layout.forks.entrySet())
                for (int side : fork.getValue()) {
                    int x = arc.math.geom.Point2.x(fork.getKey()), y = arc.math.geom.Point2.y(fork.getKey());
                    int u = arc.math.geom.Point2.x(side), v = arc.math.geom.Point2.y(side);
                    int dir = direction(x, y, u, v);
                    inputs.put(side, dir);
                    connect(faces, x, y, dir);
                    connect(faces, u, v, (dir + 2) % 4);
                }
        junctions.clear();
        for (PlanStep step : plan.steps)
            if (step.block == mindustry.content.Blocks.junction)
                junctions.add(arc.math.geom.Point2.pack(step.x, step.y));
    }

    void preview(BuildPlan plan, mod.mining.MiningLayout current, mod.mining.ConveyorEdit gesture,
            mod.mining.ConveyorEdit highlight) {
        var activePath = highlight == null ? null : highlight.path();
        if (highlight != highlightedEdit || highlightedPath != activePath) {
            highlightedPath = activePath;
            highlightedEdit = highlight;
            highlightedRun.clear();
            if (highlight != null && !highlight.endpoint && !highlight.output())
                for (var link : highlight.highlight())
                    if (activePath.isEmpty() || !highlight.replaced(link.x, link.y))
                        highlightedRun.add(arc.math.geom.Point2.pack(link.x, link.y));
        }
        var preview = gesture == null ? null : gesture.path();
        if (drawnPath != preview) {
            drawnPath = preview;
            previewTiles.clear();
            previewJunctions.clear();
            previewBridges.clear();
            if (preview != null && !preview.isEmpty()) {
                // Only vacated tiles use the original connection masks.
                previewFaces.clear();
                for (var step : plan.steps)
                    if (step.output != null && !step.output.span && !gesture.replaced(step.x, step.y))
                        previewEdge(step.x, step.y, step.output.x, step.output.y);
                for (var entry : current.forks.entrySet()) {
                    int x = arc.math.geom.Point2.x(entry.getKey()), y = arc.math.geom.Point2.y(entry.getKey());
                    boolean moved = gesture.movingDevice() && x == gesture.origin.x && y == gesture.origin.y;
                    for (int side : moved ? gesture.previewOutlets() : entry.getValue())
                        previewEdge(moved ? gesture.target().x : x, moved ? gesture.target().y : y,
                                arc.math.geom.Point2.x(side), arc.math.geom.Point2.y(side));
                }
                previewEdges(gesture.offset(), gesture);
                previewEdges(preview, gesture);
            }
        }
    }

    private void previewEdges(java.util.List<int[]> run, mod.mining.ConveyorEdit gesture) {
        for (

        var link : run) {
            if (link[5] == 2)
                previewJunctions.add(arc.math.geom.Point2.pack(link[0], link[1]));
            if (link[5] == 1)
                previewBridges.put(arc.math.geom.Point2.pack(link[2], link[3]),
                        direction(link[0], link[1], link[2], link[3]));
            previewTiles.add(arc.math.geom.Point2.pack(link[0], link[1]));
            if (link[4] == 1 && (gesture.endpoint || gesture.branch))
                continue;
            previewEdge(link[0], link[1], link[2], link[3]);
        }
    }

    private void previewEdge(int x, int y, int u, int v) {
        if (Math.abs(x - u) + Math.abs(y - v) != 1)
            return;
        int dir = direction(x, y, u, v);
        connect(previewFaces, x, y, dir);
        connect(previewFaces, u, v, (dir + 2) % 4);
    }

}
