package tech.elonext.ai.voice.sherpa;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.util.Text;
import tech.elonext.ai.voice.*;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T64 (capacidades 56 e 59) com modelos reais no host x86_64 — não é o aparelho.
 *
 * <p>Supressão de ruído: FLEURS pt_br dev (as mesmas regras de seleção do VoiceIT: frases sem números, ordem
 * pelo nome do arquivo; aqui as posições 20 a 39) com ruído somado a SNR fixa escolhida antes de medir (0, 5 e
 * 10 dB): ruído branco gaussiano e fala de outro locutor do FLEURS (posições 0 a 19, de gênero diferente do
 * locutor-alvo segundo o tsv). WER do Parakeet com e sem o GTCRN antes do reconhecedor, e o tempo do GTCRN por
 * segundo de áudio. Nada é ajustado no conjunto.
 *
 * <p>Reconhecimento incremental: o Listener do produto (Silero real + Parakeet real, parciais a cada
 * VoiceStack.PARTIAL_MS = 700 ms) sobre as mesmas 30 frases limpas: latência da primeira parcial, estabilidade,
 * WER final contra o reconhecimento de uma vez, e soma de áudio reprocessado pelas parciais.
 */
class NoiseStreamingIT {
    static File models, fleurs, out;
    static final List<String[]> NOISE_SRC = new ArrayList<>(), SET = new ArrayList<>();
    static final int SR = 16000, PARTIAL_MS = 700;
    /** Noise test: the first 20 of the 30 phrases (7 conditions × 2 decodes each; fixed before measuring). */
    static final int NOISE_N = 20;

    @BeforeAll
    static void setup() throws IOException {
        String m = System.getProperty("elx.voice", ""), f = System.getProperty("elx.fleurs", "");
        Assumptions.assumeTrue(!m.isEmpty() && !f.isEmpty() && !System.getProperty("sherpa_onnx.native.path", "").isEmpty(),
                "modelos de voz/FLEURS/biblioteca nativa ausentes");
        models = new File(m); fleurs = new File(f);
        out = new File("build/reports/voice"); out.mkdirs();
        Map<String, String[]> byFile = new TreeMap<>();
        for (String line : Files.readAllLines(new File(fleurs, "dev.tsv").toPath(), StandardCharsets.UTF_8)) {
            String[] c = line.split("\t");
            if (c.length < 4 || c[2].matches(".*\\d.*")) continue;
            if (!new File(fleurs, "dev/" + c[1]).isFile()) continue;
            byFile.put(c[1], new String[]{c[1], c[2], c.length > 6 ? c[6] : ""});
        }
        List<String[]> all = new ArrayList<>(byFile.values());
        for (int i = 0; i < all.size() && i < 50; i++) (i < 20 ? NOISE_SRC : SET).add(all.get(i));
    }

    static float[] load(String file) throws IOException {
        try (InputStream in = new FileInputStream(new File(fleurs, "dev/" + file))) {
            Wav.Audio a = Wav.read(in);
            return Wav.resample(a.samples, a.sampleRate, SR);
        }
    }

    static double power(float[] x) { double s = 0; for (float v : x) s += v * (double) v; return s / Math.max(1, x.length); }

    /** Interfering speech: clips of the noise pool from a speaker of the other gender, concatenated from a seeded offset. */
    static float[] speechNoise(String gender, int n, int seed) throws IOException {
        List<String[]> pool = new ArrayList<>();
        for (String[] u : NOISE_SRC) if (!u[2].equals(gender)) pool.add(u);
        if (pool.isEmpty()) pool = NOISE_SRC;
        float[] y = new float[n];
        int at = 0, k = seed;
        while (at < n) {
            float[] c = load(pool.get(k++ % pool.size())[0]);
            int len = Math.min(c.length, n - at);
            System.arraycopy(c, 0, y, at, len);
            at += len;
        }
        return y;
    }

    static float[] mix(float[] x, float[] noise, double snrDb) {
        double g = Math.sqrt(power(x) / (power(noise) * Math.pow(10, snrDb / 10)));
        float[] y = new float[x.length];
        for (int i = 0; i < x.length; i++) y[i] = (float) Math.max(-1, Math.min(1, x[i] + g * noise[i]));
        return y;
    }

    static final class Score { int edits, words; long audioMs, denoiseMs; double wer() { return (double) edits / words; } }

    @Test
    void gtcrnBeforeParakeetOnNoisySpeech() throws IOException {
        File gt = new File(models, "gtcrn-simple.d");
        Assumptions.assumeTrue(gt.isDirectory(), "modelo GTCRN ausente");
        String[] conditions = {"limpo", "branco-10", "branco-5", "branco-0", "fala-10", "fala-5", "fala-0"};
        Map<String, Score> off = new LinkedHashMap<>(), on = new LinkedHashMap<>();
        StringBuilder lines = new StringBuilder();
        try (SpeechEngines.Recognizer asr = SherpaVoice.parakeet(new File(models, "parakeet-tdt-0.6b-v3-int8.d"), 4);
             SpeechEngines.Denoiser den = SherpaVoice.gtcrn(gt, 2)) {
            int idx = 0;
            for (String[] u : SET.subList(0, NOISE_N)) {
                float[] x = load(u[0]);
                for (String c : conditions) {
                    float[] y;
                    if (c.equals("limpo")) y = x;
                    else {
                        double snr = Double.parseDouble(c.substring(c.indexOf('-') + 1));
                        float[] noise;
                        if (c.startsWith("branco")) {
                            Random r = new Random(1000 + idx);
                            noise = new float[x.length];
                            for (int i = 0; i < noise.length; i++) noise[i] = (float) r.nextGaussian();
                        } else noise = speechNoise(u[2], x.length, idx);
                        y = mix(x, noise, snr);
                    }
                    String h0 = asr.transcribe(y, SR);
                    long t0 = System.nanoTime();
                    float[] d = den.denoise(y, SR);
                    long dms = (System.nanoTime() - t0) / 1_000_000;
                    String h1 = asr.transcribe(d, SR);
                    int[] e0 = Wer.edits(u[1], h0), e1 = Wer.edits(u[1], h1);
                    Score s0 = off.computeIfAbsent(c, k -> new Score()), s1 = on.computeIfAbsent(c, k -> new Score());
                    s0.edits += e0[0]; s0.words += e0[1]; s1.edits += e1[0]; s1.words += e1[1];
                    s1.audioMs += x.length * 1000L / SR; s1.denoiseMs += dms;
                    lines.append(u[0]).append('\t').append(c).append('\t').append(e0[0]).append('/').append(e0[1]).append('\t')
                         .append(e1[0]).append('/').append(e1[1]).append('\t').append(h0).append('\t').append(h1).append('\n');
                }
                idx++;
            }
        }
        StringBuilder rep = new StringBuilder("| Condição | WER sem GTCRN | WER com GTCRN | GTCRN s por s de áudio |\n|---|---|---|---|\n");
        for (String c : conditions) {
            Score a = off.get(c), b = on.get(c);
            rep.append(String.format(Locale.ROOT, "| %s | %.1f %% | %.1f %% | %.3f |%n", c, 100 * a.wer(), 100 * b.wer(), b.denoiseMs / (double) b.audioMs));
        }
        System.out.print(rep);
        Files.write(new File(out, "gtcrn-fleurs.md").toPath(), (rep + "\n" + lines).getBytes(StandardCharsets.UTF_8));
        assertEquals(SET.size(), 30);
        assertTrue(off.get("limpo").wer() < 0.12, "Parakeet limpo, mesmo critério do VoiceIT");
    }

    static final class Utt {
        long speechStartMs = -1, firstPartialMs = -1, firstPartialComputeMs, firstTextMs = -1;
        int partials, stableBroken, stableNotInFinal, nTurns;
        long partialComputeMs;
        final List<String> stable = new ArrayList<>(), full = new ArrayList<>();
        final StringBuilder turns = new StringBuilder();
    }

    static boolean prefix(String a, String b) {
        String fa = Text.fold(a).trim(), fb = Text.fold(b).trim();
        return fa.isEmpty() || fb.equals(fa) || fb.startsWith(fa + " ");
    }

    @Test
    void incrementalPartialsWithRealParakeet() throws IOException {
        int n = SET.size();
        long audioMs = 0, decodedSamples = 0, sumFirst = 0, sumFirstText = 0, sumFirstCompute = 0, maxFirstText = 0, partialCompute = 0;
        int partials = 0, broken = 0, notInFinal = 0, withPartial = 0, withText = 0;
        int eFinal = 0, eDirect = 0, eLast = 0, words = 0, finalVsDirect = 0, directWords = 0;
        List<Long> firstText = new ArrayList<>();
        StringBuilder lines = new StringBuilder();
        try (SpeechEngines.Recognizer asr = SherpaVoice.parakeet(new File(models, "parakeet-tdt-0.6b-v3-int8.d"), 4);
             SpeechEngines.Vad vad = SherpaVoice.silero(new File(models, "silero-vad-v5.bin"), 1)) {
            int idx = 0;
            for (String[] u : SET) {
                float[] x = load(u[0]);
                String direct = asr.transcribe(x, SR);
                // Same padding as VoiceIT "pipeline": one second of faint noise on each side.
                Random r = new Random(idx++);
                float[] y = new float[x.length + 2 * SR];
                System.arraycopy(x, 0, y, SR, x.length);
                double nl = Levels.dbToGain(-65), b = 0;
                for (int i = 0; i < y.length; i++) { b = 0.97 * b + 0.03 * r.nextGaussian(); y[i] += (float) (b * nl * 4.1); }
                vad.reset();
                final Utt t = new Utt();
                final long[] clock = {0};
                final long[] callStart = {0};
                Endpointer.Config cfg = new Endpointer.Config();
                FrontEnd fe = new FrontEnd(0);
                Listener l = new Listener(vad, asr, fe, new Endpointer(cfg, 512, SR), WakeWord.defaults(), new VoiceDiagnostics(),
                        new Listener.Sink() {
                            @Override public void onSpeechStart() { if (t.speechStartMs < 0) t.speechStartMs = clock[0]; }
                            @Override public void onPartial(String stable, String tentative) {
                                long compute = (System.nanoTime() - callStart[0]) / 1_000_000;
                                t.partials++;
                                t.partialComputeMs += compute;
                                String full = (stable + " " + tentative).trim();
                                if (t.firstPartialMs < 0) { t.firstPartialMs = clock[0]; t.firstPartialComputeMs = compute; }
                                if (t.firstTextMs < 0 && !full.isEmpty()) t.firstTextMs = clock[0] + compute;
                                if (!t.stable.isEmpty() && !prefix(t.stable.get(t.stable.size() - 1), stable)) t.stableBroken++;
                                t.stable.add(stable); t.full.add(full);
                            }
                            @Override public void onTurn(String text, VoiceDiagnostics.Turn d) {
                                t.turns.append(text).append(' ');
                                // Stable text of this turn that its final text contradicts; the next turn starts empty.
                                for (String st : t.stable) if (!prefix(st, text)) t.stableNotInFinal++;
                                t.stable.clear();
                                t.nTurns++;
                            }
                        }, () -> clock[0], cfg);
                l.setSessionMs(Long.MAX_VALUE / 4);
                l.setPartialEveryMs(PARTIAL_MS);
                l.startSession();
                float[] frame = new float[512];
                for (int i = 0; i < y.length; i += 512) {
                    int k = Math.min(512, y.length - i);
                    System.arraycopy(y, i, frame, 0, k);
                    clock[0] = (i + k) * 1000L / SR;     // audio time at the end of this frame
                    callStart[0] = System.nanoTime();
                    l.feed(frame, 0, k);
                }
                float[] tail = new float[2 * SR];
                Random q = new Random(1);
                for (int i = 0; i < tail.length; i++) tail[i] = (float) (q.nextGaussian() * 1e-4);
                l.feed(tail, 0, tail.length);
                String fin = t.turns.toString().trim();
                turnsTotal += t.nTurns;
                int[] ef = Wer.edits(u[1], fin), ed = Wer.edits(u[1], direct);
                String last = t.full.isEmpty() ? "" : t.full.get(t.full.size() - 1);
                int[] el = Wer.edits(u[1], last), fd = Wer.edits(direct, fin);
                eFinal += ef[0]; eDirect += ed[0]; eLast += el[0]; words += ef[1]; finalVsDirect += fd[0]; directWords += fd[1];
                audioMs += x.length * 1000L / SR;
                partials += t.partials; broken += t.stableBroken; notInFinal += t.stableNotInFinal; partialCompute += t.partialComputeMs;
                if (t.firstPartialMs >= 0) { withPartial++; sumFirst += t.firstPartialMs - t.speechStartMs; sumFirstCompute += t.firstPartialComputeMs; }
                if (t.firstTextMs >= 0) { withText++; long ft = t.firstTextMs - t.speechStartMs; sumFirstText += ft; firstText.add(ft); maxFirstText = Math.max(maxFirstText, ft); }
                decodedSamples = l.partialDecodedSamples();   // cumulative per listener: one listener per utterance
                lines.append(u[0]).append('\t').append(t.partials).append('\t').append(decodedSamples).append('\t')
                     .append(ef[0]).append('/').append(ef[1]).append('\t').append(ed[0]).append('\t').append(fin).append('\t').append(direct).append('\n');
                t.full.clear();
                reprocessed += decodedSamples;
            }
        }
        Collections.sort(firstText);
        String rep = String.format(Locale.ROOT,
                "frases=%d turnos=%d áudio_s=%.1f parciais=%d com_parcial=%d com_texto=%d%n"
                + "primeira_parcial_media_ms=%.0f (posição no áudio após o início da fala) cálculo_primeira_ms=%.0f%n"
                + "primeiro_texto_media_ms=%.0f mediana_ms=%d máx_ms=%d (posição + cálculo)%n"
                + "estável_quebrado=%d estável_contradito_pelo_final=%d de %d parciais%n"
                + "WER_final=%.1f%% WER_uma_vez=%.1f%% final_vs_uma_vez=%.1f%% WER_última_parcial=%.1f%%%n"
                + "áudio_reprocessado_s=%.1f (%.2f× o áudio) cálculo_parciais_s=%.1f (%.3f s por s de áudio)%n",
                n, turnsTotal, audioMs / 1000.0, partials, withPartial, withText,
                sumFirst / (double) Math.max(1, withPartial), sumFirstCompute / (double) Math.max(1, withPartial),
                sumFirstText / (double) Math.max(1, withText), firstText.isEmpty() ? -1 : firstText.get(firstText.size() / 2), maxFirstText,
                broken, notInFinal, partials,
                100.0 * eFinal / words, 100.0 * eDirect / words, 100.0 * finalVsDirect / directWords, 100.0 * eLast / words,
                reprocessed / (double) SR, reprocessed / (double) SR / (audioMs / 1000.0), partialCompute / 1000.0, partialCompute / (double) audioMs);
        System.out.print(rep);
        Files.write(new File(out, "streaming-parakeet.md").toPath(), (rep + "\n" + lines).getBytes(StandardCharsets.UTF_8));
        assertEquals(0, broken, "o texto estável nunca muda dentro do turno");
        assertTrue(withPartial == n, "toda frase tem parcial");
        assertTrue(eFinal <= eDirect + Math.max(2, words / 50), "o final vem do segmento inteiro: perto do reconhecimento de uma vez");
    }

    static long reprocessed;
    static int turnsTotal;
}
