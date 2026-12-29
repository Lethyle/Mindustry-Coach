/*
 * Select atlas masks for planner devices, arrows and nodes by overlay style.
 *
 * Referenced by BranchRenderer, OverlaySettings, PlacementRenderer.
 * Uses Core.atlas, Draw, TextureRegion.
 */
package mod.ui;

import arc.Core;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.TextureRegion;

/**
 * White atlas masks inherit the current plan tint and opacity. One canvas spans
 * one tile unless scaled.
 */
enum PlannerSprite {
    router("router", true), overflow("overflow-gate", true), legacyGate("legacy-overflow-gate"),
    underflow("underflow-gate", true), sorter("sorter", true), inverted("inverted-sorter", true), filter("filter"),
    bridge("bridge", true), span("span", true), arrow("arrow", true), triangle("triangle"), destination("destination"),
    collection("collection"), largeCollection("collection-large"), output("output");

    private final TextureRegion standard, minimal;

    PlannerSprite(String name) {
        this(name, false);
    }

    PlannerSprite(String name, boolean thin) {
        standard = Core.atlas.find("mindustry-coach-planner-" + name);
        minimal = thin ? Core.atlas.find("mindustry-coach-planner-minimal-" + name) : standard;
    }

    void draw(float x, float y, float size, int dir) {
        draw(x, y, size, dir, 0);
    }

    void draw(float x, float y, float size, int dir, int style) {
        Draw.rect(style == 3 ? minimal : standard, x, y, size, size, dir * 90f);
    }
}
