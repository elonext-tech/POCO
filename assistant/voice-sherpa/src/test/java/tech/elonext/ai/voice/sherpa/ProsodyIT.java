package tech.elonext.ai.voice.sherpa;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.voice.Intonation;
import tech.elonext.ai.voice.SpeechEngines;

/**
 * Capability 63, intonation: the planner keeps "?" and "." (voice/ExpressiveSpeech), and the voice turns them into
 * melody through espeak's phonemes. Measured on the real Cadu voice (Piper): the pitch (F0, autocorrelation) at the end
 * of a question must rise relative to its middle more than in the same words said as a statement.
 * Criterion, fixed before the first run: the question's end/middle F0 ratio is above the statement's in at least 7 of
 * the 8 pairs. First run (voice alone): 3/8, so the app now shapes questions with voice/Intonation, which is what this
 * test measures (the voice alone is still reported); intelligibility of the shaped questions is checked with Parakeet.
 */
class ProsodyIT {
    static final String[] PAIRS = {
        "Você vem amanhã", "O mercado abre cedo", "Ela gostou do presente", "A reunião foi cancelada",
        "Você já tomou o remédio", "O ônibus passa aqui", "Eles chegaram bem", "Está chovendo lá fora"};

    @Test void questionsRiseAtTheEnd() {
        String m = System.getProperty("elx.voice", "");
        Assumptions.assumeTrue(!m.isEmpty() && !System.getProperty("sherpa_onnx.native.path", "").isEmpty(), "modelos de voz ausentes");
        File models = new File(m);
        int raw = 0, rises = 0, rawErr = 0, shapedErr = 0, words = 0;
        StringBuilder rep = new StringBuilder("| frase | afirmação | pergunta (voz) | pergunta (app) | ASR da pergunta (app) |\n|---|---|---|---|---|\n");
        try (SpeechEngines.Synthesizer cadu = SherpaVoice.piper(new File(models, "piper-pt-br-cadu-medium.d"), new File(models, "espeak-ng-data-pt.d"), 2);
             SpeechEngines.Recognizer asr = SherpaVoice.parakeet(new File(models, "parakeet-tdt-0.6b-v3-int8.d"), 2)) {
            int r = cadu.sampleRate();
            for (String s : PAIRS) {
                double st = endOverMiddle(cadu.synthesize(s + ".", 0, 1f), r);
                float[] q = cadu.synthesize(s + "?", 0, 1f);
                float[] shaped = Intonation.questionRise(q, r);
                double qv = endOverMiddle(q, r), qa = endOverMiddle(shaped, r);
                if (qv > st) raw++;
                if (qa > st) rises++;
                String heard = asr.transcribe(resample(shaped, r, 16000), 16000);
                rawErr += errors(s, asr.transcribe(resample(q, r, 16000), 16000));
                shapedErr += errors(s, heard);
                words += s.split(" ").length;
                rep.append(String.format(Locale.ROOT, "| %s | %.3f | %.3f | %.3f | %s |%n", s, st, qv, qa, heard));
            }
        }
        System.out.println("Entonação (Cadu, host): pergunta sobe mais no fim em " + rises + "/" + PAIRS.length + " com voice/Intonation (voz sozinha: "
            + raw + "/" + PAIRS.length + "); palavras erradas pelo ASR: " + shapedErr + "/" + words + " (sem a subida: " + rawErr + ")\n" + rep);
        assertTrue(rises >= 7, rep.toString());
        assertTrue(shapedErr <= rawErr + 1, "a subida não pode piorar o entendimento: " + rep);
    }

    static int errors(String expected, String heard) {
        java.util.Set<String> got = new java.util.HashSet<>(Arrays.asList(norm(heard).split(" ")));
        int e = 0;
        for (String w : norm(expected).split(" ")) if (!got.contains(w)) e++;
        return e;
    }

    static String norm(String s) {
        return java.text.Normalizer.normalize(s.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").replaceAll("[^a-z0-9 ]", " ").replaceAll(" +", " ").trim();
    }

    static float[] resample(float[] in, int from, int to) {
        if (from == to) return in;
        float[] out = new float[(int) ((long) in.length * to / from)];
        for (int i = 0; i < out.length; i++) {
            double p = (double) i * from / to; int k = (int) p; double f = p - k;
            out[i] = (float) (in[Math.min(k, in.length - 1)] * (1 - f) + in[Math.min(k + 1, in.length - 1)] * f);
        }
        return out;
    }

    /** Median F0 of the last quarter of voiced frames over the median of the middle half. */
    static double endOverMiddle(float[] pcm, int rate) {
        List<Double> f0 = new ArrayList<>();
        int win = rate * 40 / 1000, hop = rate / 100, minLag = rate / 400, maxLag = rate / 70;
        double peak = 0;
        for (float v : pcm) peak = Math.max(peak, Math.abs(v));
        for (int start = 0; start + win + maxLag < pcm.length; start += hop) {
            double energy = 0;
            for (int i = 0; i < win; i++) energy += pcm[start + i] * pcm[start + i];
            if (Math.sqrt(energy / win) < 0.05 * peak) continue;
            int best = -1; double bestR = 0;
            for (int lag = minLag; lag <= maxLag; lag++) {
                double num = 0, a = 0, b = 0;
                for (int i = 0; i < win; i++) {
                    double x = pcm[start + i], y = pcm[start + i + lag];
                    num += x * y; a += x * x; b += y * y;
                }
                double r = num / Math.sqrt(a * b + 1e-12);
                if (r > bestR) { bestR = r; best = lag; }
            }
            if (best > 0 && bestR > 0.6) f0.add((double) rate / best);
        }
        int n = f0.size();
        if (n < 8) return 1;
        return median(f0.subList(n * 3 / 4, n)) / median(f0.subList(n / 4, n * 3 / 4));
    }

    static double median(List<Double> v) {
        double[] a = new double[v.size()];
        for (int i = 0; i < a.length; i++) a[i] = v.get(i);
        Arrays.sort(a);
        return a[a.length / 2];
    }
}
