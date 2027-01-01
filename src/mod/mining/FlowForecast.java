/*
 * Estimate delivery rates and receiver fill times for live, idle and peak demand.
 *
 * Referenced by FlowCapture, FlowNetwork, Industry, MiningLayout.
 * Uses FlowCapture, Industry, MiningLayout, FlowEstimate.
 */
package mod.mining;

import java.util.*;
import mindustry.gen.Building;
import mindustry.type.Item;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild;
import mindustry.world.blocks.storage.StorageBlock;
import mod.planning.layout.FlowEstimate;
import mod.planning.layout.ProductionGraph.Link;

/**
 * One isolated replay of a selected plan. Layout ranking retains its
 * accepting-receiver baseline.
 */
public final class FlowForecast {
    public enum Mode {
        Live, Idle, Peak
    }

    public static final class Receiver {
        public final boolean turret, firing;
        public final int initial, capacity, units;
        public final float peak;
        public int first, full, starved;
        private int accepted;
        private IndustryProcess process;

        public int inventoryFull() {
            return process == null ? 0 : process.storage.full;
        }

        public float powerFraction() {
            return process == null ? 1 : process.powerFraction;
        }

        public float use() {
            return process == null ? 0 : process.sampled / process.sampleSeconds;
        }

        public String constraint() {
            return process == null ? "" : process.stop + (process.missing == null ? "" : process.missing);
        }

        public float fillingRate() {
            return full > first ? (accepted - 1) * 60f / (full - first) : 0f;
        }

        private final int cost;
        private final float reload, speed;
        private int stock;
        private float progress;
        private final arc.struct.IntSeq arrivals = new arc.struct.IntSeq();

        Receiver(Building b, Item item, Mode mode) {
            turret = b instanceof ItemTurretBuild;
            if (turret) {
                var t = (ItemTurretBuild) b;
                var gun = (ItemTurret) b.block;
                var bullet = gun.ammoTypes.get(item);
                initial = stock = t.totalAmmo;
                capacity = gun.maxAmmo;
                units = Math.max(1, (int) bullet.ammoMultiplier);
                cost = gun.ammoPerShot * (gun.consumeAmmoOnce ? 1 : gun.shoot.shots);
                reload = Math.max(1f, gun.reload);
                speed = bullet.reloadMultiplier * t.timeScale();
                peak = 60f * cost * speed / (reload * units);
                progress = t.reloadCounter;
                firing = mode == Mode.Peak || mode == Mode.Live && Monitor.engaging(t);
                if (!accepts())
                    full = -1;
            } else {
                initial = capacity = units = cost = 0;
                peak = reload = speed = 0;
                firing = false;
            }
        }

        boolean accepts() {
            return process != null ? process.accepts(process.ore) : !turret || stock + units <= capacity;
        }

        void receive(int tick) {
            if (first == 0)
                first = tick;
            if (!turret) {
                if (process != null) {
                    process.node.imported++;
                    process.receive(process.ore, tick);
                }
                if (tick <= 7200)
                    arrivals.add(tick);
                return;
            }
            if (full == 0)
                accepted++;
            stock += units;
            if (full == 0 && !accepts())
                full = tick;
        }

        void advance(int tick) {
            progress += speed;
            if (progress < reload)
                return;
            if (stock >= cost) {
                stock -= cost;
                progress %= reload;
            } else {
                progress = reload;
                if (starved == 0)
                    starved = tick;
            }
        }

        // Storage warnings cover the first two minutes.
        public int fillSeconds(int room) {
            if (room <= 0)
                return 0;
            return room > arrivals.size ? -1 : (arrivals.get(room - 1) + 59) / 60;
        }
    }

    boolean filling() {
        if (industry != null && industry.changing())
            return true;
        for (var receiver : destinations.values())
            if (receiver.turret && !receiver.firing && receiver.first > 0 && receiver.full == 0)
                return true;
        return false;
    }

    Industry industry;

    public boolean partial() {
        return industry != null && industry.partial;
    }

    private final Map<Integer, Receiver> destinations = new HashMap<>();
    private final List<Receiver> active = new ArrayList<>();
    private final Mode mode;
    private FlowEstimate result;
    private Map<Link, Float> accepting;

    public float acceptingRate(List<Link> meters) {
        float total = 0;
        for (var link : meters) {
            var rate = accepting.get(link);
            if (rate == null)
                return Float.NaN;
            total += rate;
        }
        return total;
    }

    FlowForecast(Mode mode) {
        this.mode = mode;
    }

    static int key(Building b) {
        var core = b.team.core();
        return b.block instanceof StorageBlock && core != null && b.items == core.items ? core.pos() : b.pos();
    }

    Receiver capture(Building b, Item item) {
        return destinations.computeIfAbsent(key(b), k -> {
            var port = industry == null ? null : industry.at(b);
            if (port != null && port.gun != null)
                return port.gun;
            var receiver = new Receiver(b, item, mode);
            receiver.process = port;
            if (receiver.firing)
                active.add(receiver);
            return receiver;
        });
    }

    void advance(int tick) {
        if (industry != null)
            industry.advance(tick);
        for (int i = 0; i < active.size(); i++)
            active.get(i).advance(tick);
    }

    public Receiver at(Building b) {
        return destinations.get(key(b));
    }

    /**
     * Only the game thread polls the world. The worker owns its counters until
     * completion.
     */
    public static final class Monitor {
        public Mode mode = Mode.Live;
        public FlowForecast shown;
        private FlowForecast pending;
        private long checked;
        private int signature;
        private boolean initialized, turrets, connected;
        private int topology;
        private boolean engaging;
        private IndustryDiscovery discovery;

        private static boolean engaging(ItemTurretBuild t) {
            return t.enabled && (t.isShooting() || t.wasShooting);
        }

        public boolean hasTurrets() {
            return turrets;
        }

        public void cycle() {
            mode = Mode.values()[(mode.ordinal() + 1) % Mode.values().length];
            checked = 0;
        }

        public void refresh(MiningLayout layout) {
            long now = System.nanoTime();
            if (now < checked && (pending == null || !pending.result.finished))
                return;
            checked = now + 100_000_000L;
            if (discovery == null)
                discovery = new IndustryDiscovery();
            try {
                poll(layout, now);
            } finally {
                // Undo checkpoints must not retain buildings from a previous world.
                discovery.clear();
            }
        }

        private void poll(MiningLayout layout, long now) {
            var roots = discovery.roots;
            var power = discovery.grids;
            int hash = mode.ordinal(), identity = 1;
            boolean shooting = false;
            for (int[] link : layout.links) {
                if (!layout.discharge(link))
                    continue;
                var b = layout.receiver(link[2], link[3]);
                identity = identity * 31 + System.identityHashCode(b);
                if (b != null)
                    roots.add(b);
            }
            var live = discovery.collect(roots);
            boolean found = !live.isEmpty();
            for (var b : live) {
                identity = 31 * identity + System.identityHashCode(b);
                hash = 31 * hash + b.rotation + (b.enabled ? 8 : 0);
                hash = 31 * hash + Float.floatToIntBits(b.timeScale());
                if (b.power != null) {
                    hash = 31 * hash + Math.round(b.power.status * 100);
                    var grid = b.power.graph;
                    if (power.add(grid)) {
                        hash = 31 * hash + Math.round(grid.getBatteryStored());
                        hash = 31 * hash + Math.round(grid.getLastScaledPowerIn() * 100);
                        hash = 31 * hash + Math.round(grid.getLastScaledPowerOut() * 100);
                    }
                }
                if (b.items != null) {
                    var stock = b.items;
                    for (var i : mindustry.Vars.content.items())
                        if (stock.has(i))
                            hash = 31 * hash + i.id * 65537 + stock.get(i);
                }
                if (b.liquids != null)
                    for (var l : mindustry.Vars.content.liquids())
                        hash = 31 * hash + Math.round(b.liquids.get(l) * 10);
                if (b instanceof mindustry.world.blocks.storage.Unloader.UnloaderBuild
                        || b instanceof mindustry.world.blocks.distribution.Sorter.SorterBuild
                        || b instanceof mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild
                        || b.block instanceof mindustry.world.blocks.sandbox.ItemSource
                        || b.block instanceof mindustry.world.blocks.sandbox.LiquidSource)
                    hash = 31 * hash + Objects.hashCode(b.config());
                if (b instanceof ItemTurretBuild t) {
                    hash = hash * 31 + t.totalAmmo;
                    hash = hash * 31 + Float.floatToIntBits(t.timeScale());
                    if (mode == Mode.Live) {
                        boolean active = engaging(t);
                        shooting |= active;
                        hash = hash * 31 + (active ? 1 : 0);
                    }
                }
            }
            boolean same = topology == identity && shooting == engaging;
            if (pending != null && pending.result.finished) {
                if (same && pending.result.displayed != null && pending.mode == mode && found) {
                    shown = pending;
                    layout.evaluation = shown.result;
                }
                pending = null;
            }
            if (initialized && same && signature == hash)
                return;
            if (same && pending != null && pending.mode == mode && found)
                return;
            if (topology != identity)
                shown = null;
            cancel();
            checked = now + 100_000_000L;
            topology = identity;
            engaging = shooting;
            initialized = true;
            signature = hash;
            if (!found) {
                if (connected) {
                    layout.evaluation = null;
                    layout.evaluateFlow();
                }
                connected = turrets = false;
                return;
            }
            connected = true;
            var forecast = new FlowForecast(mode);
            forecast.industry = new Industry(live, MiningDemand.item(layout.graph().resource), mode);
            turrets = forecast.industry.turrets;
            var network = FlowCapture.capture(layout, forecast);
            if (network == null)
                return;
            var graph = layout.graph();
            var belt = layout.input.belt == null ? mindustry.content.Blocks.conveyor : layout.input.belt;
            float speed = ((mindustry.world.blocks.distribution.Conveyor) belt).speed;
            var baseline = FlowCapture.capture(layout);
            forecast.result = FlowEstimate.request(graph, () -> {
                forecast.accepting = baseline.measure(graph, speed);
                return network.measure(graph, speed);
            }, () -> network.delivered, () -> network.report);
            pending = forecast;
        }

        void reset() {
            discovery = null;
            connected = turrets = false;
            shown = null;
            cancel();
        }

        private void cancel() {
            if (pending != null)
                pending.result.cancel();
            pending = null;
            initialized = false;
            checked = 0;
        }
    }
}
