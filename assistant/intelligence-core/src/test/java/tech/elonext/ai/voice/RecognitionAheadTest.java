package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** T67: the turn is recognized inside its closing silence, and a whole order ends sooner. */
class RecognitionAheadTest {
    /** Milliseconds of audio fed when each turn arrived. */
    private final List<Integer> at = new ArrayList<>();
    private final List<String> turns = new ArrayList<>();
    private final List<Boolean> ahead = new ArrayList<>();
    private int fed;
    private final IncrementalAsrTest.Words asr = new IncrementalAsrTest.Words();

    private static FrontEnd raw() { FrontEnd f = new FrontEnd(0); f.setEnabled(false); return f; }

    private Listener listener(boolean on) {
        Endpointer.Config cfg = new Endpointer.Config();
        Listener l = new Listener(new VoiceCoreTest.FakeVad(), asr, raw(), new Endpointer(cfg, 512, 16000), WakeWord.defaults(), new VoiceDiagnostics(),
            (t, d) -> { turns.add(t); at.add(fed); ahead.add(d.ahead); }, () -> 1000L + fed, cfg);
        l.setAhead(on);
        l.startSession();
        return l;
    }

    private void feed(Listener l, double seconds, double amp) {
        for (int left = (int) (seconds * 16000 / 160); left > 0; left--) {
            float[] x = amp == 0 ? new float[160] : IncrementalAsrTest.tone(160, amp);
            fed += 10;
            l.feed(x, 0, x.length);
        }
    }
    private void word(Listener l, int w) { feed(l, 0.45, IncrementalAsrTest.amp(w)); }

    @Test void theTextIsReadyWhenTheSilenceEndsAndIsTheSame() {
        Listener l = listener(false);
        word(l, 0); feed(l, 0.1, 0); word(l, 2); feed(l, 1.2, 0);
        assertEquals(1, turns.size());
        assertFalse(ahead.get(0));
        String before = turns.get(0);
        int calls = asr.lengths.size(), length = asr.lengths.get(0), when = at.get(0);

        turns.clear(); at.clear(); ahead.clear(); asr.lengths.clear(); fed = 0;
        l = listener(true);
        word(l, 0); feed(l, 0.1, 0); word(l, 2); feed(l, 1.2, 0);
        assertEquals(before, turns.get(0));
        assertTrue(ahead.get(0));
        assertEquals(calls, asr.lengths.size(), "one recognition, only earlier");
        assertTrue(Math.abs(length - asr.lengths.get(0)) <= 512, "same audio");
        assertEquals(when, at.get(0), "without a whole order the silence is the usual one");
    }

    @Test void aWholeOrderEndsTheTurnSooner() {
        Listener l = listener(true);
        l.setWholeOrder(t -> t.equals("liga lanterna"));
        word(l, 0); feed(l, 0.1, 0); word(l, 2);
        int stopped = fed;
        feed(l, 1.2, 0);
        assertEquals(1, turns.size());
        assertTrue(at.get(0) - stopped <= 500, "ended after " + (at.get(0) - stopped) + " ms");
    }

    @Test void goingOnAfterThePauseKeepsTheWholeSentence() {
        Listener l = listener(true);
        l.setWholeOrder(t -> t.equals("liga lanterna"));
        word(l, 0); feed(l, 0.1, 0); word(l, 2); feed(l, 0.32, 0); word(l, 5); feed(l, 0.1, 0); word(l, 7); feed(l, 1.2, 0);
        assertEquals(1, turns.size(), turns.toString());
        assertEquals("liga lanterna abre spotify", turns.get(0));
    }

    @Test void aModelStillLoadingIsNotWaitedFor() {
        boolean[] ready = {false};
        SpeechEngines.Recognizer slow = new SpeechEngines.Recognizer() {
            @Override public String id() { return "x"; }
            @Override public String transcribe(float[] p, int sr) { return asr.transcribe(p, sr); }
            @Override public boolean ready() { return ready[0]; }
            @Override public void close() {}
        };
        Endpointer.Config cfg = new Endpointer.Config();
        Listener l = new Listener(new VoiceCoreTest.FakeVad(), slow, raw(), new Endpointer(cfg, 512, 16000), WakeWord.defaults(), new VoiceDiagnostics(),
            (t, d) -> { turns.add(t); ahead.add(d.ahead); }, () -> 1000L + fed, cfg);
        l.startSession();
        word(l, 0); feed(l, 0.1, 0); word(l, 2); feed(l, 1.2, 0);
        assertEquals(1, turns.size());
        assertFalse(ahead.get(0));
    }

    @Test void switchingOffDuringTheRecognitionAheadDropsTheTurn() {
        for (boolean close : new boolean[]{true, false}) {
            Listener[] box = new Listener[1];
            SpeechEngines.Recognizer during = new SpeechEngines.Recognizer() {
                @Override public String id() { return "x"; }
                @Override public String transcribe(float[] p, int sr) {
                    if (close) box[0].close(); else { box[0].setIdleMode(Listener.Mode.PAUSED); box[0].endSession(); }
                    return "liga lanterna";
                }
                @Override public void close() {}
            };
            Endpointer.Config cfg = new Endpointer.Config();
            box[0] = new Listener(new VoiceCoreTest.FakeVad(), during, raw(), new Endpointer(cfg, 512, 16000), WakeWord.defaults(), new VoiceDiagnostics(),
                (t, d) -> turns.add(t), () -> 1000L + fed, cfg);
            box[0].startSession();
            word(box[0], 0); word(box[0], 2); feed(box[0], 1.5, 0);
            assertTrue(turns.isEmpty(), "close=" + close);
        }
    }
}
