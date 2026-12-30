package tech.elonext.ai.knowledge;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

/**
 * The owner's own central (docs/CENTRAL.md): the large library that does not fit the phone, on the owner's computer.
 * It is asked only when nothing on the phone answers, after the owner connected it once. It gets the question with
 * personal numbers and secrets removed, never memories or documents; of the conversation, only what was already said to it.
 */
public interface CentralSource {
    /** Connected, allowed and not known to be out of reach right now. Never waits for the network. */
    boolean ready();

    /** It also holds a free conversation now. A library only answers with what it keeps. */
    default boolean talks() { return ready(); }

    /** Why a question may stay without the central: never connected or turned off, or connected and out of reach now, or the account is suspended there. Never waits for the network. */
    enum Reach { OFF, UNREACHABLE, SUSPENDED, READY }

    default Reach reach() { return ready() ? Reach.READY : Reach.OFF; }

    /** Pieces of a written answer arrive in {@code piece} as they are made. Any failure is an {@link IOException}. */
    Answer ask(String question, Consumer<String> piece) throws IOException;

    /**
     * Free conversation, translation and writing. {@code before}: {role, text} of what this same central was asked and
     * answered, oldest first, only when the request leans on it. {@code language}: of the answer. A library does not talk.
     */
    default Answer talk(String request, List<String[]> before, String language) throws IOException { throw new IOException("esta central não conversa"); }

    /** A question that leans on the ones before: whoever talks gets them, a library is asked the question alone. */
    default Answer follow(String question, List<String[]> before, String language) throws IOException { return talks() ? talk(question, before, language) : ask(question, null); }

    /**
     * The same request, shown while it is written: {@code draft} gets the whole provisional text each time, "" when the
     * central took it back. A draft is only for the screen; the answer is what this returns. Without one, nothing is shown early.
     */
    default Answer talk(String request, List<String[]> before, String language, Consumer<String> draft) throws IOException { return talk(request, before, language); }

    default Answer ask(String question, List<String[]> before, String language, Consumer<String> draft) throws IOException { return before.isEmpty() ? ask(question, null) : follow(question, before, language); }

    /** The person cancelled, or it took too long: what is being asked now ends there too, instead of going on unread. */
    default void stop() { }

    final class Answer {
        /** Text written by the central over the passages, or "" when the passages are the answer. */
        public final String text;
        /** The first passage answers the question by itself. */
        public final boolean direct;
        public final List<OnlineSource.Page> pages;
        /** The answer's name at the central, to contest it later; "" when it cannot be contested. */
        public final String ref;
        /** Why it is not certain: "", "stale", "under_review", "unverified", "unsourced" (a fact written without any source); "free" for conversation and writing, which state no fact; or "ask" when the central asks back and {@link #text} is the question. */
        public final String doubt;
        public Answer(String text, boolean direct, List<OnlineSource.Page> pages) { this(text, direct, pages, "", ""); }
        public Answer(String text, boolean direct, List<OnlineSource.Page> pages, String ref, String doubt) { this.text = text; this.direct = direct; this.pages = pages; this.ref = ref; this.doubt = doubt; }
    }
}
