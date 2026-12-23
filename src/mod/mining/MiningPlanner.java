package mod.mining;

import mod.planning.PlanCatalog;
import mindustry.world.blocks.production.Drill;
import mod.planning.layout.LayoutSearch;
import mod.planning.layout.CollectionRoutes;
import mod.planning.PlanRecovery;
import arc.util.Log;
import java.util.*;
import java.util.concurrent.*;
import mod.world.WorldSnapshot;
import static mod.world.TileChannels.*;

public final class MiningPlanner {
    private mod.planning.PlanResolver<MiningLayout> resolver = new mod.planning.PlanResolver<>(layout -> layout.plan);

    public MiningLayout plan(WorldSnapshot map, boolean live) throws Exception {
        return plan(map, live, null);
    }

    public MiningLayout plan(WorldSnapshot map, boolean live, MiningLayout prior) throws Exception {
        if (!live)
            return search(map, false, null, null, null);
        return plan(() -> map, prior, (Drill) mindustry.content.Blocks.mechanicalDrill);
    }

    public MiningLayout plan(Callable<WorldSnapshot> snapshot, MiningLayout prior, Drill drill) throws Exception {
        return plan(snapshot, prior, drill, null);
    }

    public MiningLayout plan(Callable<WorldSnapshot> snapshot, MiningLayout prior, Drill drill, PlanCatalog.Query query)
            throws Exception {
        if (prior == null)
            resolver = new mod.planning.PlanResolver<>(layout -> layout.plan);
        return resolver.resolve(prior != null && (drill == null || prior.drill == drill) ? prior : null,
                () -> search(snapshot.call(), true, prior, drill, query));
    }

    private MiningLayout search(WorldSnapshot map, boolean live, MiningLayout prior, Drill drill,
            PlanCatalog.Query query) throws Exception {
        int w = map.width, h = map.height;
        byte[] ore = new byte[w * h], blocked = new byte[w * h];
        boolean[] cores = new boolean[w * h];
        List<Integer> homes = new ArrayList<>();
        for (int y = 0; y < h; y++) {
            int b = map.offset + (h - 1 - y) * w * map.channels;
            for (int x = 0; x < w; x++, b += map.channels) {
                int p = y * w + x;
                if (map.bytes[b + FRIENDLY_CORE] != 0) {
                    homes.add(p);
                    cores[p] = true;
                }
                if (map.bytes[b + BUILT] != 0 || map.bytes[b + PLAYABLE] == 0)
                    blocked[p] = 1;
                ore[p] = map.bytes[b + ORE];
            }
        }
        if (homes.isEmpty())
            return new MiningLayout("No friendly core");
        List<OreVein> veins = OreVeinDetector.detect(w, h, ore);
        MiningDemand demand = live ? PlanRecovery.onGameThread(MiningDemand::new) : null;
        if (live) {
            if (veins.isEmpty())
                return new MiningLayout("No ore detected");
            veins.removeIf(v -> demand.priority(v) == 3);
            if (veins.isEmpty())
                return new MiningLayout("No eligible construction ore");
        }
        veins.sort(Comparator.comparingDouble(v -> distance(v, nearest(v, homes, w), w)));
        boolean explicit = query != null && query.target != null;
        if (query != null) {
            veins.sort(Comparator.comparingInt(demand::priority));
            for (OreVein v : veins) {
                var item = MiningDemand.item(v.oreType);
                if (item.hardness > (drill != null ? drill : (Drill) mindustry.content.Blocks.mechanicalDrill).tier)
                    continue;
                query.found.add(new PlanCatalog.Entry(v.key(), item.localizedName, (int) v.centroidX, (int) v.centroidY,
                        demand.priority(v)));
            }
            Set<String> eligible = new HashSet<>();
            for (var entry : query.found)
                if (query.includes(entry.key))
                    eligible.add(entry.key);
            veins.removeIf(v -> !eligible.contains(v.key()));
            if (veins.isEmpty())
                return new MiningLayout(explicit ? "Site unavailable" : "No more recommendations");
        }
        boolean sameVein = false;
        if (prior != null && prior.vein != null && prior.plan != null && !prior.plan.steps.isEmpty()
                && !PlanRecovery.onGameThread(() -> PlanRecovery.complete(prior.plan))) {
            // Keep the affected deposit first even if another core is now closer.
            int seed = prior.vein.tiles.get(0);
            for (int i = 0; i < veins.size(); i++) {
                OreVein v = veins.get(i);
                if (v.oreType == prior.vein.oreType && v.tiles.contains(seed)) {
                    veins.add(0, veins.remove(i));
                    sameVein = true;
                    break;
                }
            }
        }
        // A new world has no previous plan. Reconstruct objectives with physical
        // evidence
        // before considering empty sites. A chosen drill limits discovery to that type.
        Map<OreVein, List<Drill>> started = live && !sameVein
                ? PlanRecovery.started(w, veins, v -> v.tiles, Drill.class, drill)
                : Collections.emptyMap();
        // An existing supply is not an invitation to repair every remote outpost.
        int lastPhase = !live ? 0 : (sameVein || explicit) ? 2 : 1;
        for (int phase = 0; phase <= lastPhase; phase++) {
            for (Map.Entry<OreVein, List<Drill>> entry : started.entrySet()) {
                OreVein vein = entry.getKey();
                if (demand.priority(vein) != phase)
                    continue;
                for (Drill type : entry.getValue()) {
                    MiningSite site = MiningSite.create(w, h, vein, nearest(vein, homes, w), blocked, cores, ore, type,
                            type.size, type.sizeOffset);
                    PlanRecovery.onGameThread(() -> {
                        site.captureRules(demand.network);
                        return null;
                    });
                    if (site.fixed.isEmpty() || (!explicit && site.fullyServed()))
                        continue;
                    MiningLayout recovered = solve(site, vein, type, w, blocked, true);
                    if (!recovered.drills.isEmpty())
                        return recovered;
                }
            }
            Drill type = !live ? null
                    : sameVein ? prior.drill : drill != null ? drill : (Drill) mindustry.content.Blocks.mechanicalDrill;
            int inspected = 0;
            for (OreVein vein : veins) {
                if (live && demand.priority(vein) != phase)
                    continue;
                if (sameVein && vein != veins.get(0))
                    continue;
                if (started.containsKey(vein) || (!live && vein.oreType > 5))
                    continue;
                if (query == null && ++inspected > 8)
                    break;
                MiningSite site = MiningSite.create(w, h, vein, nearest(vein, homes, w), blocked, cores, ore, type,
                        live ? type.size : 2, live ? type.sizeOffset : 0);
                if (site.candidates.isEmpty() && !sameVein)
                    continue;
                if (live)
                    PlanRecovery.onGameThread(() -> {
                        site.captureRules(demand.network);
                        return null;
                    });
                MiningLayout result = solve(site, vein, type, w, blocked, live);
                if (sameVein || !result.drills.isEmpty())
                    return result;
            }
        }
        return new MiningLayout(explicit ? "No feasible layout here"
                : live && veins.stream().allMatch(v -> demand.priority(v) == 2) ? "Core supply routes detected"
                        : "No suitable mining plan");
    }

    private static MiningLayout solve(MiningSite site, OreVein vein, Drill type, int width, byte[] blocked,
            boolean live) {
        MiningLayout result = new MiningLayout(new LayoutSearch(site).solve(vein.tiles.size()), type);
        result.vein = vein;
        if (result.drills.isEmpty())
            result.status = "No suitable mining plan";
        if (live)
            result.plan = MiningPlanAdapter.describe(result, width, blocked, site);
        Log.info("Coach: coverage @/@, installed @, transport @, bridges @", result.coverage, vein.tiles.size(),
                site.fixed.size(), result.links.size(), result.bridgeCount);
        return result;
    }

    private static double distance(OreVein vein, int p, int w) {
        double dx = p % w - vein.centroidX, dy = p / w - vein.centroidY;
        return dx * dx + dy * dy;
    }

    private static int nearest(OreVein vein, List<Integer> homes, int w) {
        int best = homes.get(0);
        for (int p : homes)
            if (distance(vein, p, w) < distance(vein, best, w))
                best = p;
        return best;
    }
}
