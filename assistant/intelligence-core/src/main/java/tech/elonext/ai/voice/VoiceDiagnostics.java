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
 * interpretation (intent and confidence) → execution (result). The last 50 are exportable and can be kept between
 * processes ({@link #kept}, {@link #restore}); transcripts stay on the device like the rest of the owner's data, and what
 * was not said to the assistant is not kept at all.
 */
public final class VoiceDiagnostics {
    public enum Stage { CAPTURE, DETECTION, SPEAKER, RECOGNITION, WAKE, INTERPRETATION, EXECUTION, OK }

    public static final class Turn {
        /** Said to the assistant (an open conversation or a tap), not just heard while waiting for the name. Not stored. */
        public boolean addressed;
        public long at;
        public double speechDb = Levels.FLOOR_DB, noiseDb = Levels.FLOOR_DB, gainDb;
        public int clipped, speechMs, endSilenceMs;
        /** The part of the segment that was voice, without the recording kept before it nor the pause after. */
        public int voicedMs;
        /** Before our gain: share of samples at full scale, and speech that began before the microphone or went past the limit. */
        public double clippedShare;
        public boolean cutStart, cutEnd, muted;
        /** Sound of this turn that waited too long to be heard and was dropped. */
        public int lostMs;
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
        /** The voice was compared with the owner's and matched. False also when nobody compared: too short, or heard by another recognizer. */
        public boolean ownerChecked;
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
        /** No engine could listen to this turn, and why; empty when one did. Only for the screen of the moment. */
        public String trouble = "";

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
            if (lostMs > 0) m.put("lostMs", (long) lostMs);
            if (clippedShare > 0) m.put("clippedShare", Math.round(clippedShare * 10000) / 10000.0);
            if (cutStart) m.put("cutStart", true);
            if (cutEnd) m.put("cutEnd", true);
            if (muted) m.put("muted", true);
            if (ahead) m.put("ahead", true);
            return m;
        }
        static Turn fromMap(Map<String, Object> m) {
            Turn t = new Turn();
            t.at = Json.num(m, "at", 0); t.speechDb = Json.dbl(m, "speechDb", Levels.FLOOR_DB); t.noiseDb = Json.dbl(m, "noiseDb", Levels.FLOOR_DB); t.gainDb = Json.dbl(m, "gainDb", 0);
            t.clipped = (int) Json.num(m, "clipped", 0); t.clippedShare = Json.dbl(m, "clippedShare", 0); t.lostMs = (int) Json.num(m, "lostMs", 0);
            t.cutStart = Json.bool(m, "cutStart", false); t.cutEnd = Json.bool(m, "cutEnd", false); t.muted = Json.bool(m, "muted", false); t.ahead = Json.bool(m, "ahead", false);
            t.capture = Json.str(m, "capture", ""); t.speechMs = (int) Json.num(m, "speechMs", 0); t.endSilenceMs = (int) Json.num(m, "endSilenceMs", 0);
            t.recognizer = Json.str(m, "recognizer", ""); t.recognizeMs = Json.num(m, "recognizeMs", 0); t.answerMs = Json.num(m, "answerMs", 0);
            t.text = Json.str(m, "text", ""); t.wakeScore = Json.dbl(m, "wakeScore", 0); t.speakerScore = Json.dbl(m, "speakerScore", Double.NaN);
            t.intent = Json.str(m, "intent", ""); t.intentConfidence = Json.dbl(m, "intentConfidence", 0); t.result = Json.str(m, "result", ""); t.understood = Json.str(m, "understood", "");
            t.heldMs = (int) Json.num(m, "heldMs", 0); t.backchannel = Json.bool(m, "backchannel", false); t.reason = Json.str(m, "reason", "");
            t.failedAt = Stage.valueOf(Json.str(m, "failedAt", Stage.OK.name()));
            return t;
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

    /** The turns to be stored before Android ends the process. Speech nobody addressed to the assistant goes without its words. */
    public synchronized String kept() {
        List<Object> l = new ArrayList<>();
        for (Turn t : turns) {
            Map<String, Object> m = t.toMap();
            if (t.failedAt == Stage.WAKE || t.failedAt == Stage.SPEAKER) m.put("text", "");
            l.add(m);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("turns", l);
        return Json.write(m);
    }

    /** Puts back what {@link #kept} gave to an earlier process, before the turns of this one. Unreadable: nothing changes. */
    @SuppressWarnings("unchecked") public synchronized void restore(String kept) {
        if (kept == null || kept.isEmpty()) return;
        List<Turn> old = new ArrayList<>();
        try { for (Object o : Json.list(Json.object(kept), "turns")) old.add(Turn.fromMap((Map<String, Object>) o)); }
        catch (RuntimeException e) { return; }
        for (int i = old.size() - 1; i >= 0 && turns.size() < 50; i--) {
            Turn t = old.get(i);
            if (t.failedAt == Stage.OK && t.result.isEmpty() && t.reason.isEmpty()) { t.failedAt = Stage.EXECUTION; t.reason = "o aplicativo foi encerrado antes de responder"; }
            turns.addFirst(t);
        }
    }

    public synchronized void clear() { turns.clear(); missedByDetector = 0; }

    public synchronized String toJson() {
        List<Object> l = new ArrayList<>();
        for (Turn t : turns) l.add(t.toMap());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("summary", new LinkedHashMap<String, Object>(summary()));
        m.put("turns", l);
        return Json.write(m);
    }
}
