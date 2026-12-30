/*
 * Prepare the numeric atlas asynchronously and upload it on the render thread.
 *
 * Referenced by FlowLabels.
 * Uses FreeTypeFontGenerator, FontCache.
 */
package mod.ui;

import arc.Core;
import arc.graphics.g2d.*;
import java.util.concurrent.CompletableFuture;
import mindustry.Vars;
import arc.freetype.FreeTypeFontGenerator;

final class FlowFont {
    static Font digits;

    // A separate numeric atlas keeps label sampling independent of the HUD font and
    // UI scale.
    private static CompletableFuture<DigitAtlas> pendingDigits;

    private static final class DigitAtlas {
        final PixmapPacker packer;
        final Font.FontData data;

        DigitAtlas(PixmapPacker packer, Font.FontData data) {
            this.packer = packer;
            this.data = data;
        }

        Font upload() {
            var regions = new arc.struct.Seq<TextureRegion>();
            var filter = arc.graphics.Texture.TextureFilter.linear;
            try {
                packer.updateTextureRegions(regions, filter, filter, false);
                Font font = new Font(data, regions, false);
                font.setOwnsTexture(true);
                return font;
            } finally {
                packer.dispose();
            }
        }
    }

    public static boolean digitsReady() {
        return pendingDigits == null || pendingDigits.isDone();
    }

    public static void preloadDigits() {
        if (digits == null && pendingDigits == null) {
            pendingDigits = CompletableFuture.supplyAsync(FlowFont::rasterize, Vars.mainExecutor);
            arc.Events.on(mindustry.game.EventType.DisposeEvent.class, event -> {
                if (pendingDigits != null)
                    pendingDigits.thenAccept(atlas -> atlas.packer.dispose());
            });
        }
    }

    private static DigitAtlas rasterize() {
        var generator = new FreeTypeFontGenerator(Core.files.internal("fonts/font.woff"));
        var packer = new PixmapPacker(256, 256, 1, false, new PixmapPacker.SkylineStrategy());
        try {
            var params = parameters();
            params.packer = packer;
            return new DigitAtlas(packer, generator.generateData(params));
        } catch (RuntimeException | Error failure) {
            packer.dispose();
            throw failure;
        } finally {
            generator.dispose();
        }
    }

    private static FreeTypeFontGenerator.FreeTypeFontParameter parameters() {
        var params = new FreeTypeFontGenerator.FreeTypeFontParameter();
        params.characters = "0123456789.~ -";
        params.size = 38;
        params.borderWidth = 2.8f;
        params.borderColor = arc.graphics.Color.black;
        params.minFilter = params.magFilter = arc.graphics.Texture.TextureFilter.linear;
        return params;
    }

    static FontCache create() {

        if (digits != null) {
            return new FontCache(digits, false);
        }
        var pending = pendingDigits;
        pendingDigits = null;
        if (pending == null || pending.isCompletedExceptionally()) {
            var generator = new FreeTypeFontGenerator(Core.files.internal("fonts/font.woff"));
            try {
                digits = generator.generateFont(parameters());
            } finally {
                generator.dispose();
            }
        } else
            digits = pending.join().upload();

        arc.Events.on(mindustry.game.EventType.DisposeEvent.class, event -> digits.dispose());
        return new FontCache(digits, false);
    }
}
