/*
 * Install a temporary hover cursor and restore native cursor ownership on exit.
 *
 * Referenced by GameGUI.
 */
package mod.ui;

import arc.Core;
import arc.graphics.Pixmap;
import mindustry.Vars;

final class PlannerCursor {
    private arc.Graphics.Cursor activeCursor;
    private arc.Graphics.Cursor pickaxe, previousArrow, previousDrill;
    private boolean miningCursor;

    private arc.Graphics.Cursor createPickaxe() {
        var root = Vars.mods.getMod(mod.TileDetection.class).root;
        var icon = new Pixmap(root.child("cursors").child("pickaxe.png"));
        try {
            return Core.graphics.newCursor(icon, 9, 9);
        } finally {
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
