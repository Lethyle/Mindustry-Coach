public class Probe extends mindustry.mod.Mod {
    public Probe() {
        arc.Events.on(mindustry.game.EventType.ClientLoadEvent.class, e -> {
            arc.util.Timer.schedule(() -> {
                mindustry.io.SaveIO.load(mindustry.Vars.dataDirectory.child("fork.msav"));
                mindustry.Vars.state.set(mindustry.core.GameState.State.playing);
            }, 2);
            arc.util.Timer.schedule(() -> {
                try {
                    mindustry.Vars.mods.mainLoader().loadClass("mod.mining.Audit").getMethod("run").invoke(null);
                } catch (Throwable x) {
                    arc.util.Log.err(x);
                }
            }, 6);
            arc.util.Timer.schedule(() -> arc.Core.app.exit(), 260);
        });
    }
}
