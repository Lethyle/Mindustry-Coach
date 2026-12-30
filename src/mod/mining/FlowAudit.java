/*
 * Account for successful item transfers over the same ticks as the throughput sample.
 *
 * Referenced by FlowMeasurement, FlowNetwork, PlanningCase.
 * Uses FlowNetwork, Industry.
 */
package mod.mining;

import java.util.*;
import mindustry.type.Item;
import mod.mining.FlowNetwork.*;

public final class FlowAudit {
    static final int windows = 6;
    private final FlowNetwork net;
    private final Industry industry;
    private final int[][] stock, made, used, imported, consumed;
    private final double[][] power;
    private final int[] owner;

    static final class Edge {
        final Building to;
        final Item item;
        final Edge next;
        int total;
        final int[] counts = new int[windows + 1];

        Edge(Building to, Item item, Edge next) {
            this.to = to;
            this.item = item;
            this.next = next;
        }
    }

    void transfer(Building from, Building to, Item item) {
        Edge edge = from.transfers;
        while (edge != null && (edge.to != to || edge.item != item))
            edge = edge.next;
        if (edge == null)
            from.transfers = edge = new Edge(to, item, from.transfers);
        edge.total++;
    }

    FlowAudit(FlowNetwork net, Industry industry) {
        this.net = net;
        this.industry = industry;
        int n = net.nodes.length, m = industry == null ? 0 : industry.processes.length;
        stock = new int[windows + 1][n];
        made = new int[windows + 1][n];
        used = new int[windows + 1][n];
        imported = new int[windows + 1][n];
        consumed = new int[windows + 1][m];
        power = new double[windows + 1][m];
        owner = new int[n];
        Map<Stock, Integer> shared = new IdentityHashMap<>();
        for (Building b : net.nodes) {
            b.transfers = null;
            owner[b.order] = shared.computeIfAbsent(b.items, k -> b.order);
        }
        net.audit = this;
        snapshot(0);
    }

    void snapshot(int w) {
        for (Building b : net.nodes) {
            int i = b.order;
            int held = b.items.total();
            if (b instanceof Belt belt)
                held += belt.len;
            if (b instanceof Distributor router && router.held != null)
                held++;
            if (b instanceof ItemBridgeBuild bridge)
                held += bridge.buffer.index;
            if (b instanceof Cross cross)
                for (int count : cross.buffer.indexes)
                    held += count;
            stock[w][i] = held;
            made[w][i] = b.produced;
            used[w][i] = b.consumedItems;
            imported[w][i] = b.imported;
            for (Edge e = b.transfers; e != null; e = e.next)
                e.counts[w] = e.total;
        }
        for (int i = 0; i < consumed[w].length; i++) {
            consumed[w][i] = industry.processes[i].allConsumed;
            power[w][i] = industry.processes[i].allPower;
        }
    }

    static final class Row {
        final String block;
        final int x, y, owner, start, end, made, used, external;
        int in, out, balance;

        Row(Building b, int owner, int start, int end, int made, int used, int external) {
            x = b.tile.x;
            y = b.tile.y;
            block = b.block.name;
            this.owner = owner;
            this.start = start;
            this.end = end;
            this.made = made;
            this.used = used;
            this.external = external;
        }
    }

    static final class Transfer {
        final int from, to, count;
        final String item;

        Transfer(int from, Edge e, int count) {
            this.from = from;
            to = e.to.tile == null ? -1 : e.to.order;
            item = e.item.name;
            this.count = count;
        }
    }

    static final class Ledger {
        final Row[] rows;
        final List<Transfer> transfers = new ArrayList<>();

        Ledger(int size) {
            rows = new Row[size];
        }
    }

    Ledger finish(int a, int z) {
        Ledger l = new Ledger(owner.length);
        for (Building b : net.nodes) {
            int i = b.order;
            l.rows[i] = new Row(b, owner[i], stock[a][i], stock[z][i], made[z][i] - made[a][i], used[z][i] - used[a][i],
                    imported[z][i] - imported[a][i]);
        }
        for (Building b : net.nodes) {
            int i = b.order;
            for (Edge e = b.transfers; e != null; e = e.next) {
                int count = e.total - e.counts[a];
                if (count == 0)
                    continue;
                Transfer t = new Transfer(i, e, count);
                l.transfers.add(t);
                l.rows[i].out += count;
                if (t.to >= 0)
                    l.rows[t.to].in += count;
            }
        }
        for (int i = 0; i < owner.length; i++) {
            Row r = l.rows[i];
            l.rows[r.owner].balance += r.in + r.external + r.made - r.used - r.out;
            if (i == r.owner)
                r.balance += r.start - r.end;
        }
        for (int i = 0; i < consumed[z].length; i++) {
            var p = industry.processes[i];
            p.sampleSeconds = (z - a) * 60;
            p.sampled = consumed[z][i] - consumed[a][i];
            p.powerFraction = (float) ((power[z][i] - power[a][i]) / ((z - a) * 3600));
        }
        net.audit = null;
        return l;
    }

    public static final class Report {
        private final Ledger[] ledgers;
        public final int startTick, endTick, violations;
        public final boolean converged;

        Report(int start, int end, boolean converged, Ledger planned, Ledger existing) {
            startTick = start;
            endTick = end;
            this.converged = converged;
            ledgers = existing == null ? new Ledger[] { planned } : new Ledger[] { planned, existing };
            int errors = 0;
            for (Ledger l : ledgers)
                for (Row r : l.rows)
                    if (r.balance != 0)
                        errors++;
            violations = errors;
        }

        public String summary() {
            return "startTick=" + startTick + "\nendTick=" + endTick + "\nseconds=" + (endTick - startTick) / 60
                    + "\nconverged=" + converged + "\nviolations=" + violations
                    + "\n0=plan, 1=existing, -1=external receiver. Inventory is shared by owner. Balance is recorded at the owner.\n"
                    + "Consumed includes receiver handoffs, ammo conversion and discarded items.\n";
        }

        public String nodes() {
            StringBuilder s = new StringBuilder(
                    "network,id,x,y,block,owner,start,end,produced,consumed,imported,in,out,balance\n");
            for (int k = 0; k < ledgers.length; k++) {
                int id = 0;
                for (Row r : ledgers[k].rows)
                    s.append(k + "," + id++ + "," + r.x + "," + r.y + "," + r.block + "," + r.owner + "," + r.start
                            + "," + r.end + "," + r.made + "," + r.used + "," + r.external + "," + r.in + "," + r.out
                            + "," + r.balance + "\n");
            }
            return s.toString();
        }

        public String transfers() {
            StringBuilder s = new StringBuilder("network,from,to,item,count\n");
            for (int k = 0; k < ledgers.length; k++)
                for (Transfer t : ledgers[k].transfers)
                    s.append(k + "," + t.from + "," + t.to + "," + t.item + "," + t.count + "\n");
            return s.toString();
        }
    }
}
