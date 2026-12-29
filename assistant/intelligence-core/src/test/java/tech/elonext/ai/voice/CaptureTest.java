package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** What arrives from the microphone of any phone: how it opens, how it is converted and what went wrong with it. */
class CaptureTest {
    private static float[] tone(double hz, int rate, double seconds, double amp) {
        float[] x = new float[(int) (rate * seconds)];
        for (int i = 0; i < x.length; i++) x[i] = (float) (amp * Math.sin(2 * Math.PI * hz * i / rate));
        return x;
    }

    /** Fed in blocks of 100 ms, as the capture thread does. */
    private static float[] convert(float[] x, int rate) {
        Resampler r = new Resampler(rate, 16000);
        float[] out = new float[0], block = new float[rate / 10];
        for (int i = 0; i < x.length; i += block.length) {
            int n = Math.min(block.length, x.length - i);
            System.arraycopy(x, i, block, 0, n);
            float[] y = r.process(block, n);
            int at = out.length;
            out = java.util.Arrays.copyOf(out, at + y.length);
            System.arraycopy(y, 0, out, at, y.length);
        }
        return out;
    }

    @Test void otherRatesArriveAsSixteenThousand() {
        for (int rate : new int[] {48000, 44100}) {
            float[] y = convert(tone(1000, rate, 2, 0.5), rate);
            assertEquals(32000, y.length, 60, "duração em " + rate);
            float[] mid = java.util.Arrays.copyOfRange(y, 4000, 28000);
            assertEquals(20 * Math.log10(0.5 / Math.sqrt(2)), Levels.rmsDb(mid), 0.1, "nível em " + rate);
            double err = 0;     // a clean sine satisfies x[n+1] + x[n-1] = 2 cos(w) x[n]: block edges would break it
            double k = 2 * Math.cos(2 * Math.PI * 1000 / 16000);
            for (int i = 1; i + 1 < mid.length; i++) err = Math.max(err, Math.abs(mid[i + 1] + mid[i - 1] - k * mid[i]));
            assertTrue(err < 0.002, "emenda audível em " + rate + ": " + err);
            assertTrue(Levels.rmsDb(java.util.Arrays.copyOfRange(convert(tone(11000, rate, 1, 0.5), rate), 2000, 14000)) < -60, "agudo dobrado sobre a voz em " + rate);
        }
    }

    @Test void thereIsAlwaysAnotherWayToOpen() {
        for (boolean echo : new boolean[] {false, true}) {
            List<CapturePlan.Attempt> a = CapturePlan.attempts(echo);
            assertEquals(echo ? CapturePlan.Source.CALL : CapturePlan.Source.RECOGNITION, a.get(0).source);
            assertEquals(16000, a.get(0).rate);
            CapturePlan.Attempt last = a.get(a.size() - 1);
            assertEquals("PLAIN@44100", last.toString(), "o único par garantido pelo Android fica por último");
        }
    }

    @Test void eachMicrophoneKeepsItsOwnGain() {
        assertEquals("voice_gain", CapturePlan.gainKey(false, "celular"));      // what 0.16 saved is still read
        assertEquals("voice_gain_call", CapturePlan.gainKey(true, ""));
        assertEquals("voice_gain_fone com fio", CapturePlan.gainKey(false, "fone com fio"));
    }

    @Test void theReasonIsTheOneOfTheMicrophone() {
        VoiceDiagnostics.Turn t = new VoiceDiagnostics.Turn();
        assertEquals(CaptureQuality.GOOD, CaptureQuality.of(t));
        t.speechDb = -30; t.noiseDb = -60;
        assertEquals(CaptureQuality.GOOD, CaptureQuality.of(t));
        t.noiseDb = -33;
        assertEquals(CaptureQuality.NOISY, CaptureQuality.of(t));
        t.speechDb = -58; t.noiseDb = -80;
        assertEquals(CaptureQuality.QUIET, CaptureQuality.of(t));
        t.cutStart = true;
        assertEquals(CaptureQuality.CUT_START, CaptureQuality.of(t));
        t.clippedShare = 0.02;
        assertEquals(CaptureQuality.CLIPPED, CaptureQuality.of(t));
        t.muted = true;
        assertEquals(CaptureQuality.MUTED, CaptureQuality.of(t));
    }

    private final List<VoiceDiagnostics.Turn> turns = new ArrayList<>(), ignored = new ArrayList<>();
    private String says = "que horas são";

    private Listener listener() {
        SpeechEngines.Vad vad = new SpeechEngines.Vad() {
            @Override public int frameSize() { return 512; }
            @Override public float speechProbability(float[] f) { return Levels.rmsDb(f) > -40 ? 1 : 0; }
            @Override public void reset() { }
            @Override public void close() { }
        };
        SpeechEngines.Recognizer asr = new SpeechEngines.Recognizer() {
            @Override public String id() { return "teste"; }
            @Override public String transcribe(float[] p, int r) { return says; }
            @Override public void close() { }
        };
        Endpointer.Config cfg = new Endpointer.Config();
        return new Listener(vad, asr, new FrontEnd(0), new Endpointer(cfg, 512, 16000), WakeWord.fromList(null), new VoiceDiagnostics(), new Listener.Sink() {
            @Override public void onTurn(String t, VoiceDiagnostics.Turn d) { turns.add(d); }
            @Override public void onIgnored(VoiceDiagnostics.Turn d) { ignored.add(d); }
        }, () -> 0L, cfg);
    }

    private static void feed(Listener l, float[] x) { l.feed(x, 0, x.length); }

    @Test void loudButCleanIsNotCalledClipped() {
        Listener l = listener();
        l.setCapture("microfone do celular");
        l.pushToTalk();
        feed(l, new float[16000]);
        feed(l, tone(300, 16000, 1, 0.95));     // our own limiter touches full scale here; the microphone did not
        feed(l, new float[16000]);
        assertEquals(1, turns.size());
        assertEquals(0, turns.get(0).clipped);
        assertEquals(CaptureQuality.GOOD, CaptureQuality.of(turns.get(0)));
        assertEquals("microfone do celular", turns.get(0).capture);
        assertFalse(turns.get(0).cutStart);

        float[] hot = tone(300, 16000, 1, 3);
        for (int i = 0; i < hot.length; i++) hot[i] = Math.max(-1, Math.min(1, hot[i]));
        l.pushToTalk();
        feed(l, hot);
        feed(l, new float[16000]);
        assertEquals(CaptureQuality.CLIPPED, CaptureQuality.of(turns.get(1)));
        assertTrue(turns.get(1).clippedShare > 0.5);
    }

    @Test void talkingBeforeTheMicrophoneOpensIsNoticed() {
        Listener l = listener();
        l.pushToTalk();
        feed(l, tone(300, 16000, 1, 0.3));
        feed(l, new float[16000]);
        assertTrue(turns.get(0).cutStart);
    }

    @Test void emptyTextOverABadSoundBlamesTheSound() {
        Listener l = listener();
        says = "";
        l.pushToTalk();
        feed(l, new float[16000]);
        float[] hot = tone(300, 16000, 1, 3);
        for (int i = 0; i < hot.length; i++) hot[i] = Math.max(-1, Math.min(1, hot[i]));
        feed(l, hot);
        feed(l, new float[16000]);
        assertEquals(VoiceDiagnostics.Stage.CAPTURE, ignored.get(0).failedAt);
        assertEquals("som estourado", ignored.get(0).reason);
    }

    @Test void aSilencedMicrophoneSaysSo() {
        Listener l = listener();
        l.setMuted(true);
        l.pushToTalk();
        feed(l, new float[16000]);
        l.endTurn();
        feed(l, new float[1600]);
        assertEquals(VoiceDiagnostics.Stage.CAPTURE, ignored.get(0).failedAt);
        assertEquals("microfone mudo", ignored.get(0).reason);
        assertEquals(CaptureQuality.MUTED, CaptureQuality.of(ignored.get(0)));
    }

    @Test void anotherMicrophoneStartsFromItsOwnGain() {
        FrontEnd f = new FrontEnd(0);
        for (int i = 0; i < 200; i++) f.process(tone(300, 16000, 0.032, 0.005), true);
        assertTrue(f.gainDb() > 5);
        f.restart(3);
        assertEquals(3, f.gainDb());
        assertTrue(Double.isNaN(f.speechDb()));
    }

    @Test void soundThatWasDroppedIsTheReasonGiven() {
        Listener l = listener();
        l.pushToTalk();
        feed(l, new float[16000]);
        feed(l, tone(300, 16000, 1, 0.3));
        l.dropped(8000);
        feed(l, new float[16000]);
        assertEquals(500, turns.get(0).lostMs);
        assertEquals(CaptureQuality.LOST, CaptureQuality.of(turns.get(0)));
        l.pushToTalk();
        feed(l, tone(300, 16000, 1, 0.3));
        feed(l, new float[16000]);
        assertEquals(0, turns.get(1).lostMs, "o próximo pedido não herda a perda");
    }

    /** Android ends the app at will: what failed before that must still be there to be explained. */
    @Test void theRecordOfTheTurnsSurvivesTheProcess() {
        VoiceDiagnostics before = new VoiceDiagnostics();
        VoiceDiagnostics.Turn a = new VoiceDiagnostics.Turn();
        a.at = 7; a.text = "abre o zap"; a.speechDb = -31.5; a.noiseDb = -60; a.lostMs = 500; a.recognizeMs = 640; a.muted = true; a.clippedShare = 0.02; a.capture = "celular";
        a.failedAt = VoiceDiagnostics.Stage.EXECUTION; a.reason = "o aplicativo não abriu"; a.intent = "app.open"; a.result = "ERROR";
        VoiceDiagnostics.Turn other = new VoiceDiagnostics.Turn();
        other.at = 8; other.text = "conversa de outra pessoa"; other.failedAt = VoiceDiagnostics.Stage.WAKE; other.reason = "sem palavra de ativação";
        before.add(a); before.add(other);
        String kept = before.kept();
        assertFalse(kept.contains("conversa de outra pessoa"), "o que não era para o assistente não é guardado");
        VoiceDiagnostics after = new VoiceDiagnostics();
        after.restore(kept);
        assertEquals(2, after.recent().size());
        VoiceDiagnostics.Turn b = after.recent().get(0);
        assertEquals(a.toMap(), b.toMap());
        assertEquals(VoiceDiagnostics.Stage.WAKE, after.last().failedAt);
        assertEquals("", after.last().text);
        after.restore("{quebrado");
        after.restore(null);
        assertEquals(2, after.recent().size(), "registro ilegível não derruba nada");
    }

    @Test void anOrderCutByTheEndOfTheProcessIsSaidSo() {
        VoiceDiagnostics before = new VoiceDiagnostics();
        VoiceDiagnostics.Turn asked = new VoiceDiagnostics.Turn(), done = new VoiceDiagnostics.Turn();
        done.text = "que horas são"; done.result = "DETERMINISTIC"; asked.text = "abre o zap";
        before.add(done); before.add(asked);
        VoiceDiagnostics after = new VoiceDiagnostics();
        after.restore(before.kept());
        assertEquals(VoiceDiagnostics.Stage.OK, after.recent().get(0).failedAt);
        assertEquals(VoiceDiagnostics.Stage.EXECUTION, after.last().failedAt);
        assertEquals("o aplicativo foi encerrado antes de responder", after.last().reason);
    }
}
