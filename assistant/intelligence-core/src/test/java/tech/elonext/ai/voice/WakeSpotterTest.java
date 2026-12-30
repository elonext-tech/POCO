package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The light detector of names inside the listener, with a detector that recognizes one loudness as "Jarvis". */
class WakeSpotterTest {
    private int fed, called, woke;
    private final List<String> turns = new ArrayList<>();
    private final List<VoiceDiagnostics.Turn> ignored = new ArrayList<>();
    private final IncrementalAsrTest.Words asr = new IncrementalAsrTest.Words();
    private boolean expensive;
    private String trouble;

    /** "Jarvis" is 0.2 s of the loudest tone. */
    private static final class Loud implements WakeSpotter {
        long at; int run, quiet; boolean done;
        @Override public List<String> names() { return List.of("Jarvis"); }
        @Override public Hit feed(float[] x, int n) {
            for (int i = 0; i < n; i++) {
                at++;
                run = Math.abs(x[i]) > 0.93 ? run + 1 : run;
                quiet = Math.abs(x[i]) < 0.01 ? quiet + 1 : 0;
                if (!done && run > 500 && quiet > 100) { done = true; return new Hit("Jarvis", 0.9, at); }
            }
            return null;
        }
        @Override public void reset() { at = 0; run = 0; done = false; }
        @Override public void close() {}
    }

    private Listener listener(String... wanted) {
        Endpointer.Config cfg = new Endpointer.Config();
        FrontEnd raw = new FrontEnd(0); raw.setEnabled(false);
        SpeechEngines.Recognizer r = new SpeechEngines.Recognizer() {
            @Override public String id() { return "teste"; }
            @Override public String transcribe(float[] p, int sr) { String t = asr.transcribe(p, sr); return trouble == null ? t : ""; }
            @Override public boolean cheap() { return !expensive; }
            @Override public String trouble() { return trouble; }
            @Override public void close() {}
        };
        Listener l = new Listener(new VoiceCoreTest.FakeVad(), r, raw, new Endpointer(cfg, 512, 16000), WakeWord.defaults(), new VoiceDiagnostics(), new Listener.Sink() {
            @Override public void onTurn(String t, VoiceDiagnostics.Turn d) { turns.add(t); }
            @Override public void onIgnored(VoiceDiagnostics.Turn d) { ignored.add(d); }
            @Override public void onCalled() { called++; }
            @Override public void onWake() { woke++; }
        }, () -> 1000L + fed, cfg);
        l.setWakeSpotter(new Loud(), List.of(wanted));
        return l;
    }
    private void feed(Listener l, double s, double amp) {
        for (int left = (int) (s * 100); left > 0; left--) { float[] x = amp == 0 ? new float[160] : IncrementalAsrTest.tone(160, amp); fed += 10; l.feed(x, 0, 160); }
    }
    private void word(Listener l, int w) { feed(l, 0.45, IncrementalAsrTest.amp(w)); }

    @Test void theRequestIsCutAfterTheNameAndOnlyThatIsRecognized() {
        Listener l = listener("Jarvis");
        feed(l, 0.3, 0); feed(l, 0.2, 0.99); feed(l, 0.1, 0); word(l, 0); feed(l, 0.1, 0); word(l, 2); feed(l, 1.4, 0);
        assertEquals(List.of("liga lanterna"), turns);
        assertEquals(1, woke);
        assertEquals(Listener.Mode.SESSION, l.mode());
    }

    @Test void theNameAloneOpensTheConversationWithoutRecognizing() {
        Listener l = listener("Jarvis");
        feed(l, 0.3, 0); feed(l, 0.2, 0.99); feed(l, 1.4, 0);
        assertEquals(1, called);
        assertTrue(asr.lengths.isEmpty(), "nada foi transcrito");
        assertEquals(Listener.Mode.SESSION, l.mode());
    }

    @Test void speechWithoutAKnownNameIsNeverRecognized() {
        Listener l = listener("Jarvis");
        word(l, 0); feed(l, 0.1, 0); word(l, 2); feed(l, 1.4, 0);
        assertTrue(asr.lengths.isEmpty());
        assertTrue(turns.isEmpty());
        assertEquals(VoiceDiagnostics.Stage.WAKE, ignored.get(0).failedAt);
        assertEquals(Listener.Mode.WAKE, l.mode());
    }

    @Test void aNameItDoesNotKnowIsStillLookedForInTheText() {
        Listener l = listener("Jarvis", "Amora");
        word(l, 0); feed(l, 0.1, 0); word(l, 2); feed(l, 1.4, 0);
        assertTrue(asr.lengths.size() > 0);
    }

    @Test void anExpensiveRecognizerHearsTheTurnOnce() {
        expensive = true;
        Listener l = listener("Jarvis");
        l.setWakeSpotter(null, List.of("Jarvis"));
        l.setAhead(true); l.setPartialEveryMs(200);
        l.startSession();
        word(l, 0); feed(l, 0.1, 0); word(l, 2); feed(l, 1.4, 0);
        assertEquals(List.of("liga lanterna"), turns);
        assertEquals(1, asr.lengths.size());
    }

    @Test void whenNobodyCouldListenTheReasonArrives() {
        trouble = "o português não está baixado";
        Listener l = listener("Jarvis");
        l.pushToTalk();
        feed(l, 0.2, 0); word(l, 0); feed(l, 1.4, 0);
        assertEquals(VoiceDiagnostics.Stage.RECOGNITION, ignored.get(0).failedAt);
        assertEquals(trouble, ignored.get(0).trouble);
    }
}
