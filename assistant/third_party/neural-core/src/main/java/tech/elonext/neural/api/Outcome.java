package tech.elonext.neural.api;

/**
 * What happened to a call. COMPLETED means a verifier confirmed the effect; REQUESTED means the
 * request was handed to Android without independent confirmation. Nothing here is guessed.
 */
public final class Outcome {
    public enum Status { COMPLETED, REQUESTED, NEEDS_CONFIRMATION, REJECTED, DUPLICATE, FAILED, TIMED_OUT, CIRCUIT_OPEN }

    public final Status status;
    public final String detail;
    public final int attempts;

    public Outcome(Status status, String detail, int attempts) {
        this.status = status; this.detail = detail == null ? "" : detail; this.attempts = attempts;
    }
    public static Outcome of(Status s, String detail) { return new Outcome(s, detail, 0); }
    public boolean ok() { return status == Status.COMPLETED || status == Status.REQUESTED; }
    @Override public String toString() { return status + (detail.isEmpty() ? "" : " (" + detail + ")") + (attempts > 0 ? " x" + attempts : ""); }
}
