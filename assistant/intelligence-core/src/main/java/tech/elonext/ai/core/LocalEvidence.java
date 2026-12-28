package tech.elonext.ai.core;

import tech.elonext.ai.storage.Db;
import java.util.*;

/**
 * Local evidence about how the assistant is doing (objective 100, T49): per route, how many answers, how many the
 * owner marked useful or not useful, and latency percentiles, read from the experiences table that stays on the
 * device. Only counts and times: no question or answer text is part of it, and nothing is sent anywhere.
 * Following the llm-observability skill: p50 and p95 rather than the mean, failures counted by kind
 * (ERROR, REFUSE, CLARIFY are routes of their own).
 */
public final class LocalEvidence {
    public static final class Route {
        public final String route;
        public final int answers, useful, notUseful;
        public final long p50Ms, p95Ms;
        Route(String route, int answers, int useful, int notUseful, long p50Ms, long p95Ms) {
            this.route = route; this.answers = answers; this.useful = useful; this.notUseful = notUseful; this.p50Ms = p50Ms; this.p95Ms = p95Ms;
        }
        /** Share of rated answers marked useful, or -1 when none was rated. */
        public double usefulShare() { int rated = useful + notUseful; return rated == 0 ? -1 : (double) useful / rated; }
    }

    public final int days;
    public final List<Route> routes;
    public final Route total;

    private LocalEvidence(int days, List<Route> routes, Route total) {
        this.days = days; this.routes = Collections.unmodifiableList(routes); this.total = total;
    }

    public boolean isEmpty() { return total.answers == 0; }

    static LocalEvidence of(Db db, long since, int days) {
        Map<String, List<Long>> lat = new TreeMap<>();
        Map<String, int[]> fb = new HashMap<>();
        List<Long> all = new ArrayList<>();
        int[] allFb = new int[2];
        for (Db.Row r : db.query("SELECT route, feedback, latency_ms FROM experiences WHERE created >= ?", since)) {
            String route = r.str("route") == null ? "?" : r.str("route");
            long ms = r.num("latency_ms");
            long f = r.num("feedback");
            lat.computeIfAbsent(route, k -> new ArrayList<>()).add(ms);
            all.add(ms);
            int[] c = fb.computeIfAbsent(route, k -> new int[2]);
            if (f > 0) { c[0]++; allFb[0]++; } else if (f < 0) { c[1]++; allFb[1]++; }
        }
        List<Route> routes = new ArrayList<>();
        for (Map.Entry<String, List<Long>> e : lat.entrySet()) {
            int[] c = fb.get(e.getKey());
            routes.add(new Route(e.getKey(), e.getValue().size(), c[0], c[1], percentile(e.getValue(), 50), percentile(e.getValue(), 95)));
        }
        routes.sort((a, b) -> b.answers - a.answers);
        return new LocalEvidence(days, routes, new Route("total", all.size(), allFb[0], allFb[1], percentile(all, 50), percentile(all, 95)));
    }

    /** Nearest-rank percentile; 0 for an empty list. */
    public static long percentile(List<Long> values, int p) {
        if (values.isEmpty()) return 0;
        List<Long> s = new ArrayList<>(values);
        Collections.sort(s);
        int rank = (int) Math.ceil(p / 100.0 * s.size());
        return s.get(Math.max(0, Math.min(s.size() - 1, rank - 1)));
    }
}
