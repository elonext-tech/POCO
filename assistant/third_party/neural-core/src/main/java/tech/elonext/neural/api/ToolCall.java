package tech.elonext.neural.api;

import java.util.*;

/** A proposed call. Origin says who proposed it; only the user can confirm a sensitive one. */
public final class ToolCall {
    public enum Origin { USER_RULE, MODEL, ROUTINE }

    public final String toolId;
    public final Map<String, String> args;
    public final String idempotencyKey;
    /** True when the caller gave the key (same request delivered twice); false when it was derived from the arguments. */
    public final boolean explicitKey;
    public final Origin origin;

    public ToolCall(String toolId, Map<String, String> args, String idempotencyKey, Origin origin) {
        this.toolId = Objects.requireNonNull(toolId);
        this.args = Collections.unmodifiableMap(new TreeMap<>(args == null ? Collections.<String, String>emptyMap() : args));
        this.explicitKey = idempotencyKey != null;
        this.idempotencyKey = idempotencyKey == null ? toolId + "|" + this.args : idempotencyKey;
        this.origin = Objects.requireNonNull(origin);
    }
}
