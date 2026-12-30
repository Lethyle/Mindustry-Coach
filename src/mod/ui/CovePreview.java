/*
 * Draw the Copper Cove settings preview.
 *
 * Referenced by OverlaySettings.
 * Uses CoveSimulation, CovePlan and the game atlas.
 */
package mod.ui;

import arc.Core;
import arc.util.Log;
import mindustry.Vars;
import java.util.concurrent.CompletableFuture;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.graphics.gl.FrameBuffer;
import arc.math.Mat;
import arc.math.geom.Point2;
import arc.math.Mathf;
import arc.scene.Element;
import arc.scene.ui.layout.Scl;
import mindustry.world.Block;
import mindustry.world.blocks.environment.Floor;
import mindustry.world.draw.DrawTurret;
import mindustry.world.blocks.defense.turrets.Turret;
import mindustry.graphics.Drawf;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.Drill;
import mod.ui.CoveSimulation.Cell;
import static mindustry.content.Blocks.*;
import static arc.math.geom.Geometry.*;

final class CovePreview extends Element {
    boolean built;
    int hover = -1;
    private CoveSimulation scene;
    private CovePlan plan;
    private CompletableFuture<CovePlan> measurement;
    private boolean opened;
    private FrameBuffer frame;
    private SpriteCache terrain;
    private int landLayer, rockLayer, waterLayer;
    private TextureRegion clouds;
    private Bloom glow;
    private Texture planShadows, builtShadows, darkness;
    private FrameBuffer sea;
    private boolean waterReady;
    private arc.graphics.gl.Shader waves;
    private float time;
    private final Mat projection = new Mat(), transform = new Mat(), identity = new Mat();
    private static final Color sandDust = Color.valueOf("ffe6ba");

    private void prepareWaves() {
        if (waves == null)
            waves = new arc.graphics.gl.Shader(Core.files.internal("shaders/screenspace.vert"),
                    Core.files.internal("shaders/water.frag")) {
                public void apply() {
                    setUniformf("u_resolution", scene.columns * mindustry.Vars.tilesize,
                            scene.rows * mindustry.Vars.tilesize);
                    setUniformf("u_campos", scene.originX * mindustry.Vars.tilesize,
                            scene.originY * mindustry.Vars.tilesize);
                    setUniformf("u_time", time * 60);
                }
            };
    }

    private void prepareClouds() {
        if (clouds == null)
            clouds = new TextureRegion(Core.assets.get("sprites/clouds.png", Texture.class));
    }

    void preload() {
        if (opened || !Vars.state.isMenu() || Vars.ui.loadfrag.shown())
            return;
        try {
            preloadNext();
        } catch (RuntimeException error) {
            Log.warn("Coach preview preload skipped: @", error);
            measurement = null;
        }
    }

    private void preloadNext() {
        if (plan == null && measurement == null) {
            measurement = CompletableFuture.supplyAsync(CovePlan::new, Vars.mainExecutor);
            FlowLabels.preloadDigits();
        } else if (plan == null && measurement.isDone() && FlowLabels.digitsReady()) {
            finishPlan();
            plan.prepareFont();
        } else if (waves == null && Core.settings.getBool("animatedwater", true)) {
            prepareWaves();
        } else if (clouds == null && Core.settings.getBool("effects", true)
                && Core.settings.getBool("showweather", true)) {
            prepareClouds();
        } else if (plan != null) {
            scene = plan.sample;
            try {
                if (terrain == null)
                    cacheTerrain();
                else if (planShadows == null)
                    planShadows = shadows(false, false);
                else if (builtShadows == null)
                    builtShadows = shadows(true, false);
                else if (darkness == null)
                    darkness = shadows(false, true);
                else
                    return;
            } finally {
                scene = null;
            }
        }
        Core.app.post(this::preload);
    }

    private void finishPlan() {
        if (measurement == null || measurement.isCompletedExceptionally())
            plan = new CovePlan();
        else
            plan = measurement.join();
        measurement = null;
    }

    void show(boolean value) {
        if (!value && built && scene != null)
            scene.reset();
        built = value;
    }

    private boolean closing;

    void shown() {
        if (closing)
            close();
    }

    void hidden() {
        if (frame == null)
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
        if (glow != null)
            glow.dispose();
        if (sea != null)
            sea.dispose();
        sea = null;
        waterReady = false;
        frame = null;
        glow = null;
        if (scene != null)
            scene.reset();
        scene = null;
        time = 0;
        hover = -1;
        built = false;
    }

    void dispose() {
        close();
        if (terrain != null)
            terrain.dispose();
        if (planShadows != null)
            planShadows.dispose();
        if (builtShadows != null)
            builtShadows.dispose();
        if (waves != null)
            waves.dispose();
        if (darkness != null)
            darkness.dispose();
    }

    private boolean showBuilt() {
        return built && hover < 0;
    }

    @Override
    public void draw() {
        if (!mindustry.Vars.ui.settings.isShown())
            return;
        opened = true;
        if (plan == null)
            finishPlan();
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
            frame.resize(w, h);
            frame.getTexture().setFilter(pixels ? Texture.TextureFilter.nearest : Texture.TextureFilter.linear);
            frame.begin(Color.black);
            try {
                Draw.trans(identity);
                Draw.proj(0, 0, scene.worldWidth, scene.worldHeight);
                Draw.reset();
                landscape();
                dust();
                buildings();
                atmosphere();
                cloudShadows();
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

    float px(Cell c) {
        return (c.x - scene.originX) * 32;
    }

    float py(Cell c) {
        return (c.y - scene.originY) * 32;
    }

    private void tile(Block b, Cell c) {
        TextureRegion[] variants = b.variantRegions;
        TextureRegion r = variants == null || variants.length == 0 ? b.region
                : variants[Mathf.randomSeed(Point2.pack(c.x, c.y), 0, variants.length - 1)];
        sprite(r, c);
    }

    private final arc.struct.ObjectMap<Block, TextureRegion[][]> edges = new arc.struct.ObjectMap<>();

    private Floor floor(int x, int y) {
        return (Floor) scene.tiles.get((y - scene.bottom) * scene.columns + x - scene.left).floor;
    }

    private void shore(Cell c, boolean land) {
        for (int i = 0; i < 8; i++) {
            int dx = d8[i].x, dy = d8[i].y;
            int u = c.x + dx, v = c.y + dy;
            if (!scene.contains(u, v))
                continue;
            Floor other = floor(u, v);
            if (other == c.floor || other.isLiquid == land || (!land && other.blendId <= ((Floor) c.floor).blendId))
                continue;
            var parts = edges.get(other);
            if (parts == null) {
                var edge = Core.atlas.find(other.name + "-edge");
                if (!edge.found())
                    continue;
                parts = edge.split(edge.width / 3, edge.height / 3);
                edges.put(other, parts);
            }
            sprite(parts[1 - dx][1 + dy], c);
        }
    }

    // BlockRenderer stores one coverage texel per occupied tile. Filtering the
    // whole mask avoids stacking shadows where adjacent footprints meet.
    private int depth(int x, int y, int limit) {
        if (limit == 0 || !scene.contains(x, y) || scene.grid[x][y].block != sandWall)
            return 0;
        int n = limit;
        for (int d = 0; d < 4; d++)
            n = Math.min(n, 1 + depth(x + d4x(d), y + d4y(d), limit - 1));
        return n;
    }

    private Texture shadows(boolean built, boolean walls) {
        Pixmap mask = new Pixmap(scene.columns, scene.rows);
        try {
            mask.fill(Color.white);
            for (int x = 0; x < scene.columns; x++)
                for (int y = 0; y < scene.rows; y++) {
                    Cell c = scene.grid[x + scene.left][y + scene.bottom];
                    if (walls) {
                        int dark = depth(c.x, c.y, 5) - 1;
                        if (dark > 0) {
                            float shade = Math.max(0, 1 - (dark + .5f) / 4);
                            mask.set(x, scene.rows - 1 - y, Color.rgba8888(shade, shade, shade, 1));
                        }
                    } else if (c.block != air && c.block.hasShadow
                            && (built || !c.belt() && !(c.block instanceof Drill)))
                        mask.set(x, scene.rows - 1 - y, mindustry.graphics.BlockRenderer.blendShadowColor);
                }
            Texture t = new Texture(mask);
            t.setFilter(Texture.TextureFilter.linear);
            return t;
        } finally {
            mask.dispose();
        }
    }

    private int terrainSprites;

    private void sprite(TextureRegion region, Cell c) {
        if (terrain == null)
            terrainSprites++;
        else
            terrain.add(region, px(c) - 16, py(c) - 16, 32, 32);
    }

    private void cacheTerrain() {
        terrainSprites = 0;
        terrainLayers();
        terrain = new SpriteCache(terrainSprites + 1, false);
        terrainLayers();
    }

    private void terrainLayers() {
        if (terrain != null)
            terrain.beginCache();
        for (Cell c : scene.tiles) {
            if (!((Floor) c.floor).isLiquid)
                tile(c.floor, c);
            else
                shore(c, true);
        }
        for (Cell c : scene.tiles)
            if (c.ore != air)
                tile(c.ore, c);
        if (terrain != null) {
            landLayer = terrain.endCache();
            terrain.beginCache();
        }
        for (Cell c : scene.tiles)
            if (c.block == sandWall || c.block == sandBoulder || c.block == scrapWall)
                tile(c.block, c);
        if (terrain != null) {
            rockLayer = terrain.endCache();
            terrain.beginCache();
        }
        for (Cell c : scene.tiles) {
            if (!((Floor) c.floor).isLiquid) {
                // Water displacement samples horizontally beyond the last wet tile.
                for (int dx = -1; dx <= 1; dx += 2) {
                    if (scene.contains(c.x + dx, c.y)) {
                        Floor adjacent = floor(c.x + dx, c.y);
                        if (adjacent.isLiquid) {
                            tile(adjacent, c);
                            break;
                        }
                    }
                }
                continue;
            }
            tile(c.floor, c);
            shore(c, false);
        }
        if (terrain != null)
            waterLayer = terrain.endCache();
    }

    private void layer(int id) {
        Draw.flush();
        terrain.begin();
        terrain.draw(id);
        terrain.end();
    }

    private void landscape() {
        if (terrain == null)
            cacheTerrain();
        terrain.setProjectionMatrix(Draw.proj());
        boolean animated = Core.settings.getBool("animatedwater", true);
        if (animated) {
            Draw.flush();
            if (sea == null) {
                sea = new FrameBuffer(frame.getWidth(), frame.getHeight());

                prepareWaves();
            }
            if (sea.getWidth() != frame.getWidth() || sea.getHeight() != frame.getHeight() || !waterReady) {
                sea.resize(frame.getWidth(), frame.getHeight());
                sea.getTexture().setFilter(Texture.TextureFilter.nearest);
                sea.begin(Color.clear);
                try {
                    layer(waterLayer);
                    Draw.flush();
                    waterReady = true;
                } finally {
                    sea.end();
                }
            }
            Draw.blit(sea, waves);
        } else {
            layer(waterLayer);
        }
        layer(landLayer);
        if (showBuilt() && builtShadows == null)
            builtShadows = shadows(true, false);
        if (!showBuilt() && planShadows == null)
            planShadows = shadows(false, false);
        Draw.shader(mindustry.graphics.Shaders.darkness);
        Draw.rect(Draw.wrap(showBuilt() ? builtShadows : planShadows), scene.worldWidth / 2, scene.worldHeight / 2,
                scene.worldWidth, scene.worldHeight);
        Draw.shader();
        layer(rockLayer);
        if (darkness == null)
            darkness = shadows(false, true);
        Draw.shader(mindustry.graphics.Shaders.darkness);
        Draw.rect(Draw.wrap(darkness), scene.worldWidth / 2, scene.worldHeight / 2, scene.worldWidth,
                scene.worldHeight);
        Draw.shader();
    }

    private void buildings() {
        boolean built = showBuilt();
        if (built)
            drawConveyors();
        boolean status = Core.settings.getBool("blockstatus");
        for (Cell c : built ? scene.buildings : scene.terminals) {
            Block b = c.block;
            float cx = px(c) + b.offset * 4, cy = py(c) + b.offset * 4, s = b.size * 32;
            if (b instanceof Drill d) {
                Draw.rect(d.region, cx, cy, s, s);
                Draw.rect(d.rotatorRegion, cx, cy, d.rotatorRegion.width, d.rotatorRegion.height, c.spin);
                Draw.rect(d.topRegion, cx, cy, d.topRegion.width, d.topRegion.height);
                Draw.color(c.mineral.color);
                if (d.drawMineItem)
                    Draw.rect(d.itemRegion, cx, cy, d.itemRegion.width, d.itemRegion.height);
                Draw.reset();
            } else if (b instanceof Turret gun && gun.drawer instanceof DrawTurret drawer) {
                float angle = c.dir * 90 - 90, offset = gun.elevation * 4;
                TextureRegion head = drawer.preview;
                Draw.rect(drawer.base, cx, cy, s, s);
                Drawf.shadow(head, cx - offset, cy - offset, head.width, head.height, angle);
                Draw.rect(head, cx, cy, head.width, head.height, angle);
                if (drawer.top.found())
                    Draw.rect(drawer.top, cx, cy, drawer.top.width, drawer.top.height, angle);
            } else
                Draw.rect(b.fullIcon, cx, cy, s, s);
            if (status && (c.turret() || b instanceof Drill || b == graphitePress)) {
                float tx = cx + s / 2 - 9, ty = cy - s / 2 + 9;
                Draw.color(Color.darkGray);
                Fill.square(tx, ty, 7, 45);
                Draw.color(c.turret() ? (!built || c.stock == 0 ? Color.scarlet : Color.orange)
                        : b == graphitePress && (!built || c.stock < 2) ? Color.scarlet : Color.lime);
                Fill.square(tx, ty, 4.5f, 45);
                Draw.reset();
            }
        }
        if (built)
            drawBridges();
    }

    private void drawConveyors() {
        for (Cell c : scene.conveyors) {
            Conveyor belt = (Conveyor) c.block;
            int index = c.count == 3 ? 0 : (int) (scene.ticks * belt.speed * 8) % 4;
            Draw.rect(belt.regions[c.blend][index], px(c), py(c), 32 * c.sx, 32 * c.sy, c.dir * 90);
        }
        for (Cell c : scene.conveyors) {
            for (int i = 0; i < c.count; i++) {
                float p = (c.distance[i] - .5f) * 32;
                int dir = c.dir;
                float side = c.lateral[i] * 16f, size = 5f * 32 / mindustry.Vars.tilesize;
                Draw.rect(c.cargo[i].fullIcon, px(c) + p * d4x(dir) - side * d4y(dir),
                        py(c) + p * d4y(dir) + side * d4x(dir), size, size);
            }
        }
    }

    private void drawBridges() {
        float opacity = Core.settings.getInt("bridgeopacity", 100) / 100f;
        for (Cell c : scene.bridges) {
            ItemBridge b = (ItemBridge) c.block;
            Draw.color(Color.white, opacity);
            for (int i = 1; i < c.span(); i++)
                Draw.rect(b.bridgeRegion, px(c) + i * 32 * d4x(c.dir), py(c) + i * 32 * d4y(c.dir), 32, 32, c.dir * 90);
            Draw.rect(b.endRegion, px(c), py(c), 32, 32, c.dir * 90 + 180);
            Draw.rect(b.endRegion, px(c.link), py(c.link), 32, 32, c.dir * 90);
            Draw.reset();
        }
    }

    private static final Color frameColor = Color.valueOf("454545");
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

    private void cloudShadows() {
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

    private void dust() {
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

    private void atmosphere() {
        if (!showBuilt() || !Core.settings.getBool("effects", true))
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
                    Fill.circle(px(c) + 16, py(c) + 16, 4 + c.progress * .52f);
                } else {
                    float u = c.progress / 22;
                    Draw.color(Color.white, (1 - u) * .85f);
                    Fill.square(px(c) + 16, py(c) + 16, 3 + u * 7, 45);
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
}
