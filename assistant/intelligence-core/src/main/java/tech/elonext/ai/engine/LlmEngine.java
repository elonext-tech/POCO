package tech.elonext.ai.engine;

/** Local text generation with streaming and cooperative cancellation. */
public interface LlmEngine extends AutoCloseable {
    interface TokenSink { void piece(String text); }

    /** What an answer does with its source text; decides only how fast it is generated ({@link SpeculationPolicy}). */
    enum Task { CHAT, REWRITE, GROUNDED, SUMMARY, EXTRACTION }

    final class Stats {
        public final String reason; public final int promptTokens, reusedTokens, generated; public final long prefillMs, genMs, rssKb, peakKb;
        /** Tokens proposed and kept by speculation; both 0 when it was off. */
        public final int drafted, accepted;
        public Stats(String reason, int p, int r, int g, long pre, long gen, long rss) { this(reason, p, r, g, pre, gen, rss, 0); }
        /** peak = VmHWM of the engine process (highest resident memory since it started), 0 if unknown. */
        public Stats(String reason, int p, int r, int g, long pre, long gen, long rss, long peak) { this(reason, p, r, g, pre, gen, rss, peak, 0, 0); }
        public Stats(String reason, int p, int r, int g, long pre, long gen, long rss, long peak, int drafted, int accepted) { this.drafted = drafted; this.accepted = accepted; this.reason = reason; promptTokens = p; reusedTokens = r; generated = g; prefillMs = pre; genMs = gen; rssKb = rss; peakKb = peak; }
        /** Same numbers with another stop reason (e.g. "loop" when the repetition guard cut the answer). */
        public Stats withReason(String r) { return new Stats(r, promptTokens, reusedTokens, generated, prefillMs, genMs, rssKb, peakKb, drafted, accepted); }
        public double tokensPerSecond() { return genMs <= 0 ? 0 : generated * 1000.0 / genMs; }
        @Override public String toString() { return String.format(java.util.Locale.ROOT, "%s prompt=%d reuso=%d gerados=%d prefill=%dms %.1f tok/s rss=%dMB", reason, promptTokens, reusedTokens, generated, prefillMs, tokensPerSecond(), rssKb / 1024) + (drafted > 0 ? " especulação=" + accepted + "/" + drafted : ""); }
    }

    String modelId();
    int contextSize();

    /**
     * @param prompt full chat-template prompt
     * @param marks byte offsets of stable prefixes (system block, history) used for state checkpoints
     * @param grammar GBNF grammar or empty for free text
     */
    Stats generate(String prompt, int[] marks, int maxTokens, String grammar, TokenSink sink) throws Exception;

    /** Same answer, with a hint about the kind of request; an engine that has no use for it ignores it. */
    default Stats generate(Task task, String prompt, int[] marks, int maxTokens, String grammar, TokenSink sink) throws Exception {
        return generate(prompt, marks, maxTokens, grammar, sink);
    }

    void cancel();

    /** Drops cached context (conversation erased). */
    void reset();

    void setThreads(int threads, int threadsBatch);

    boolean healthy();

    @Override void close();
}
