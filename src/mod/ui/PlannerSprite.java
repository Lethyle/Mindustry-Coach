/*
 * Select atlas masks for planner devices, arrows and nodes by overlay style.
 *
 * Referenced by BranchRenderer, OverlaySettings, PlacementRenderer.
 * Uses Core.atlas, Draw, TextureRegion.
 */
package mod.ui;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.TextureRegion;

/**
 * White atlas masks inherit the current plan tint and opacity. One canvas spans
 * one tile unless scaled.
 */
enum PlannerSprite {
    junction("junction", true), router("router", true), overflow("overflow-gate", true),
    legacyGate("legacy-overflow-gate"), underflow("underflow-gate", true), sorter("sorter", true),
    inverted("inverted-sorter", true), filter("filter"), bridge("bridge", true), span("span", true),
    arrow("arrow", true), triangle("triangle"), destination("destination"), collection("collection"),
    largeCollection("collection-large"), output("output");

    private final TextureRegion standard, minimal, outline, minimalOutline;

    PlannerSprite(String name) {
        this(name, false);
    }

    PlannerSprite(String name, boolean thin) {
        standard = Core.atlas.find("mindustry-coach-planner-" + name);
        minimal = thin ? Core.atlas.find("mindustry-coach-planner-minimal-" + name) : standard;
        outline = name.equals("filter") ? null : Core.atlas.find("mindustry-coach-planner-" + name + "-outline");
        minimalOutline = thin ? Core.atlas.find("mindustry-coach-planner-minimal-" + name + "-outline") : outline;
    }

    void draw(float x, float y, float size, int dir) {
        draw(x, y, size, dir, 0);
    }

    void draw(float x, float y, float size, int dir, int style) {
        draw(x, y, size, dir, style, null);
    }

    void draw(float x, float y, float size, int dir, int style, Color item) {
        if (this != destination && this != output && this != collection && this != largeCollection)
            size *= OverlaySettings.symbolScale;
        float alpha = Draw.getColor().a;
        int tint = Draw.getColor().rgba8888();
        if (outline != null && OverlaySettings.contrast()) {
            Draw.color(OverlaySettings.ink, alpha * .54f);
            TextureRegion mask = style == 3 ? minimalOutline : outline;
            float extent = size * mask.width / standard.width;
            Draw.rect(mask, x, y, extent, extent, dir * 90f);
            Draw.color(tint);
        }
        if (item != null) {
            Draw.color(item, alpha);
            Draw.rect(filter.standard, x, y, size, size);
            Draw.color(tint);
        }
        Draw.rect(style == 3 ? minimal : standard, x, y, size, size, dir * 90f);
    }
}
