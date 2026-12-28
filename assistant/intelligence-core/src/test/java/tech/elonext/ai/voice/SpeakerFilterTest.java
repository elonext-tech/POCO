package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.voice.VoiceCoreTest.FakeVad;
import tech.elonext.ai.voice.VoiceCoreTest.Rec;
import tech.elonext.ai.voice.VoiceCoreTest.Script;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SpeakerFilterTest {

    /** Embedding chosen by the tone's amplitude: loud = owner direction, quiet = another voice. */
    static final class ByLevel implements SpeechEngines.SpeakerEmbedder {
        int calls;
        public float[] embed(float[] pcm, int sr) {
            calls++;
            return Levels.rmsDb(pcm) > -20 ? new float[]{1, 0.05f, 0} : new float[]{0.1f, 1, 0};
        }
        public void close() {}
    }

    static SpeakerGate owner() {
        SpeakerGate g = new SpeakerGate(0.6);
        g.enroll(new float[]{1, 0.1f, 0}); g.enroll(new float[]{0.95f, 0, 0.1f}); g.enroll(new float[]{1, 0.05f, 0.05f});
        return g;
    }

    static Listener listener(Script asr, Rec rec, long[] clock) {
        Endpointer.Config cfg = new Endpointer.Config();
        return new Listener(new FakeVad(), asr, new FrontEnd(0), new Endpointer(cfg, 512, 16000), WakeWord.defaults(),
                new VoiceDiagnostics(), rec, () -> clock[0], cfg);
    }

    static void say(Listener l, long[] clock, double seconds, double amp) {
        float[] s = VoiceCoreTest.tone((int) (seconds * 16000), amp, 9);
        float[] gap = new float[16000 * 2];
        l.feed(s, 0, s.length); l.feed(gap, 0, gap.length);
        clock[0] += (long) ((seconds + 2) * 1000);
    }

    @Test
    void anotherVoiceInAHandsFreeSessionIsIgnoredWithoutBeingTranscribed() {
        Script asr = new Script("apaga a luz");
        Rec rec = new Rec(); long[] clock = {0};
        Listener l = listener(asr, rec, clock);
        l.frontEnd().setEnabled(false);
        ByLevel emb = new ByLevel();
        l.setSpeakerCheck(emb, owner(), 1000);
        l.startSession();
        say(l, clock, 1.5, 0.02);                  // outra voz (embedding distante): ignorada
        assertTrue(rec.turns.isEmpty());
        VoiceDiagnostics.Turn d = rec.ignored.get(0);
        assertEquals(VoiceDiagnostics.Stage.SPEAKER, d.failedAt);
        assertTrue(d.speakerScore < 0.6, "escore " + d.speakerScore);
        assertTrue(asr.lengths.isEmpty(), "outra voz não deve ser transcrita");
        say(l, clock, 1.5, 0.3);                   // o dono: passa
        assertEquals(Collections.singletonList("apaga a luz"), rec.turns);
        assertEquals(2, emb.calls);
    }

    @Test
    void pushToTalkAndShortTurnsAreNeverFilteredAndTheScoreIsOnlyRecorded() {
        Script asr = new Script("abre a agenda", "sim");
        Rec rec = new Rec(); long[] clock = {0};
        Listener l = listener(asr, rec, clock);
        l.frontEnd().setEnabled(false);
        l.setSpeakerCheck(new ByLevel(), owner(), 1000);
        l.setIdleMode(Listener.Mode.PAUSED);
        l.pushToTalk();
        say(l, clock, 1.5, 0.02);                  // botão pressionado: o dono pediu, só registra o escore
        assertEquals(Collections.singletonList("abre a agenda"), rec.turns);
        l.startSession();
        say(l, clock, 0.5, 0.02);                  // curto demais para o escore valer: não filtra
        assertEquals(Arrays.asList("abre a agenda", "sim"), rec.turns);
    }

    @Test
    void withoutEnrollmentNothingIsFiltered() {
        Script asr = new Script("oi");
        Rec rec = new Rec(); long[] clock = {0};
        Listener l = listener(asr, rec, clock);
        l.frontEnd().setEnabled(false);
        ByLevel emb = new ByLevel();
        l.setSpeakerCheck(emb, new SpeakerGate(0.6), 1000);
        l.startSession();
        say(l, clock, 1.5, 0.02);
        assertEquals(Collections.singletonList("oi"), rec.turns);
        assertEquals(0, emb.calls);
    }

    @Test
    void enrollmentKeepsTheModelIdRoundTripsAndReportsWeakSamples() {
        List<float[]> samples = Arrays.asList(new float[]{1, 0.1f, 0}, new float[]{0.95f, 0, 0.1f},
                new float[]{1, 0.05f, 0.05f}, new float[]{0, 1, 0});
        SpeakerGate.Enrollment e = SpeakerGate.enroll(samples, 0.6, "campplus-sv-en-16k");
        assertEquals(4, e.gate.enrollmentSamples());
        assertEquals(Collections.singletonList(3), e.weak);           // a quarta amostra não se parece com as outras
        assertTrue(e.minSelfScore < 0.6);
        SpeakerGate back = SpeakerGate.fromJson(e.gate.toJson());
        assertEquals("campplus-sv-en-16k", back.model());
        assertEquals(4, back.enrollmentSamples());
        assertEquals(0.6, back.threshold(), 1e-9);
        assertEquals(e.gate.score(new float[]{1, 0, 0}), back.score(new float[]{1, 0, 0}), 1e-6);
        assertThrows(IllegalArgumentException.class, () -> SpeakerGate.fromJson("{\"model\":\"x\"}"));
    }

    @Test
    void voicedKeepsSpeechFramesAboveTheRoomFloorAndDropsThePauses() {
        float[] quiet = new float[16000], loud = VoiceCoreTest.tone(16000, 0.2, 3);
        java.util.Random r = new java.util.Random(1);
        for (int i = 0; i < quiet.length; i++) quiet[i] = (float) (r.nextGaussian() * 0.001);   // ruído da sala, -60 dBFS
        float[] x = new float[48000];
        System.arraycopy(quiet, 0, x, 0, 16000); System.arraycopy(loud, 0, x, 16000, 16000); System.arraycopy(quiet, 0, x, 32000, 16000);
        float[] v = Levels.voiced(x, 512, 10);
        assertTrue(Math.abs(v.length - 16000) <= 1024, "trecho com voz: " + v.length);
        assertEquals(0, Levels.voiced(quiet, 512, 10).length, "só ruído não vira voz");
    }
}
