/*
 * Adapt the exported transport network to the gameplay label renderer.
 *
 * Referenced by CovePreview.
 * Uses CoveSimulation, FlowLabels, BranchRenderer, OverlaySettings and PlannerSprite.
 */
package mod.ui;

import arc.graphics.Color;
import arc.graphics.g2d.*;
import java.util.*;
import arc.math.geom.Point2;
import mod.planning.layout.ProductionGraph.Link;
import mindustry.world.blocks.production.Drill;
import mod.ui.CoveSimulation.Cell;
import static mindustry.content.Blocks.*;
import static arc.math.geom.Geometry.*;

final class CovePlan {
    private final BranchRenderer branches = new BranchRenderer();
    private static final Color path = Color.valueOf("00d4ff"), collector = Color.valueOf("32cd9c"),
            outlet = Color.valueOf("39bd79"), span = Color.valueOf("c667cb"), drills = Color.valueOf("eeb844");
    private final FlowLabels labels = new FlowLabels();

    private static int key(Cell c) {
        return Point2.pack(c.x, c.y);
    }

    CovePlan() {
        CoveSimulation sample = new CoveSimulation();
        sample.flow.measure();
        var n = new FlowLabels.Network();
        n.rates = new IdentityHashMap<>();
        n.forks = new HashMap<>();
        n.simulated = true;
        n.hasConsumers = true;
        for (Cell c : sample.machinery) {
            if (!c.belt() || c.block == junction || c.outputs.isEmpty())
                continue;
            int k = key(c);
            Cell to = c.outputs.first();
            int tx = to.terminal() ? c.x + d4x(c.dir) : to.x;
            int ty = to.terminal() ? c.y + d4y(c.dir) : to.y;
            int kind = c.device() ? Link.SPLITTER : c.block == itemBridge ? (c.link == null ? 3 : 1) : 0;
            Link e = new Link(c.x, c.y, tx, ty, kind, c.rate, 0);
            n.links.add(e);
            n.open.add(k);
            n.rates.put(e, c.rate);
            if (c.delivery)
                n.delivery.add(e);
            if (c.collection)
                n.exits.add(e);
            if (c.destination())
                n.terminals.add(k);
            if (c.device()) {
                n.devices.add(k);
                for (int i = 1; i < c.outputs.size; i++)
                    n.forks.computeIfAbsent(k, unused -> new ArrayList<>()).add(key(c.outputs.get(i)));
            }
            // Keep both crossing lanes independent.
            if (kind == 0 && (Math.abs(c.x - tx) + Math.abs(c.y - ty) > 1))
                n.crossings.add(k);
        }
        labels.prepare(n);
    }

    private static float port(Cell c, int side) {
        if (c.block == junction || c.terminal())
            return .5f;
        return c.device() ? BranchRenderer.port(c.block, (side - c.dir) & 3) * OverlaySettings.symbolScale : 0;
    }

    void draw(CoveSimulation scene, float left, float bottom, float s, int style, float alpha) {
        for (Cell c : scene.machinery) {
            float x = left + (c.x - scene.originX) * s, y = bottom + (c.y - scene.originY) * s;
            if (c.block instanceof Drill) {
                Draw.color(drills, .12f * alpha);
                Fill.square(x + s / 2, y + s / 2, s * .94f);
                Draw.color(drills, .87f * alpha);
                Lines.stroke(s * .065f);
                OverlaySettings.square(x + s / 2, y + s / 2, s * .94f, s);
            }
            if (!c.belt())
                continue;
            Color color = c.delivery ? path : collector;
            float opacity = .92f * alpha;
            Lines.stroke(s * .065f);
            if (style == 0 || c.block == junction) {
                Draw.color(color, opacity);
                for (int i = 0; i < 4; i++)
                    if ((c.exits & (1 << i)) != 0) {
                        Cell target = scene.grid[c.x + d4x(i)][c.y + d4y(i)];
                        PlacementRenderer.legacyArrow(c.x, c.y, c.x + d4x(i), c.y + d4y(i), s, left - scene.originX * s,
                                bottom - scene.originY * s, port(c, i), port(target, (i + 2) & 3));
                    }
            }
            Draw.color(color, alpha);
            boolean bridge = c.block == itemBridge;
            if (c.block == junction) {
                Draw.color(Color.orange, alpha);

                Lines.square(x, y, s * .5f);
                Lines.stroke(s * .085f);
                Lines.line(x - .32f * s, y, x + .32f * s, y);
                Lines.line(x, y - .32f * s, x, y + .32f * s);
                continue;
            }
            if (style != 0) {
                int mask = c.destination() ? c.mask & ~(1 << c.dir) : c.mask;
                OverlaySettings.channel(style, x, y, s, mask, c.dir, color, opacity, !bridge && !c.device()
                        && !c.destination() && (style != 3 || mask != 5 && mask != 10 || (c.x + c.y) % 5 == 0));
            }
            if (c.device())
                branches.device(c.block, null, x, y, s, c.dir, style);
            if (c.collection) {
                Draw.color(outlet, opacity);
                PlannerSprite.collection.draw(x, y, s, 0);
            }
            if (c.destination()) {
                Draw.color(Color.gold, alpha);
                if (style != 0)
                    PlannerSprite.arrow.draw(x, y, s, c.dir, style);
                PlannerSprite.destination.draw(x, y, s, 0);
            }
        }
        Draw.color(span, alpha);
        for (Cell c : scene.machinery)
            if (c.block == itemBridge)
                branches.bridge(left + (c.x - scene.originX) * s, bottom + (c.y - scene.originY) * s, s, c.bridgeDir,
                        style, c.span());
        Draw.reset();
        labels.drawPreview(left - scene.originX * s, bottom - scene.originY * s, s,
                new arc.math.geom.Rect(left, bottom, scene.columns * s, scene.rows * s));
    }
}
