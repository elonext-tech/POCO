package tech.elonext.ai.voice;

import tech.elonext.ai.util.Json;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-turn record split by stage, so a failure is attributed to the stage that caused it:
 * capture (level, noise, gain, clipping) → detection (voice detector) → recognition (text, latency) →
 * interpretation (intent and confidence) → execution (result). Kept in memory (last 50) and exportable;
 * transcripts stay on the device like the rest of the owner's data.
 */
public final class VoiceDiagnostics {
    public enum Stage { CAPTURE, DETECTION, SPEAKER, RECOGNITION, WAKE, INTERPRETATION, EXECUTION, OK }

    public static final class Turn {
        public long at;
        public double speechDb = Levels.FLOOR_DB, noiseDb = Levels.FLOOR_DB, gainDb;
        public int clipped, speechMs, endSilenceMs;
        /** Before our gain: share of samples at full scale, and speech that began before the microphone or went past the limit. */
        public double clippedShare;
        public boolean cutStart, cutEnd, muted;
        /** Which microphone, source and effects of the phone were in use. */
        public String capture = "";
        public long recognizeMs;
        /** From the recognized text to the finished answer or action. */
        public long answerMs;
        /** Recognized during the closing silence (T67), so {@link #recognizeMs} was not waited for after it. */
        public boolean ahead;
        public String recognizer = "", text = "";
        public double wakeScore;
        /** Cosine against the enrolled owner; NaN when not measured (no enrollment, or too short to count). */
        public double speakerScore = Double.NaN;
        public String intent = "";
        public double intentConfidence;
        public String result = "";
        /** How the orchestrator read the turn when it differs from what was heard ("e amanhã?" → the full request). */
        public String understood = "";
        /** Extra wait because the sentence sounded unfinished (semantic turn-taking). */
        public int heldMs;
        /** A short acknowledgement was spoken because the answer took a while. */
        public boolean backchannel;
        public Stage failedAt = Stage.OK;
        public String reason = "";

        public double snrDb() { return speechDb - noiseDb; }
        public double realTimeFactor() { return speechMs <= 0 ? 0 : recognizeMs / (double) speechMs; }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("at", at); m.put("speechDb", r(speechDb)); m.put("noiseDb", r(noiseDb)); m.put("snrDb", r(snrDb()));
            m.put("gainDb", r(gainDb)); m.put("clipped", (long) clipped); m.put("captureQuality", CaptureQuality.of(this).name()); m.put("capture", capture); m.put("speechMs", (long) speechMs);
            m.put("endSilenceMs", (long) endSilenceMs); m.put("recognizer", recognizer); m.put("recognizeMs", recognizeMs); m.put("answerMs", answerMs);
            m.put("rtf", r(realTimeFactor())); m.put("text", text); m.put("wakeScore", r(wakeScore));
            m.put("intent", intent); m.put("intentConfidence", r(intentConfidence)); m.put("result", result);
            if (!understood.isEmpty()) m.put("understood", understood);
            if (!Double.isNaN(speakerScore)) m.put("speakerScore", r(speakerScore));
            m.put("heldMs", (long) heldMs); m.put("backchannel", backchannel);
            m.put("failedAt", failedAt.name()); m.put("reason", reason);
            return m;
        }
        private static double r(double v) { return Math.round(v * 100) / 100.0; }
    }

    private final Deque<Turn> turns = new ArrayDeque<>();
    private int missedByDetector;

    public synchronized void add(Turn t) {
        turns.addLast(t);
        while (turns.size() > 50) turns.removeFirst();
    }

    /** Sound clearly above the noise for a while, but the voice detector never opened a turn. */
    public synchronized void detectorMiss(long at, double levelDb, double noiseDb, int ms) {
        missedByDetector++;
        Turn t = new Turn();
        t.at = at; t.speechDb = levelDb; t.noiseDb = noiseDb; t.speechMs = ms;
        t.failedAt = Stage.DETECTION; t.reason = "som acima do ruído sem abertura do detector de voz";
        add(t);
    }

    public synchronized int detectorMisses() { return missedByDetector; }

    public synchronized List<Turn> recent() { return new ArrayList<>(turns); }

    public synchronized Turn last() { return turns.peekLast(); }

    /** Counts of failures per stage over the kept turns: what to fix first. */
    public synchronized Map<String, Long> summary() {
        Map<String, Long> m = new LinkedHashMap<>();
        for (Stage s : Stage.values()) m.put(s.name(), 0L);
        for (Turn t : turns) m.put(t.failedAt.name(), m.get(t.failedAt.name()) + 1);
        return m;
    }

    public synchronized String toJson() {
        List<Object> l = new ArrayList<>();
        for (Turn t : turns) l.add(t.toMap());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("summary", new LinkedHashMap<String, Object>(summary()));
        m.put("turns", l);
        return Json.write(m);
    }
}
