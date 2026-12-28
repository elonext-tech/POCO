package tech.elonext.ai.knowledge;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

/**
 * The owner's own central (docs/CENTRAL.md): the large library that does not fit the phone, on the owner's computer.
 * It is asked only when nothing on the phone answers, after the owner connected it once. It gets the question with
 * personal numbers and secrets removed, never memories, documents or the conversation.
 */
public interface CentralSource {
    /** Connected, allowed and not known to be out of reach right now. Never waits for the network. */
    boolean ready();

    /** Pieces of a written answer arrive in {@code piece} as they are made. Any failure is an {@link IOException}. */
    Answer ask(String question, Consumer<String> piece) throws IOException;

    final class Answer {
        /** Text written by the central over the passages, or "" when the passages are the answer. */
        public final String text;
        /** The first passage answers the question by itself. */
        public final boolean direct;
        public final List<OnlineSource.Page> pages;
        /** The answer's name at the central, to contest it later; "" when it cannot be contested. */
        public final String ref;
        /** Why it is not certain: "", "stale", "under_review", "unverified"; or "ask" when the central asks back and {@link #text} is the question. */
        public final String doubt;
        public Answer(String text, boolean direct, List<OnlineSource.Page> pages) { this(text, direct, pages, "", ""); }
        public Answer(String text, boolean direct, List<OnlineSource.Page> pages, String ref, String doubt) { this.text = text; this.direct = direct; this.pages = pages; this.ref = ref; this.doubt = doubt; }
    }
}
