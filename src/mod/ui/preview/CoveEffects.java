/*
 * Render dust, production particles, bloom and cloud shadows.
 *
 * Referenced by CovePreview.
 * Uses CoveSimulation.
 */
package mod.ui.preview;

import arc.Core;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.graphics.gl.FrameBuffer;
import arc.math.Mathf;
import mod.ui.preview.CoveSimulation.Cell;
import static mindustry.content.Blocks.*;
import static arc.math.geom.Geometry.*;

final class CoveEffects {
    private final CoveSimulation scene;

    CoveEffects(CoveSimulation scene) {
        this.scene = scene;
    }

    private TextureRegion clouds;
    private Bloom glow;
    private static final Color sandDust = Color.valueOf("ffe6ba");

    void prepareClouds() {
        if (clouds == null)
            clouds = new TextureRegion(Core.assets.get("sprites/clouds.png", Texture.class));
    }

    private final arc.math.Rand wind = new arc.math.Rand(1739);
    private final Grain[] grains = new Grain[48];

    private final class Grain {
        float x, y, start, life, speed, rise, radius, opacity;

        void reset(boolean initial) {
            x = wind.random(scene.worldWidth);
            y = wind.random(scene.worldHeight);
            life = wind.random(5f, 13f);
            start = time - (initial ? wind.random(life) : 0f);
            speed = wind.random(12f, 27f);
            rise = wind.random(1f, 9f);
            radius = wind.random(1f, 2.1f);
            opacity = wind.random(.21f, .48f);
        }
    }

    void cloudShadows() {
        if (!Core.settings.getBool("effects", true) || !Core.settings.getBool("showweather", true))
            return;
        prepareClouds();
        float w = scene.worldWidth, h = scene.worldHeight;
        float u = -time * .023f, v = -time * .006f;
        clouds.set(u, v, u + 1f, v + h / w);
        Draw.color(.12f, .15f, .24f, .115f);
        Draw.rect(clouds, w / 2, h / 2, w, h);
        Draw.reset();
    }

    void dust(float time) {
        this.time = time;
        if (!Core.settings.getBool("effects", true) || !Core.settings.getBool("showweather", true))
            return;
        for (int i = 0; i < grains.length; i++) {
            Grain g = grains[i];
            if (g == null) {
                g = grains[i] = new Grain();
                g.reset(true);
            }
            if (time < g.start || time - g.start >= g.life)
                g.reset(false);
            float age = time - g.start;
            Draw.color(sandDust, g.opacity * Mathf.sin(age / g.life * Mathf.pi));
            Fill.circle((g.x + age * g.speed) % scene.worldWidth, (g.y + age * g.rise) % scene.worldHeight, g.radius);
        }
        Draw.reset();
    }

    private boolean emitting(Cell c) {
        return c.block == graphitePress ? c.progress < 14 && c.delivered > 0 : c.progress < 22;
    }

    void atmosphere(FrameBuffer frame, boolean built) {
        if (!built || !Core.settings.getBool("effects", true))
            return;
        boolean active = false;
        for (Cell c : scene.emitters)
            if (emitting(c)) {
                active = true;
                break;
            }
        if (!active)
            return;
        boolean bloom = Core.settings.getBool("bloom");
        if (bloom) {
            Draw.flush();
            if (glow == null)
                glow = new Bloom(frame.getWidth(), frame.getHeight(), true, true);
            else
                glow.resize(frame.getWidth(), frame.getHeight());
            glow.setBloomIntensity(1 + Core.settings.getInt("bloomintensity", 6) / 4f);
            glow.blurPasses = Core.settings.getInt("bloomblur", 1);
            glow.capture();
        }
        try {
            for (Cell c : scene.emitters) {
                if (!emitting(c))
                    continue;
                if (c.block == graphitePress) {
                    Draw.color(Color.white, (1 - c.progress / 14) * .45f);
                    Fill.circle(scene.px(c) + 16, scene.py(c) + 16, 4 + c.progress * .52f);
                } else {
                    float u = c.progress / 22;
                    Draw.color(Color.white, (1 - u) * .85f);
                    Fill.square(scene.px(c) + 16, scene.py(c) + 16, 3 + u * 7, 45);
                }
            }
            Draw.reset();
        } finally {
            if (bloom) {
                Draw.flush();
                glow.render();
            }
        }
    }

    private float time;

    boolean needsClouds() {
        return clouds == null;
    }

    void close() {
        if (glow != null)
            glow.dispose();
        glow = null;
    }
}
