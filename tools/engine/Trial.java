package mod.planning;

public class Trial {
    public static void prepare(PlanPreparation c, java.util.concurrent.ExecutorService worker,
            mod.world.WorldSnapshot map, long epoch, PlanCatalog cat, mod.mining.MiningLayout base,
            mindustry.world.blocks.production.Drill drill) {
        c.schedule(worker, () -> map, epoch, cat, base, base.key(), drill);
    }
}
