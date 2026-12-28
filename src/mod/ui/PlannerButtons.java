/*
 * Share softened button styles without mutating native Mindustry styles.
 *
 * Referenced by GameGUI, BranchControls.
 */
package mod.ui;

import arc.scene.style.TextureRegionDrawable;
import mindustry.ui.Styles;

final class PlannerButtons {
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
