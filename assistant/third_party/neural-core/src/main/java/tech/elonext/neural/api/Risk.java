package tech.elonext.neural.api;

/**
 * How much harm a tool can do. The executor decides from this alone, never from the model's words.
 */
public enum Risk {
    /** Reads state (battery, time). May be retried. */
    READ_ONLY,
    /** Changes state that can be undone (torch, volume). May be retried. */
    REVERSIBLE,
    /** Reaches other people, costs money or cannot be undone (call, message). Needs the user's confirmation, never retried. */
    SENSITIVE,
    /** Never executed, whoever asks. Kept so a skill can declare and document what it refuses. */
    FORBIDDEN;

    public boolean retryable() { return this == READ_ONLY || this == REVERSIBLE; }
    public boolean needsConfirmation() { return this == SENSITIVE; }
}
