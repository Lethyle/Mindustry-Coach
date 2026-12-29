/*
 * Align branch symbols with belt connections and draw bridge spans between endpoints.
 *
 * Referenced by PlacementRenderer.
 * Uses OverlaySettings, PlannerSprite.
 */
package mod.ui;

import arc.graphics.g2d.*;
import mindustry.content.Blocks;
import mindustry.type.Item;
import mindustry.world.Block;

/**
 * Legacy connection points and bridge spans use the same local axes as the
 * east-facing sprites.
 */
final class BranchRenderer {
    private static final float filterRadius = .22f;

    /**
     * Legacy belt strokes terminate at the glyph contour, in local tile
     * coordinates.
     */
    static float port(Block block, int side) {
        boolean lateral = (side & 1) != 0;
        if (block == Blocks.router)
            return .30f;
        if (block == Blocks.overflowGate)
            return lateral ? .26f : side == 0 ? .18f : .23f;
        if (block == Blocks.underflowGate)
            return side == 2 ? .23f : .21f;
        if (block == Blocks.invertedSorter)
            return lateral ? .36f : filterRadius;
        return lateral ? filterRadius : .36f;
    }

    void device(Block block, Item filter, float x, float y, float s, int dir, int style) {
        if (filter != null && (block == Blocks.sorter || block == Blocks.invertedSorter)) {
            var color = Draw.getColor().cpy();
            Draw.color(filter.color, color.a);
            PlannerSprite.filter.draw(x, y, s, 0);
            Draw.color(color);
        }
        var sprite = block == Blocks.router ? PlannerSprite.router
                : block == Blocks.overflowGate ? (style == 0 ? PlannerSprite.legacyGate : PlannerSprite.overflow)
                        : block == Blocks.underflowGate ? PlannerSprite.underflow
                                : block == Blocks.invertedSorter ? PlannerSprite.inverted : PlannerSprite.sorter;
        sprite.draw(x, y, s, dir, style);
    }

    void bridge(float x, float y, float s, int dir, int style, int length) {
        PlannerSprite.bridge.draw(x, y, s, dir, style);
        if (length <= 0)
            return;
        float dx = arc.math.geom.Geometry.d4x(dir) * s, dy = arc.math.geom.Geometry.d4y(dir) * s;
        float old = Lines.getStroke();
        Lines.stroke(OverlaySettings.stroke(s * (style == 3 ? .045f : .065f)));
        Lines.line(x + .28f * dx, y + .28f * dy, x + (length - .28f) * dx, y + (length - .28f) * dy, false);
        Lines.stroke(old);
        PlannerSprite.span.draw(x + .53f * length * dx, y + .53f * length * dy, s, dir, style);
    }
}
