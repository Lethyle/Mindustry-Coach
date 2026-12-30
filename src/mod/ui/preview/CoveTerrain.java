/*
 * Cache terrain layers and shadow masks, and composite animated water.
 *
 * Referenced by CovePreview.
 * Uses CoveSimulation.
 */
package mod.ui.preview;

import arc.Core;
import mindustry.Vars;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.graphics.gl.FrameBuffer;
import arc.math.geom.Point2;
import arc.math.Mathf;
import mindustry.world.Block;
import mindustry.world.blocks.environment.Floor;
import mindustry.world.blocks.production.Drill;
import mod.ui.preview.CoveSimulation.Cell;
import static mindustry.content.Blocks.*;
import static arc.math.geom.Geometry.*;

final class CoveTerrain {
    private final CoveSimulation scene;

    CoveTerrain(CoveSimulation scene) {
        this.scene = scene;
    }

    private SpriteCache terrain;
    private int landLayer, rockLayer, waterLayer;
    private Texture planShadows, builtShadows, darkness;
    private FrameBuffer sea;
    private boolean waterReady;
    private arc.graphics.gl.Shader waves;

    void prepareWaves() {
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
            terrain.add(region, scene.px(c) - 16, scene.py(c) - 16, 32, 32);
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

    void draw(FrameBuffer frame, boolean built, float time) {
        this.time = time;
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
        if (built && builtShadows == null)
            builtShadows = shadows(true, false);
        if (!built && planShadows == null)
            planShadows = shadows(false, false);
        Draw.shader(mindustry.graphics.Shaders.darkness);
        Draw.rect(Draw.wrap(built ? builtShadows : planShadows), scene.worldWidth / 2, scene.worldHeight / 2,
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

    private float time;

    boolean prepareNext() {
        if (terrain == null)
            cacheTerrain();
        else if (planShadows == null)
            planShadows = shadows(false, false);
        else if (builtShadows == null)
            builtShadows = shadows(true, false);
        else if (darkness == null)
            darkness = shadows(false, true);
        else
            return false;
        return true;
    }

    boolean needsWaves() {
        return waves == null;
    }

    void close() {
        if (sea != null)
            sea.dispose();
        sea = null;
        waterReady = false;
    }

    void dispose() {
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
}
