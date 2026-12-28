package tech.elonext.nexus;

import java.io.IOException;

/** A central respondeu com erro. {@link #code} é um dos códigos do contrato (rate_limited, quota_exhausted, unauthorized…). */
public final class NexusException extends IOException {
    private static final long serialVersionUID = 1L;
    public final int status;
    public final String code;
    /** Segundos até valer a pena tentar de novo, ou 0. */
    public final int retryAfter;
    NexusException(int status, String code, String message, int retryAfter) { super(message); this.status = status; this.code = code; this.retryAfter = retryAfter; }
}
