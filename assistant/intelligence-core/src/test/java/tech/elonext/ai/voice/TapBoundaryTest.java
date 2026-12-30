package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** What the room said before the tap is not part of the request: it never reaches a recognizer as something said to the assistant. */
class TapBoundaryTest {
    private static final double ROOM = 0.9, OWNER = 0.3;
    private long fed;
    private final List<Double> loudest = new ArrayList<>();
    private final List<String> turns = new ArrayList<>();
    private Runnable meanwhile = () -> {};

    private Listener listener() {
        Endpointer.Config cfg = new Endpointer.Config();
        FrontEnd raw = new FrontEnd(0); raw.setEnabled(false);
        SpeechEngines.Recognizer r = new SpeechEngines.Recognizer() {
            @Override public String id() { return "teste"; }
            @Override public String transcribe(float[] p, int sr) {
                double m = 0; for (float x : p) m = Math.max(m, Math.abs(x));
                loudest.add(m); meanwhile.run();
                return m > 0.6 ? "conversa da sala" : "que horas são";
            }
            @Override public void close() {}
        };
        Listener l = new Listener(new VoiceCoreTest.FakeVad(), r, raw, new Endpointer(cfg, 512, 16000), WakeWord.defaults(), new VoiceDiagnostics(), new Listener.Sink() {
            @Override public void onTurn(String t, VoiceDiagnostics.Turn d) { turns.add(t); }
        }, () -> 1000L + fed, cfg);
        l.setIdleMode(Listener.Mode.WAKE);
        return l;
    }
    private void feed(Listener l, double s, double amp) {
        for (int left = (int) (s * 100); left > 0; left--) { float[] x = amp == 0 ? new float[160] : IncrementalAsrTest.tone(160, amp); fed += 10; l.feed(x, 0, 160); }
    }
    private void onlyTheOwner() {
        assertEquals(List.of("que horas são"), turns);
        assertTrue(loudest.stream().allMatch(m -> m < 0.6), "som da sala foi reconhecido: " + loudest);
    }

    @Test void aTapInTheMiddleOfTheTalkOfOthersStartsFromNothing() {
        for (boolean session : new boolean[] {false, true}) {
            turns.clear(); loudest.clear();
            Listener l = listener();
            feed(l, 0.5, 0); feed(l, 0.6, ROOM);
            if (session) l.startSession(); else l.pushToTalk();
            feed(l, 0.8, OWNER); feed(l, 1.6, 0);
            onlyTheOwner();
        }
    }

    @Test void theSoundKeptFromJustBeforeTheTapIsNotUsed() {
        Listener l = listener();
        feed(l, 0.5, 0); feed(l, 0.06, ROOM);      // too short to be a turn, still in the memory of the last instants
        l.pushToTalk();
        feed(l, 0.8, OWNER); feed(l, 1.6, 0);
        onlyTheOwner();
    }

    @Test void whatWasBeingRecognizedAtTheTapIsNotTheRequest() {
        Listener l = listener();
        meanwhile = () -> { meanwhile = () -> {}; l.pushToTalk(); };
        feed(l, 0.5, 0); feed(l, 0.9, ROOM); feed(l, 1.6, 0);
        assertEquals(List.of(), turns);
        feed(l, 0.8, OWNER); feed(l, 1.6, 0);
        assertEquals(List.of("que horas são"), turns);
    }
}
