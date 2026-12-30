/*
 * Draw the Copper Cove settings preview.
 *
 * Referenced by PlannerSettingsUI.
 * Uses CoveSimulation, CovePlan and the game atlas.
 */
package mod.ui.preview;

import mod.ui.*;
import arc.Core;
import arc.util.Log;
import mindustry.Vars;
import java.util.concurrent.CompletableFuture;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.graphics.gl.FrameBuffer;
import arc.math.Mat;
import arc.math.Mathf;
import arc.scene.Element;
import arc.scene.ui.layout.Scl;

public final class CovePreview extends Element {
    public static float aspect() {
        return CoveSimulation.aspect();
    }

    public boolean built() {
        return built;
    }

    public void hover(int style) {
        hover = style;
    }

    private boolean built;
    private int hover = -1;
    private CoveSimulation scene;
    private CovePlan plan;
    private CompletableFuture<CovePlan> measurement;
    private boolean opened;
    private FrameBuffer frame;
    private float time;
    private final Mat projection = new Mat(), transform = new Mat(), identity = new Mat();
    private static final Color frameColor = Color.valueOf("454545");

    private CoveTerrain terrain;
    private CoveBuildings buildings;
    private CoveEffects effects;
    private boolean failed;
    private boolean filtered, nearest;

    private void startPlan() {
        if (measurement == null) {
            measurement = CompletableFuture.supplyAsync(CovePlan::new, Vars.mainExecutor);
            FlowLabels.preloadDigits();
        }
    }

    private boolean ready() {
        if (plan != null)
            return true;
        if (failed)
            return false;
        startPlan();
        if (!measurement.isDone() || !FlowLabels.digitsReady())
            return false;
        try {
            plan = measurement.join();
        } catch (java.util.concurrent.CompletionException ex) {
            failed = true;
            Log.err("Coach preview unavailable", ex);
            return false;
        } finally {
            measurement = null;
        }
        terrain = new CoveTerrain(plan.sample);
        buildings = new CoveBuildings(plan.sample);
        effects = new CoveEffects(plan.sample);
        plan.prepareFont();
        return true;
    }

    public void preload() {
        if (opened || !Vars.state.isMenu() || Vars.ui.loadfrag.shown())
            return;
        try {
            preloadNext();
        } catch (RuntimeException error) {
            Log.warn("Coach preview preload skipped: @", error);
            failed = true;
        }
    }

    private void preloadNext() {
        if (failed)
            return;
        if (ready()) {
            if (terrain.needsWaves() && Core.settings.getBool("animatedwater", true))
                terrain.prepareWaves();
            else if (effects.needsClouds() && Core.settings.getBool("effects", true)
                    && Core.settings.getBool("showweather", true))
                effects.prepareClouds();
            else if (!terrain.prepareNext())
                return;
        }
        if (!failed)
            Core.app.post(this::preload);
    }

    public void show(boolean value) {
        if (!value && built && scene != null)
            scene.reset();
        built = value;
    }

    private boolean closing;

    public void shown() {
        if (closing)
            close();
    }

    public void hidden() {
        if (!opened && frame == null)
            return;
        closing = true;
        Core.app.post(this::finishClose);
    }

    private void finishClose() {
        if (!closing)
            return;
        // The dialog keeps drawing until its hide animation removes it.
        if (Vars.ui.settings.isShown()) {
            Core.app.post(this::finishClose);
            return;
        }
        close();
    }

    private void close() {
        closing = false;
        if (frame != null)
            frame.dispose();
        if (effects != null)
            effects.close();
        if (terrain != null)
            terrain.close();
        filtered = false;
        frame = null;
        if (scene != null)
            scene.reset();
        scene = null;
        time = 0;
        hover = -1;
        built = false;
    }

    public void dispose() {
        close();
        if (terrain != null)
            terrain.dispose();
    }

    private boolean showBuilt() {
        return built && hover < 0;
    }

    @Override
    public void draw() {
        if (!mindustry.Vars.ui.settings.isShown())
            return;
        opened = true;
        if (!ready()) {
            mindustry.ui.Fonts.outline.draw(failed ? "Preview unavailable" : "Loading preview...", x + width / 2,
                    y + height / 2, arc.util.Align.center);
            return;
        }
        scene = plan.sample;
        if (built || time > 0)
            scene.prepare(built);
        float delta = Math.min(.1f, Core.graphics.getDeltaTime());
        time += delta;
        if (showBuilt())
            scene.advance(delta);
        boolean pixels = Core.settings.getBool("pixelate");
        int w = Math.max(2, Math.round(width)), h = Math.max(2, Math.round(height));
        if (pixels) {
            w = Math.min(w, scene.columns * mindustry.Vars.tilesize);
            h = Math.min(h, scene.rows * mindustry.Vars.tilesize);
        }
        Draw.flush();
        projection.set(Draw.proj());
        transform.set(Draw.trans());
        float stroke = Lines.getStroke();
        int color = Draw.getColor().rgba8888();
        boolean scissor = Gl.isEnabled(Gl.scissorTest);
        if (scissor)
            Gl.disable(Gl.scissorTest);
        try {
            if (frame == null)
                frame = new FrameBuffer(w, h);
            if (frame.getWidth() != w || frame.getHeight() != h) {
                frame.resize(w, h);
                filtered = false;
            }
            if (!filtered || nearest != pixels) {
                filtered = true;
                nearest = pixels;
                frame.getTexture().setFilter(pixels ? Texture.TextureFilter.nearest : Texture.TextureFilter.linear);
            }
            frame.begin(Color.black);
            try {
                Draw.trans(identity);
                Draw.proj(0, 0, scene.worldWidth, scene.worldHeight);
                Draw.reset();
                terrain.draw(frame, showBuilt(), time);
                effects.dust(time);
                buildings.draw(showBuilt());
                effects.atmosphere(frame, showBuilt());
                effects.cloudShadows();
                Draw.flush();
            } finally {
                frame.end();
            }
        } finally {
            Draw.trans(transform);
            Draw.proj(projection);
            if (scissor)
                Gl.enable(Gl.scissorTest);
            Lines.stroke(stroke);
            Draw.reset();
            Draw.color(Color.white, parentAlpha);
        }
        float scale = Scl.scl();
        float border = 4 * scale, clip = 14 * scale;
        float l = x - border, r = x + width + border, b = y - border, t = y + height + border;
        float cut = clip + (2f - Mathf.sqrt2) * border;
        Draw.color(frameColor, parentAlpha);
        Fill.quad(l + cut, b, l, b + cut, r, b + cut, r - cut, b);
        Fill.crect(l, b + cut, r - l, t - b - 2 * cut);
        Fill.quad(l, t - cut, l + cut, t, r - cut, t, r, t - cut);
        Draw.color(Color.white, parentAlpha);
        strip(0, clip, clip, 0);
        strip(clip, height - clip, 0, 0);
        strip(height - clip, height, 0, clip);
        Draw.color(color);
        if (!showBuilt())
            plan.draw(scene, x, y, width / scene.columns, hover < 0 ? OverlaySettings.style() : hover, parentAlpha);
        Draw.color(color);
        Lines.stroke(stroke);
    }

    // Keep the texture coordinates continuous across the bevels.
    private void strip(float low, float high, float bottom, float top) {
        float tint = Draw.getColor().toFloatBits();
        float left = bottom / width, right = top / width;
        Fill.quad(frame.getTexture(), x + bottom, y + low, tint, left, low / height, x + top, y + high, tint, right,
                high / height, x + width - top, y + high, tint, 1 - right, high / height, x + width - bottom, y + low,
                tint, 1 - left, low / height);
    }

}
