/*
 * Share softened button styles without mutating native Mindustry styles.
 *
 * Referenced by GameGUI, BranchControls.
 */
package mod.ui;

import arc.scene.style.TextureRegionDrawable;
import mindustry.ui.Styles;

final class PlannerButtons {
    static final arc.scene.style.Drawable frame = new arc.scene.style.BaseDrawable() {
        public void draw(float x, float y, float width, float height) {
            float color = arc.graphics.g2d.Draw.getColor().toFloatBits();
            float alpha = arc.graphics.g2d.Draw.getColor().a;
            float edge = Math.round(arc.scene.ui.layout.Scl.scl(4));
            float cut = Math.round(arc.scene.ui.layout.Scl.scl(9));
            float right = x + width, top = y + height;
            float bevel = cut - edge * .5858f;
            float[] outer = corners(x, y, right, top, cut);
            float[] inner = corners(x + edge, y + edge, right - edge, top - edge, bevel);
            arc.graphics.g2d.Draw.color(0, 0, 0, alpha * .6f);
            arc.graphics.g2d.Fill.poly(inner, inner.length);
            float grey = 69f / 255;
            arc.graphics.g2d.Draw.color(grey, grey, grey, alpha);
            for (int i = 0; i < 16; i += 2) {
                int j = (i + 2) % 16;
                arc.graphics.g2d.Fill.quad(outer[i], outer[i + 1], outer[j], outer[j + 1],
                        inner[j], inner[j + 1], inner[i], inner[i + 1]);
            }
            arc.graphics.g2d.Draw.color(color);
        }

        private float[] corners(float x, float y, float r, float t, float c) {
            return new float[] { x + c, y, r - c, y, r, y + c, r, t - c, r - c, t, x + c, t, x, t - c, x, y + c };
        }
    };

    // Copy native styles once, leaving foreground and hover feedback untouched.
    private static arc.scene.style.Drawable soften(arc.scene.style.Drawable background) {
        var tint = new arc.graphics.Color(1f, 1f, 1f, .8f);
        if (background instanceof arc.scene.style.NinePatchDrawable patch)
            return patch.tint(tint);
        if (background instanceof TextureRegionDrawable image)
            return image.tint(tint);
        return background;
    }

    static final arc.scene.ui.ImageButton.ImageButtonStyle icon = new arc.scene.ui.ImageButton.ImageButtonStyle(
            Styles.defaulti);
    static final arc.scene.ui.TextButton.TextButtonStyle text = new arc.scene.ui.TextButton.TextButtonStyle(
            Styles.defaultt);
    static final arc.scene.ui.ImageButton.ImageButtonStyle toggle;
    static {
        icon.up = soften(icon.up);
        text.up = soften(text.up);
        toggle = new arc.scene.ui.ImageButton.ImageButtonStyle(icon);
        toggle.checked = soften(mindustry.gen.Tex.buttonDown);
        toggle.imageCheckedColor = null;
    }
}
