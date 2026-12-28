package tech.elonext.ai.agent;

/** Reads a short order said in words {@link DeviceCommands} does not know. It only reads: running, asking and refusing stay here. */
public interface OtherWords {
    /** Null when it is not sure. */
    Reading read(String said);

    final class Reading {
        public enum Kind { ORDER, STOP, REFUSED }
        public final Kind kind;
        /** The same order in words {@link DeviceCommands#parse} knows; only for ORDER. */
        public final String order;
        private Reading(Kind kind, String order) { this.kind = kind; this.order = order; }

        public static Reading order(String words) { return new Reading(Kind.ORDER, words); }
        /** "para com isso". */
        public static Reading stop() { return new Reading(Kind.STOP, null); }
        /** "não abre o zap": asked not to do it. */
        public static Reading refused() { return new Reading(Kind.REFUSED, null); }
    }
}
