package tech.elonext.ai.voice;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Speech start/end decisions on detector frames, with hysteresis, pre-roll, hangover and an adaptive end
 * of turn. The silence that ends a turn is not fixed: it starts from the owner's own pauses (the 90th
 * percentile of pauses seen inside earlier utterances plus a margin, bounded) and is extended when the
 * text so far is grammatically open ("quero que você...", see {@link TurnCompleteness}).
 */
public final class Endpointer {
    public enum Event { NONE, START, END, TOO_LONG }

    public static final class Config {
        public float startThreshold = 0.5f, stopThreshold = 0.35f;
        public int startFrames = 3;              // consecutive speech frames to open (about 96 ms)
        public int preRollMs = 480;
        public int minSpeechMs = 220;            // shorter bursts are clicks or coughs
        public int baseSilenceMs = 640, minSilenceMs = 420, maxSilenceMs = 1600;
        /** Silence that ends a turn whose text already is a whole order (T67): "abre o WhatsApp" needs no more waiting. */
        public int quickSilenceMs = 420;
        public int openTurnExtraMs = 700;        // added while the sentence is grammatically open
        public int maxUtteranceMs = 20000;
        /** While the assistant speaks (barge-in): more evidence before a turn opens, so residual echo does not. */
        public int strictStartFrames = 7;
        public float strictStartThreshold = 0.8f;
    }

    private final Config c;
    private final int frameMs;
    private boolean inSpeech;
    private int run, silenceFrames, speechFrames, totalFrames;
    private boolean openTurn, quick;
    private final List<Integer> pauses = new ArrayList<>();
    private int adaptiveSilenceMs;
    private int lastEndSilenceMs;
    private boolean strict;

    public Endpointer(Config config, int frameSamples, int sampleRate) {
        c = config;
        frameMs = Math.max(1, frameSamples * 1000 / sampleRate);
        adaptiveSilenceMs = c.baseSilenceMs;
    }

    public boolean inSpeech() { return inSpeech; }
    public int frameMs() { return frameMs; }

    /** Hint from partial recognition: true while the turn is grammatically open. */
    public void setOpenTurn(boolean open) { openTurn = open; }

    /** The words so far are a complete order; forgotten as soon as the person speaks again. */
    public void setQuick(boolean on) { quick = on; }

    /** Silence since the last speech inside the turn in progress; 0 while speaking or with no turn. */
    public int silenceMs() { return inSpeech ? silenceFrames * frameMs : 0; }

    public int silenceToEndMs() { return quick ? Math.min(c.quickSilenceMs, adaptiveSilenceMs) : Math.min(c.maxSilenceMs, adaptiveSilenceMs + (openTurn ? c.openTurnExtraMs : 0)); }
    public int lastEndSilenceMs() { return lastEndSilenceMs; }

    /** Strict while the assistant's own voice plays (half-duplex fallback when echo cancellation is weak). */
    public void setStrict(boolean on) { strict = on; if (!on) run = 0; }
    public boolean strict() { return strict; }

    public void setStartThreshold(float t) { c.startThreshold = Math.max(0.2f, Math.min(0.95f, t)); }

    public Event onFrame(float prob) {
        if (!inSpeech) {
            float thr = strict ? Math.max(c.strictStartThreshold, c.startThreshold) : c.startThreshold;
            int need = strict ? Math.max(c.strictStartFrames, c.startFrames) : c.startFrames;
            run = prob >= thr ? run + 1 : 0;
            if (run >= need) {
                inSpeech = true;
                speechFrames = run; silenceFrames = 0; totalFrames = run; openTurn = false;
                return Event.START;
            }
            return Event.NONE;
        }
        totalFrames++;
        if (prob >= c.stopThreshold) {
            if (silenceFrames * frameMs >= 120) recordPause(silenceFrames * frameMs);   // a pause inside the turn
            silenceFrames = 0; speechFrames++; quick = false;
        } else {
            silenceFrames++;
        }
        if (totalFrames * frameMs >= c.maxUtteranceMs) { close(); return Event.TOO_LONG; }
        if (silenceFrames * frameMs >= silenceToEndMs()) {
            boolean real = speechFrames * frameMs >= c.minSpeechMs;
            lastEndSilenceMs = silenceFrames * frameMs;
            close();
            return real ? Event.END : Event.NONE;
        }
        return Event.NONE;
    }

    /** Frames of trailing silence that belong to the closed segment and can be dropped before recognition. */
    public int trailingSilenceFrames() { return silenceFrames; }

    /** Forgets the turn in progress (listening was paused); the learned pauses stay. */
    public void reset() { close(); silenceFrames = 0; speechFrames = 0; totalFrames = 0; }

    private void close() { inSpeech = false; run = 0; openTurn = false; quick = false; }

    private void recordPause(int ms) {
        pauses.add(ms);
        if (pauses.size() > 64) pauses.remove(0);
        if (pauses.size() >= 5) {
            int[] a = new int[pauses.size()];
            for (int i = 0; i < a.length; i++) a[i] = pauses.get(i);
            Arrays.sort(a);
            int p90 = a[(int) Math.floor(0.9 * (a.length - 1))];
            adaptiveSilenceMs = Math.max(c.minSilenceMs, Math.min(c.maxSilenceMs, p90 + 200));
        }
    }

    public int adaptiveSilenceMs() { return adaptiveSilenceMs; }
    public void restoreAdaptiveSilenceMs(int ms) { adaptiveSilenceMs = Math.max(c.minSilenceMs, Math.min(c.maxSilenceMs, ms)); }
}
