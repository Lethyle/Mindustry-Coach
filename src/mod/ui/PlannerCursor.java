/*
 * Install a temporary hover cursor and restore native cursor ownership on exit.
 *
 * Referenced by GameGUI.
 */
package mod.ui;

import arc.Core;
import arc.scene.ui.layout.Scl;
import mindustry.Vars;

final class PlannerCursor {
    private arc.Graphics.Cursor activeCursor;
    private arc.Graphics.Cursor pickaxe, previousArrow, previousDrill;
    private boolean miningCursor;

    private arc.Graphics.Cursor createPickaxe() {
        String[] pixels = { " ##", "  ####", "    ####", "      ####   ##", "       #### ##", "        #####",
                "         ###", "        #####", "       ### ###", "      ###   ##", "     ###     ##",
                "    ###      ##", "   ###        #", "  ###", "  ##" };
        int scale = Math.max(1, Math.round(Scl.scl(2)));
        var icon = new arc.graphics.Pixmap(18 * scale, 18 * scale);
        for (int y = 0; y < pixels.length; y++)
            for (int x = 0; x < pixels[y].length(); x++)
                if (pixels[y].charAt(x) == '#')
                    icon.fillRect((x + 1) * scale, (y + 1) * scale, scale, scale, arc.graphics.Color.white.rgba());
        var outlined = icon.outline(arc.graphics.Color.black, scale);
        try {
            return Core.graphics.newCursor(outlined, 2 * scale, scale);
        } finally {
            outlined.dispose();
            icon.dispose();
        }
    }

    void set(boolean hover, boolean aiming) {
        if (hover == miningCursor || Vars.mobile)
            return;
        var arrow = arc.Graphics.Cursor.SystemCursor.arrow;
        // DesktopInput requests either the arrow or the drill each tick. Make
        // both resolve to the same hardware cursor for this hover only.
        if (hover) {
            if (pickaxe == null)
                pickaxe = createPickaxe();
            previousArrow = arc.util.Reflect.get(arrow, "cursor");
            previousDrill = Vars.ui.drillCursor;
            activeCursor = aiming ? Vars.ui.targetCursor : pickaxe;
            arrow.set(activeCursor);
            Vars.ui.drillCursor = activeCursor;
            Core.graphics.cursor(activeCursor);
        } else {
            if (arc.util.Reflect.get(arrow, "cursor") == activeCursor)
                arrow.set(previousArrow);
            if (Vars.ui.drillCursor == activeCursor)
                Vars.ui.drillCursor = previousDrill;
            // Arc caches the last cursor by identity, including the arrow enum.
            Core.graphics.cursor(activeCursor);
            Core.graphics.restoreCursor();
        }
        miningCursor = hover;
    }

    void dispose() {
        if (pickaxe != null) {
            pickaxe.dispose();
            pickaxe = null;
        }
    }
}
