package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 0.7.0, etapa 51: one continuous take enrolls the voice, and a bad take says exactly why.
 *
 * <p>The signals are synthetic (harmonic "voices" with a syllable rhythm and no pauses) and the embedder is a
 * spectrum of harmonic bands, not CAM++. These tests prove the pipeline and its decisions; they do not measure real
 * false acceptance or rejection, which needs real recordings (SpeakerIT with FLEURS, and the owner on the POCO).
 */
class VoiceEnrollmentTest {
    static final int R = VoiceEnrollment.RATE;
    final Random rnd = new Random(7);

    /** Quiet lead-in, then continuous "speech" at f0 for the given seconds (no pauses at all). */
    float[] take(double f0, double seconds, double speechDb, double noiseDb) {
        int lead = R * VoiceEnrollment.LEAD_MS / 1000, n = lead + (int) (R * seconds);
        float[] x = new float[n];
        double noise = Levels.dbToGain(noiseDb), amp = Levels.dbToGain(speechDb) * 1.2;
        for (int i = 0; i < n; i++) {
            double v = rnd.nextGaussian() * noise;
            if (i >= lead) {
                double t = (double) (i - lead) / R, syllable = 0.65 + 0.35 * Math.sin(2 * Math.PI * 4 * t);
                double s = 0;
                for (int h = 1; h <= 12; h++) s += Math.sin(2 * Math.PI * f0 * h * t) / h;
                v += amp * syllable * s / 2.2;
            }
            x[i] = (float) Math.max(-1, Math.min(1, v));
        }
        return x;
    }

    /** Pitch fingerprint: autocorrelation pitch, spread over 40 bins of 80–400 Hz. A stand-in for CAM++, not a model. */
    static final SpeechEngines.SpeakerEmbedder BANDS = new SpeechEngines.SpeakerEmbedder() {
        @Override public float[] embed(float[] pcm, int rate) {
            int n = Math.min(pcm.length, rate), lo = rate / 400, hi = rate / 80;
            double[] r = new double[hi + 1]; double bestC = -1;
            for (int lag = lo; lag <= hi; lag++) {
                double c = 0, e1 = 0, e2 = 0;
                for (int i = 0; i + lag < n; i++) { c += pcm[i] * pcm[i + lag]; e1 += pcm[i] * pcm[i]; e2 += pcm[i + lag] * pcm[i + lag]; }
                r[lag] = c / Math.sqrt(e1 * e2 + 1e-12);
                bestC = Math.max(bestC, r[lag]);
            }
            int best = hi;   // shortest lag near the maximum: avoids octave errors (pitch period doubled)
            for (int lag = lo + 1; lag < hi; lag++) if (r[lag] >= 0.9 * bestC && r[lag] >= r[lag - 1] && r[lag] >= r[lag + 1]) { best = lag; break; }
            double f0 = (double) rate / best;
            float[] e = new float[40];
            for (int b = 0; b < e.length; b++) { double f = 80 + 8 * b; e[b] = (float) Math.exp(-(f - f0) * (f - f0) / (2 * 12 * 12)); }
            return e;
        }
        @Override public void close() {}
    };

    @Test void rootCauseContinuousSpeechWasRefusedByTheOldPhraseCheck() {
        float[] phrase = Arrays.copyOfRange(take(120, 4, -24, -65), R * VoiceEnrollment.LEAD_MS / 1000, R * VoiceEnrollment.LEAD_MS / 1000 + 4 * R);
        float[] old = Levels.voiced(phrase, 512, 10);   // what each of the four phrases kept before 0.7.0
        assertTrue(old.length < R * 1.5, "fala sem pausa: o critério antigo guardava " + old.length / (double) R + " s e recusava a frase");
        VoiceEnrollment.Quality q = VoiceEnrollment.check(take(120, 8, -24, -65));
        assertTrue(q.ok, q.toString());
        assertTrue(q.voicedMs >= 7000, q.toString());
    }

    @Test void oneTakeEnrollsAndRecognizesAfterRestart() {
        VoiceEnrollment.Result r = VoiceEnrollment.enroll(take(120, 8, -24, -65), BANDS, 0.5, "bands");
        assertTrue(r.ok(), r.problem);
        assertTrue(r.enrollment.gate.enrollmentSamples() >= 3, "várias janelas de uma só gravação");
        SpeakerGate again = SpeakerGate.fromJson(r.enrollment.gate.toJson());   // what is stored survives a restart
        List<Double> owner = new ArrayList<>(), others = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            owner.add(again.score(BANDS.embed(VoiceEnrollment.prepare(take(120 + rnd.nextInt(6) - 3, 3, -22 - rnd.nextInt(10), -60)), R)));
            others.add(again.score(BANDS.embed(VoiceEnrollment.prepare(take(190 + 10 * i, 3, -24, -60)), R)));
        }
        double[] rates = SpeakerGate.errorRates(owner, others, again.threshold());
        assertEquals(0.0, rates[0], "falsas rejeições no sintético: " + owner);
        assertEquals(0.0, rates[1], "falsas aceitações no sintético: " + others);
    }

    @Test void badTakesSayExactlyWhy() {
        assertTrue(VoiceEnrollment.check(take(120, 8, -24, -30)).problem.contains("ruído alto"));
        assertTrue(VoiceEnrollment.check(take(120, 2, -24, -65)).problem.contains("Ouvi só"));
        assertTrue(VoiceEnrollment.check(take(120, 8, 3, -65)).problem.contains("saturou"));
        assertTrue(VoiceEnrollment.check(take(120, 8, -50, -80)).problem.contains("baixa"));
        assertTrue(VoiceEnrollment.check(new float[R / 2]).problem.contains("curta"));
    }

    @Test void twoVoicesInOneTakeAreRefused() {
        float[] a = take(120, 5, -24, -65), b = take(240, 5, -24, -65);
        int lead = R * VoiceEnrollment.LEAD_MS / 1000;
        float[] mixed = Arrays.copyOf(a, a.length + b.length - lead);
        System.arraycopy(b, lead, mixed, a.length, b.length - lead);
        VoiceEnrollment.Result r = VoiceEnrollment.enroll(mixed, BANDS, 0.5, "bands");
        assertFalse(r.ok(), "duas vozes não viram um perfil");
        assertTrue(r.problem.contains("mesma voz"), r.problem);
    }

    @Test void onlyConfidentOwnerSamplesImproveTheProfile() {
        SpeakerGate g = VoiceEnrollment.enroll(take(120, 8, -24, -65), BANDS, 0.5, "bands").enrollment.gate;
        int before = g.enrollmentSamples();
        assertFalse(g.adapt(BANDS.embed(VoiceEnrollment.prepare(take(230, 3, -24, -60)), R)), "voz desconhecida não altera o perfil");
        assertEquals(before, g.enrollmentSamples());
        assertTrue(g.adapt(BANDS.embed(VoiceEnrollment.prepare(take(121, 3, -24, -60)), R)));
        for (int i = 0; i < 40; i++) g.adapt(BANDS.embed(VoiceEnrollment.prepare(take(120, 3, -24, -60)), R));
        assertEquals(SpeakerGate.MAX_ADAPT, g.adaptedSamples(), "limite de amostras acrescentadas");
        assertEquals(SpeakerGate.MAX_ADAPT, SpeakerGate.fromJson(g.toJson()).adaptedSamples());
    }
}
