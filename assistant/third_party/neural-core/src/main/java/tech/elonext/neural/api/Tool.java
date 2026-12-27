package tech.elonext.neural.api;

import java.util.Map;

/** An adapter that performs one declared tool, for example through an Android intent. */
public interface Tool {
    ToolSpec spec();

    /** Performs the call with already validated arguments. Throw {@link TransientFailure} only for failures worth retrying. */
    Outcome run(Map<String, String> args) throws Exception;

    /** Independent check of the effect; return null when the tool cannot verify (the outcome stays REQUESTED). */
    default Boolean verify(Map<String, String> args) { return null; }

    /** A failure that may succeed if tried again (busy service, timeout of a dependency). */
    final class TransientFailure extends Exception {
        private static final long serialVersionUID = 1L;
        public TransientFailure(String message) { super(message); }
    }
}
