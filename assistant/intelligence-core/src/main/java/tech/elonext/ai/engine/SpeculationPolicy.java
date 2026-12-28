package tech.elonext.ai.engine;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Selective speculative decoding (module 17, ADR-032). The engine can propose the tokens that followed the
 * same words earlier in the context and check them in one pass (elxengine -spec / SPEC). That pays only when
 * the answer copies its source, so the kind of request decides, never the engine's default:
 * conversation, rewriting, summaries and extraction run with 0. A kind that was on and keeps having its proposals refused is
 * paused by itself. An engine without the SPEC command generates normally, with no visible difference.
 * One instance lives as long as the app process; it keeps counts only, never text.
 */
public final class SpeculationPolicy {
    /** Master switch: false starts every engine exactly as before this policy existed. */
    public static final boolean ENABLED = true;
    /** Most tokens proposed per step; the engine adapts below it. */
    public static final int MAX_DRAFT = 8;
    /** Shortest source text, in characters, worth copying from when it comes inside the owner's message. */
    static final int MIN_SOURCE = 200;
    /** Judged over the last answers with at least this many proposed tokens in total. */
    static final int MIN_DRAFTED = 32, WINDOW = 4;
    /** Accepted share below which a kind is paused, and for how many answers before it is tried again. */
    static final double MIN_ACCEPTED = 0.40;
    static final int PAUSE = 12;

    private static final Pattern REWRITE = Pattern.compile("\\b(?:reescrev|reescrit|corrij|corrig|revis[ea]|parafras|reformul|melhor[ea]|traduz|troque|substitu)");
    private static final Pattern EXTRACT = Pattern.compile("\\b(?:extrai|extra[ií]|copi[ea]|transcrev|cit[ea]\\b|liste (?:tod|os nomes|as datas|os valores))");
    private static final Pattern SUMMARY = Pattern.compile("\\b(?:resum|sintetiz|pontos principais|principais pontos)");

    private final Set<LlmEngine.Task> on;
    private final Map<LlmEngine.Task, Deque<int[]>> recent = new EnumMap<>(LlmEngine.Task.class);
    private final Map<LlmEngine.Task, Integer> paused = new EnumMap<>(LlmEngine.Task.class);

    /**
     * Only answers built on retrieved passages: the one kind that was faster in every 2B run at the app's
     * temperature (ADR-060). EXTRACTION and SUMMARY are recognized but off: each gained in some runs and lost in others.
     */
    public SpeculationPolicy() { this(ENABLED ? EnumSet.of(LlmEngine.Task.GROUNDED) : EnumSet.noneOf(LlmEngine.Task.class)); }

    SpeculationPolicy(Set<LlmEngine.Task> on) { this.on = on; }

    /** False when no kind may speculate: the engine then starts without any of the arguments. */
    public boolean enabled() { return !on.isEmpty(); }

    /**
     * Start arguments. -spec-rs 0: a checkpoint only before each proposal, so requests with SPEC 0 pay nothing;
     * the snapshots of -spec-rs 1 slow every token of every request, including conversation.
     */
    public List<String> startArguments() {
        return enabled() ? Arrays.asList("-spec", Integer.toString(MAX_DRAFT), "-spec-rs", "0") : Collections.<String>emptyList();
    }

    /**
     * Kind of a request, from its normalized text (no accents, lower case) and where its source text comes from.
     * Anything unclear is CHAT, which never speculates.
     */
    public static LlmEngine.Task taskOf(String norm, int evidenceChars) {
        String n = norm == null ? "" : norm;
        // Only the instruction counts, not words of a pasted document: it comes before or after the text.
        String ask = n.length() <= 240 ? n : n.substring(0, 120) + " \n " + n.substring(n.length() - 120);
        if (REWRITE.matcher(ask).find()) return LlmEngine.Task.REWRITE;
        if (evidenceChars < MIN_SOURCE && n.length() < MIN_SOURCE) return LlmEngine.Task.CHAT;
        if (EXTRACT.matcher(ask).find()) return LlmEngine.Task.EXTRACTION;
        if (SUMMARY.matcher(ask).find()) return LlmEngine.Task.SUMMARY;
        return evidenceChars >= MIN_SOURCE ? LlmEngine.Task.GROUNDED : LlmEngine.Task.CHAT;
    }

    /** Tokens to propose per step for this answer; 0 = the normal loop. A paused kind counts down here. */
    public synchronized int draftFor(LlmEngine.Task task) {
        if (task == null || !on.contains(task)) return 0;
        Integer left = paused.get(task);
        if (left == null) return MAX_DRAFT;
        if (left > 1) paused.put(task, left - 1); else paused.remove(task);
        return 0;
    }

    /** Learns from one finished answer that ran with speculation on. */
    public synchronized void observe(LlmEngine.Task task, int drafted, int accepted) {
        if (task == null || !on.contains(task) || drafted <= 0) return;
        Deque<int[]> w = recent.get(task);
        if (w == null) { w = new ArrayDeque<>(); recent.put(task, w); }
        w.addLast(new int[] {drafted, Math.max(0, Math.min(drafted, accepted))});
        if (w.size() > WINDOW) w.removeFirst();
        int d = 0, a = 0;
        for (int[] x : w) { d += x[0]; a += x[1]; }
        if (d < MIN_DRAFTED || a >= MIN_ACCEPTED * d) return;
        paused.put(task, PAUSE);
        w.clear();
    }

    public synchronized boolean paused(LlmEngine.Task task) { return paused.containsKey(task); }
}
