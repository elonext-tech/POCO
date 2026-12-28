package tech.elonext.ai.bridge;

import java.util.*;

/**
 * Bookkeeping of Neural Bridge requests (§18), kept free of Android so it is tested on the JVM:
 * who owns each request, how many run at once per client and in total, and when each one times out.
 * The service asks {@link #admit} before queueing, {@link #finish} when done, cancels {@link #expired}
 * requests and {@link #ofCallback} ones when a client process dies.
 */
public final class RequestTracker {
    public static final int PER_CLIENT = 2, TOTAL = 8;

    private static final class Entry {
        final String pkg; final Object callback; final long deadline;
        Entry(String pkg, Object callback, long deadline) { this.pkg = pkg; this.callback = callback; this.deadline = deadline; }
    }

    private final Map<String, Entry> live = new LinkedHashMap<>();
    private final int perClient, total;

    public RequestTracker() { this(PER_CLIENT, TOTAL); }
    public RequestTracker(int perClient, int total) { this.perClient = perClient; this.total = total; }

    /** Registers the request, or returns "busy" when the client or the whole bridge is at its limit. */
    public synchronized String admit(String pkg, String id, Object callback, long now, long timeoutMs) {
        if (live.size() >= total) return "busy";
        int mine = 0;
        for (Entry e : live.values()) if (e.pkg.equals(pkg)) mine++;
        if (mine >= perClient) return "busy";
        live.put(id, new Entry(pkg, callback, now + timeoutMs));
        return null;
    }

    /** True if the request was still live (so exactly one of finish, timeout or death reports it). */
    public synchronized boolean finish(String id) { return live.remove(id) != null; }

    public synchronized String owner(String id) { Entry e = live.get(id); return e == null ? null : e.pkg; }

    public synchronized int running(String pkg) { int n = 0; for (Entry e : live.values()) if (e.pkg.equals(pkg)) n++; return n; }

    public synchronized int size() { return live.size(); }

    /** Requests past their deadline, oldest first; still live until the caller finishes them. */
    public synchronized List<String> expired(long now) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Entry> e : live.entrySet()) if (now >= e.getValue().deadline) out.add(e.getKey());
        return out;
    }

    /** Requests whose callback belongs to a client that went away. */
    public synchronized List<String> ofCallback(Object callback) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Entry> e : live.entrySet()) if (e.getValue().callback == callback) out.add(e.getKey());
        return out;
    }
}
