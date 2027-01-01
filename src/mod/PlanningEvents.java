/*
 * Translate game events and selection changes into planner updates.
 *
 * Referenced by HeatmapGenerator, TileDetection.
 * Uses HeatmapGenerator.
 */
package mod;

import arc.Core;
import arc.Events;
import arc.input.InputProcessor;
import arc.input.KeyCode;
import mindustry.game.EventType.*;

/**
 * Mindustry 160.9 exposes construction events but no selected palette block
 * event.
 */
final class PlanningEvents implements InputProcessor {
    static final class PlanRequested {
        final boolean stale;

        PlanRequested(boolean stale) {
            this.stale = stale;
        }
    }

    private boolean inputPending;

    PlanningEvents(java.util.function.Consumer<mindustry.world.Tile> mark, Runnable changed, Runnable request) {
        Events.on(TilePreChangeEvent.class, e -> mark.accept(e.tile));
        Events.on(TileChangeEvent.class, e -> mark.accept(e.tile));
        Events.on(TileFloorChangeEvent.class, e -> {
            mod.planning.PlanningChanges.reset();
            mark.accept(e.tile);
        });
        Events.on(TileOverlayChangeEvent.class, e -> {
            mod.planning.PlanningChanges.reset();
            mark.accept(e.tile);
        });
        Events.on(BlockBuildBeginEvent.class, e -> mark.accept(e.tile));
        Events.on(BlockBuildEndEvent.class, e -> mark.accept(e.tile));
        Events.on(BlockDestroyEvent.class, e -> mark.accept(e.tile));
        Events.on(BuildTeamChangeEvent.class, e -> mark.accept(e.build == null ? null : e.build.tile));
        Events.on(BuildRotateEvent.class, e -> mark.accept(e.build.tile));
        Events.on(ConfigEvent.class, e -> mark.accept(e.tile.tile));
        Events.on(CoreChangeEvent.class, e -> {
            mod.planning.PlanningChanges.reset();
            mark.accept(e.core == null ? null : e.core.tile);
        });
        Events.on(UnitChangeEvent.class, e -> {
            if (e.player == mindustry.Vars.player)
                changed.run();
        });
        Events.on(UnlockEvent.class, e -> changed.run());
        Events.on(PlanRequested.class, e -> {
            if (e.stale)
                mark.accept(null);
            else
                request.run();
        });
        Events.on(ClientLoadEvent.class, e -> Core.input.getInputMultiplexer().addProcessor(0, this));
    }

    // Multiple events share one read.
    private boolean selectionInput() {
        if (!inputPending) {
            inputPending = true;
            Core.app.post(() -> {
                inputPending = false;
                HeatmapGenerator.observeSelection();
            });
        }
        return false;
    }

    public boolean touchUp(int x, int y, int pointer, KeyCode button) {
        return selectionInput();
    }

    public boolean touchDown(int x, int y, int pointer, KeyCode button) {
        return selectionInput();
    }

    public boolean keyUp(KeyCode key) {
        return selectionInput();
    }

    public boolean keyDown(KeyCode key) {
        return selectionInput();
    }

    public boolean scrolled(float x, float y) {
        return selectionInput();
    }
}
