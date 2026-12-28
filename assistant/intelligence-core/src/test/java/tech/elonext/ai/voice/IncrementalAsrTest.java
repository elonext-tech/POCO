package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T36, objetivo 33: resultados parciais incrementais. Um reconhecedor falso "ouve" palavras codificadas pela amplitude
 * de cada trecho de tom, então o texto depende só do áudio entregue; assim dá para medir quanto áudio cada parcial
 * reconhece e conferir que o texto estável nunca muda.
 */
class IncrementalAsrTest {
    static final String[] WORDS = {"liga", "a", "lanterna", "e", "depois", "abre", "o", "spotify"};
    static double amp(int i) { return 0.05 + 0.03 * i; }

    /** Splits the audio into tone bursts and names each by its amplitude; an unfinished burst is still a word. */
    static final class Words implements SpeechEngines.Recognizer {
        final List<Integer> lengths = new ArrayList<>();
        public String id() { return "palavras"; }
        public String transcribe(float[] pcm, int sr) {
            lengths.add(pcm.length);
            List<String> out = new ArrayList<>();
            int i = 0, minBurst = sr / 20;
            while (i < pcm.length) {
                while (i < pcm.length && Math.abs(pcm[i]) < 0.01) i++;
                int start = i; double sum = 0; int quiet = 0;
                while (i < pcm.length && quiet < sr / 100) { if (Math.abs(pcm[i]) < 0.01) quiet++; else quiet = 0; sum += pcm[i] * (double) pcm[i]; i++; }
                if (i - start < minBurst) continue;
                double rms = Math.sqrt(sum / (i - start)) * Math.sqrt(2);
                int best = 0;
                for (int w = 1; w < WORDS.length; w++) if (Math.abs(amp(w) - rms) < Math.abs(amp(best) - rms)) best = w;
                out.add(WORDS[best]);
            }
            return String.join(" ", out);
        }
        public void close() {}
    }

    static final class Rec implements Listener.Sink {
        final List<String> turns = new ArrayList<>(), stable = new ArrayList<>(), full = new ArrayList<>();
        public void onTurn(String t, VoiceDiagnostics.Turn d) { turns.add(t); }
        public void onPartial(String s, String t) { stable.add(s); full.add((s + " " + t).trim()); }
    }

    static float[] tone(int n, double a) {
        float[] x = new float[n];
        for (int i = 0; i < n; i++) x[i] = (float) (a * Math.sin(2 * Math.PI * 220 * i / 16000.0));
        return x;
    }

    /** Words of 0.45 s with 0.3 s pauses (inside the turn: the endpointer waits ≥ 420 ms), then 2 s of silence. */
    static void speak(Listener l, double pauseS) {
        for (int w = 0; w < WORDS.length; w++) {
            float[] t = tone((int) (0.45 * 16000), amp(w));
            l.feed(t, 0, t.length);
            float[] p = new float[(int) (pauseS * 16000)];
            l.feed(p, 0, p.length);
        }
        float[] end = new float[32000];
        l.feed(end, 0, end.length);
    }

    static Listener listener(Words asr, Rec rec, int partialMs) {
        Endpointer.Config cfg = new Endpointer.Config();
        cfg.baseSilenceMs = 900; cfg.minSilenceMs = 900;   // pausas de 0,3 s ficam dentro do turno
        FrontEnd fe = new FrontEnd(0);
        fe.setEnabled(false);   // sem ganho automático: a amplitude de cada palavra chega intacta ao reconhecedor falso
        Listener l = new Listener(new VoiceCoreTest.FakeVad(), asr, fe, new Endpointer(cfg, 512, 16000),
            WakeWord.defaults(), new VoiceDiagnostics(), rec, () -> 0L, cfg);
        l.setPartialEveryMs(partialMs);
        l.startSession();
        return l;
    }

    @Test void partialsRecognizeOnlyTheTailAndTheStableTextNeverChanges() {
        Words asr = new Words(); Rec rec = new Rec();
        Listener l = listener(asr, rec, 300);
        speak(l, 0.3);
        assertEquals(Collections.singletonList(String.join(" ", WORDS)), rec.turns, "o texto final vem do segmento inteiro");
        assertTrue(rec.full.size() >= 8, "parciais: " + rec.full);
        for (int i = 1; i < rec.stable.size(); i++)
            assertTrue(rec.stable.get(i).startsWith(rec.stable.get(i - 1)), "estável mudou: " + rec.stable.get(i - 1) + " → " + rec.stable.get(i));
        String lastFull = rec.full.get(rec.full.size() - 1);
        assertTrue(String.join(" ", WORDS).startsWith(lastFull) && lastFull.split(" ").length >= 6, lastFull);
        int turnSamples = asr.lengths.get(asr.lengths.size() - 1);
        assertTrue(l.maxPartialSamples() < turnSamples / 2,
            "maior trecho de parcial " + l.maxPartialSamples() + " amostras, turno " + turnSamples);
        // Estimativa por fórmula do método anterior (não rodado): cada parcial reconhecia o turno inteiro até ali.
        long before = 0; for (int k = 1; k <= rec.full.size(); k++) before += (long) k * 300 * 16;
        System.out.printf(Locale.ROOT, "parciais=%d maior_trecho_s=%.2f turno_s=%.2f soma_parciais_s=%.1f antes_s=%.1f%n", rec.full.size(),
            l.maxPartialSamples() / 16000.0, turnSamples / 16000.0, l.partialDecodedSamples() / 16000.0, before / 16000.0);
        assertTrue(l.partialDecodedSamples() * 2 < before, "parciais " + l.partialDecodedSamples() + " amostras, antes ~" + before);
    }

    @Test void withoutPausesTheTailGrowsButTheResultIsTheSame() {
        Words asr = new Words(); Rec rec = new Rec();
        Listener l = listener(asr, rec, 300);
        speak(l, 0.02);
        assertEquals(1, rec.turns.size());
        assertEquals(String.join(" ", WORDS), rec.turns.get(0));
    }

    @Test void partialsOffCostNothingExtra() {
        Words asr = new Words(); Rec rec = new Rec();
        Listener l = listener(asr, rec, 0);
        l.setAhead(false);
        speak(l, 0.3);
        assertEquals(1, asr.lengths.size(), "só o reconhecimento final");
        assertEquals(0, l.partialDecodedSamples());
        assertTrue(rec.full.isEmpty());
    }

    @Test void agreementKeepsTheLastSharedWordTentative() {
        assertEquals("", Listener.agreedPrefix(null, "liga a"));
        assertEquals("liga", Listener.agreedPrefix("liga a", "liga a"));
        assertEquals("liga a", Listener.agreedPrefix("liga a lan", "liga a lanterna"));
        assertEquals("liga", Listener.agreedPrefix("Liga o", "liga a lanterna"));
        assertEquals("Abre ó spotify", Listener.agreedPrefix("abre o spotify", "Abre ó spotify e"), "acentos e maiúsculas não separam");
    }
}
