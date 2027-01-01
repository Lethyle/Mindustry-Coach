/*
 * Place fixed-size readings along visible runs in destination priority order.
 *
 * Referenced by FlowLabels.
 * Uses FlowLabels, ProductionGraph.Link.
 */
package mod.ui;

import arc.Core;
import arc.math.geom.Point2;
import arc.math.geom.Rect;
import java.util.*;
import mod.planning.layout.ProductionGraph.Link;
import static mod.ui.FlowLabels.*;

final class FlowLabelLayout {
    private final List<Rect> markersPool = new ArrayList<>(), used = new ArrayList<>();
    private final Map<Integer, Link> edges, owners, inlets;
    private final Set<Integer> merges;
    private final Set<Link> ends;
    private int markers;
    private boolean screen;
    private float tile, span, cx, cy, halfW, halfH;

    FlowLabelLayout(Map<Integer, Link> edges, Map<Integer, Link> owners, Map<Integer, Link> inlets, Set<Integer> merges,
            Set<Link> ends) {
        this.edges = edges;
        this.owners = owners;
        this.inlets = inlets;
        this.merges = merges;
        this.ends = ends;
    }

    void begin(boolean screen, float tile, float span, float cx, float cy, float halfW, float halfH) {
        this.screen = screen;
        this.tile = tile;
        this.span = span;
        this.cx = cx;
        this.cy = cy;
        this.halfW = halfW;
        this.halfH = halfH;
        used.clear();
        for (var edge : edges.values()) {
            if (!ends.contains(edge) && edge.kind == 0 && owners.get(key(edge)) != edge)
                continue;
            int i = used.size();
            if (i == markersPool.size())
                markersPool.add(new Rect());
            float x = edge.x * tile, y = edge.y * tile;
            if (screen) {
                var center = Core.camera.project(x, y);
                x = center.x;
                y = center.y;
            }
            used.add(markersPool.get(i).setCentered(x, y, span * .85f, span * .85f));
        }
        markers = used.size();
    }

    void reserve(Rect r) {
        used.add(r);
    }

    boolean place(Link e, Link inlet, Rect box, float x, float y, float w, float h, float length, boolean overview) {
        boolean fits = false;
        if (ends.contains(e)) {
            int dx = inlet == null ? 0 : Integer.signum(inlet.x - e.x);
            int dy = inlet == null ? 0 : Integer.signum(inlet.y - e.y);
            int count = 0;
            for (int i = 1; inlet != null && i <= 4; i++) {
                var link = edges.get(Point2.pack(e.x + dx * i, e.y + dy * i));
                if (link == null || link.kind != 0 || ends.contains(link) || owners.get(key(link)) == link
                        || link.tx != link.x - dx || link.ty != link.y - dy)
                    break;
                count++;
            }
            float along = dx == 0 ? h : w;
            float preferred = count == 0 ? 0 : Math.min((count + 1) * span, .88f * span + along) / 2;
            float limit = Math.max(preferred, count * span);
            if (screen && inlet != null) {
                var upstream = Core.camera.project(inlet.x * tile, inlet.y * tile);
                float vx = upstream.x - x, vy = upstream.y - y;
                float distance = (float) Math.hypot(vx, vy);
                float fraction = distance == 0 ? 0 : Math.min((count + 1) * .5f, .44f + length / (2 * distance));
                box.setCentered(x + vx * fraction, y + vy * fraction, w, h);
            } else {
                box.setCentered(x + dx * preferred, y + dy * preferred, w, h);
                // Only earlier destination readings can displace a destination.
                for (int i = 0; i <= 8 && used.size() > markers; i++) {
                    float distance = i == 0 ? preferred : (i % 2 == 1 ? limit * (9 - i) / 8 : preferred * (8 - i) / 8);
                    box.setCentered(x + dx * distance, y + dy * distance, w, h);
                    boolean clear = true;
                    for (int k = markers; k < used.size(); k++)
                        if (used.get(k).overlaps(box)) {
                            clear = false;
                            break;
                        }
                    if (clear)
                        break;
                    box.setCentered(x + dx * preferred, y + dy * preferred, w, h);
                }
            }
            fits = true;
        }
        int stepX = Integer.signum(e.tx - e.x), stepY = Integer.signum(e.ty - e.y);
        int back = 0, forward = 0;
        if (!fits && !screen) {
            // Search along one continuous run, stopping at turns, merges and devices.
            Link cursor = e;
            while (back < 3 && cursor.kind == 0 && !merges.contains(key(cursor)) && owners.get(key(cursor)) != cursor) {
                Link prev = inlets.get(key(cursor));
                if (prev == null || prev.kind != 0 || prev.x != cursor.x - stepX || prev.y != cursor.y - stepY)
                    break;
                back++;
                cursor = prev;
            }
            cursor = e;
            while (forward < 3 && cursor.kind != 1 && cursor.tx == cursor.x + stepX && cursor.ty == cursor.y + stepY) {
                Link after = edges.get(next(cursor));
                if (after == null || after.kind != 0 || merges.contains(key(after)) || owners.get(key(after)) == after
                        || ends.contains(after))
                    break;
                forward++;
                cursor = after;
            }
        }
        // Let the far end of the text extend past the first bend without searching the
        // next run.
        boolean outlet = !fits && !screen && !overview && owners.get(key(e)) == e;
        for (int i = 0; !fits && i < (screen || outlet ? 1 : 13); i++) {
            float offset = (i % 2 == 0 ? 1 : -1) * ((i + 1) / 2) * .5f * tile;
            if (i > 0 && (offset < -back * tile || offset > forward * tile))
                continue;
            if (outlet)
                offset = length / 2 + span * .44f;
            else if (!overview
                    && (offset - length / 2 < (-back - .5f) * tile || offset + length / 2 > (forward + .5f) * tile))
                continue;
            if (overview) {
                box.setCentered(x + stepX * offset, y + stepY * offset, w, h);
                if (screen
                        ? box.x < 0 || box.y < 0 || box.x + w > Core.graphics.getWidth()
                                || box.y + h > Core.graphics.getHeight()
                        : Math.abs(box.x + w / 2 - cx) + w / 2 > halfW || Math.abs(box.y + h / 2 - cy) + h / 2 > halfH)
                    continue;
            } else
                box.setCentered(x + stepX * offset, y + stepY * offset, w, h);
            fits = true;
            for (int index = 0; index < used.size(); index++)
                if (used.get(index).overlaps(box)) {
                    fits = false;
                    break;
                }
            if (fits)
                break;
        }
        return fits;
    }
}
