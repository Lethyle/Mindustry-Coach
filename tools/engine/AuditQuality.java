package mod.planning.layout;

import java.util.*;
import mod.mining.MiningLayout;

public class AuditQuality {
    public static volatile Thread tracing, experiment;

    public static void removeCompression(LayoutResult r, float c) {
        r.penalty -= c;
    }

    public static int streams(LayoutResult r) {
        return r.streams;
    }

    static int calls, success;
    static long ns;
    static HashSet<String> unique = new HashSet<>(), ok = new HashSet<>();

    static String id(LayoutResult r) {
        StringBuilder s = new StringBuilder();
        for (int[] p : r.placements)
            s.append(Arrays.toString(p));
        s.append('/');
        for (int[] p : r.links)
            s.append(Arrays.toString(p));
        return s.toString();
    }

    static void log(LayoutResult r, boolean accepted, long elapsed) {
        if (tracing != Thread.currentThread())
            return;
        calls++;
        ns += elapsed;
        String key = id(r);
        unique.add(key);
        if (accepted) {
            ok.add(key);
            success++;
        }
    }

    public static String finish() {
        tracing = null;
        String result = calls + " " + unique.size() + " " + success + " " + ok.size() + " " + ns / 1000;
        calls = success = 0;
        ns = 0;
        unique.clear();
        ok.clear();
        return result;
    }

    public static Runnable test(MiningLayout l) {
        LayoutGrid g = l.input;
        var q = new RouteQuality(g);
        var r = new LayoutResult();
        r.placements.addAll(l.drills);
        for (int[] a : l.links)
            if (!g.destination[(a[1] - g.bottom) * g.width + a[0] - g.left])
                r.links.add(a.clone());
        return () -> {
            if (!q.assess(r))
                throw new AssertionError(q.failure);
        };
    }
}
