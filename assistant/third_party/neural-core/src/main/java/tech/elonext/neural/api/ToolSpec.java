package tech.elonext.neural.api;

import java.util.*;

/**
 * Declaration of a tool: identity, version, risk, typed arguments, limits and Android permissions.
 * A call is valid only if it names exactly these arguments with acceptable values.
 */
public final class ToolSpec {
    public final String id;
    public final int version;
    public final String description;
    public final Risk risk;
    public final List<ArgSpec> args;
    public final long timeoutMs;
    public final int maxAttempts;
    public final Set<String> permissions;

    private ToolSpec(Builder b) {
        if (b.id == null || !b.id.matches("[a-z][a-z0-9_.]{1,63}")) throw new IllegalArgumentException("invalid tool id: " + b.id);
        if (b.risk == null) throw new IllegalArgumentException("risk is required");
        if (b.timeoutMs <= 0 || b.timeoutMs > 120_000) throw new IllegalArgumentException("timeout must be 1..120000 ms");
        if (b.maxAttempts < 1 || b.maxAttempts > 5) throw new IllegalArgumentException("attempts must be 1..5");
        if (!b.risk.retryable() && b.maxAttempts != 1) throw new IllegalArgumentException(b.risk + " tools are never retried");
        Set<String> names = new HashSet<>();
        for (ArgSpec a : b.args) if (!names.add(a.name)) throw new IllegalArgumentException("duplicate argument " + a.name);
        id = b.id; version = b.version; description = b.description == null ? "" : b.description; risk = b.risk;
        args = Collections.unmodifiableList(new ArrayList<>(b.args));
        timeoutMs = b.timeoutMs; maxAttempts = b.maxAttempts;
        permissions = Collections.unmodifiableSet(new TreeSet<>(b.permissions));
    }

    /** Reasons the arguments are not acceptable; empty when they are. Unknown names are an error. */
    public List<String> validate(Map<String, String> given) {
        List<String> errors = new ArrayList<>();
        Map<String, String> in = given == null ? Collections.<String, String>emptyMap() : given;
        Set<String> known = new HashSet<>();
        for (ArgSpec a : args) {
            known.add(a.name);
            String e = a.check(in.get(a.name));
            if (e != null) errors.add(e);
        }
        for (String k : new TreeSet<>(in.keySet())) if (!known.contains(k)) errors.add(k + ": argumento desconhecido");
        return errors;
    }

    public static Builder builder(String id, Risk risk) { return new Builder(id, risk); }

    public static final class Builder {
        final String id; final Risk risk;
        int version = 1; String description; long timeoutMs = 5_000; int maxAttempts = 1;
        final List<ArgSpec> args = new ArrayList<>(); final Set<String> permissions = new TreeSet<>();
        Builder(String id, Risk risk) { this.id = id; this.risk = risk; }
        public Builder version(int v) { version = v; return this; }
        public Builder description(String d) { description = d; return this; }
        public Builder arg(ArgSpec a) { args.add(a); return this; }
        public Builder timeoutMs(long t) { timeoutMs = t; return this; }
        public Builder maxAttempts(int n) { maxAttempts = n; return this; }
        public Builder permission(String p) { permissions.add(p); return this; }
        public ToolSpec build() { return new ToolSpec(this); }
    }
}
