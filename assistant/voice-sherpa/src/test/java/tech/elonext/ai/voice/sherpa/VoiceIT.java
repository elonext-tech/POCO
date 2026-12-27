package tech.elonext.ai.voice.sherpa;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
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
 * Real-model voice evaluation on real pt-BR speech: FLEURS pt_br dev split (CC BY 4.0), never used to
 * tune anything else. Runs only when -Delx.voice (model dir), -Delx.fleurs (FLEURS dir) and
 * -Dsherpa_onnx.native.path are given; skipped otherwise. Far-field conditions are a synthetic
 * degradation of the real recordings (attenuation, reverberation, noise) and are reported as such.
 * Reports go to build/reports/voice/.
 */
class VoiceIT {
    static File models, fleurs, out;
    static final List<String[]> CAL = new ArrayList<>(), EVAL = new ArrayList<>();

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
            if (c.length < 4 || c[2].matches(".*\\d.*")) continue;     // numbers: spelling differs between engines
            if (!new File(fleurs, "dev/" + c[1]).isFile()) continue;
            byFile.put(c[1], new String[]{c[1], c[2]});
        }
        // Deterministic split by file name: 20 for calibration, the next 80 for evaluation.
        List<String[]> all = new ArrayList<>(byFile.values());
        for (int i = 0; i < all.size() && i < 100; i++) (i < 20 ? CAL : EVAL).add(all.get(i));
    }

    static float[] load(String file) throws IOException {
        try (InputStream in = new FileInputStream(new File(fleurs, "dev/" + file))) {
            Wav.Audio a = Wav.read(in);
            return Wav.resample(a.samples, a.sampleRate, 16000);
        }
    }

    /** Far-field simulation: attenuation, a decaying random reverb tail and steady noise (seeded). */
    static float[] farField(float[] x, double attenuationDb, double noiseDb, long seed) {
        Random r = new Random(seed);
        int irLen = 16000 * 3 / 10;          // 300 ms tail, RT60 about 0.35 s
        float[] ir = new float[irLen];
        ir[0] = 1f;
        for (int i = 1; i < irLen; i++) ir[i] = (float) (r.nextGaussian() * 0.03 * Math.exp(-6.9 * i / (0.35 * 16000)));
        int pad = 16000;
        float[] y = new float[x.length + irLen + 2 * pad];
        double g = Levels.dbToGain(attenuationDb);
        for (int i = 0; i < x.length; i++) {
            if (x[i] == 0) continue;
            for (int k = 0; k < irLen; k += 1) y[pad + i + k] += (float) (x[i] * ir[k] * g);
        }
        double n = Levels.dbToGain(noiseDb) ;
        double b = 0;
        for (int i = 0; i < y.length; i++) { b = 0.97 * b + 0.03 * r.nextGaussian(); y[i] += (float) (b * n * 4.1); }
        return y;
    }

    static float[] padNoise(float[] x, double noiseDb, long seed) {
        Random r = new Random(seed);
        int pad = 16000;
        float[] y = new float[x.length + 2 * pad];
        System.arraycopy(x, 0, y, pad, x.length);
        double n = Levels.dbToGain(noiseDb), b = 0;
        for (int i = 0; i < y.length; i++) { b = 0.97 * b + 0.03 * r.nextGaussian(); y[i] += (float) (b * n * 4.1); }
        return y;
    }

    static final Map<String, float[]> CACHE = new HashMap<>();

    static final class Result { int edits, words, detected, utts; long audioMs, asrMs; final List<String> lines = new ArrayList<>(); }

    /** Runs the whole listening pipeline (front end, Silero, endpointer, recognizer) in session mode. */
    static String listen(SpeechEngines.Vad vad, SpeechEngines.Recognizer asr, float[] audio, boolean agc, double initialGain, long[] asrMs) {
        vad.reset();
        Endpointer.Config cfg = new Endpointer.Config();
        FrontEnd fe = new FrontEnd(initialGain);
        fe.setEnabled(agc);
        StringBuilder text = new StringBuilder();
        long[] clock = {0};
        Listener l = new Listener(vad, asr, fe, new Endpointer(cfg, 512, 16000), WakeWord.defaults(), new VoiceDiagnostics(),
                new Listener.Sink() {
                    @Override public void onTurn(String t, VoiceDiagnostics.Turn d) { text.append(t).append(' '); asrMs[0] += d.recognizeMs; }
                }, () -> clock[0], cfg);
        l.setSessionMs(Long.MAX_VALUE / 4);
        l.startSession();
        float[] chunk = new float[1600];
        for (int i = 0; i < audio.length; i += 1600) {
            int n = Math.min(1600, audio.length - i);
            System.arraycopy(audio, i, chunk, 0, n);
            l.feed(chunk, 0, n);
            clock[0] += 100;
        }
        // Flush: two seconds of near silence so the last turn ends.
        float[] tail = new float[32000];
        Random r = new Random(1);
        for (int i = 0; i < tail.length; i++) tail[i] = (float) (r.nextGaussian() * 1e-4);
        l.feed(tail, 0, tail.length);
        return text.toString().trim();
    }

    static Result run(String label, SpeechEngines.Recognizer asr, SpeechEngines.Vad vad, List<String[]> set, String condition, boolean agc) throws IOException {
        Result res = new Result();
        int idx = 0;
        for (String[] u : set) {
            float[] x = load(u[0]);
            String hyp;
            long[] asrMs = {0};
            long t0 = System.nanoTime();
            switch (condition) {
                case "direct": hyp = asr.transcribe(x, 16000); asrMs[0] = (System.nanoTime() - t0) / 1_000_000; break;
                case "pipeline": hyp = listen(vad, asr, padNoise(x, -65, idx), agc, 0, asrMs); break;
                case "far": { final float[] xx = x; final int i = idx; hyp = listen(vad, asr, CACHE.computeIfAbsent("far" + u[0], k -> farField(xx, -30, -72, i)), agc, 0, asrMs); break; }
                case "farNoisy": { final float[] xx = x; final int i = idx; hyp = listen(vad, asr, CACHE.computeIfAbsent("noisy" + u[0], k -> farField(xx, -30, -58, i)), agc, 0, asrMs); break; }
                default: throw new IllegalArgumentException(condition);
            }
            idx++;
            int[] e = Wer.edits(u[1], hyp);
            res.edits += e[0]; res.words += e[1]; res.utts++;
            if (!hyp.isEmpty()) res.detected++;
            res.audioMs += x.length / 16; res.asrMs += asrMs[0];
            res.lines.add(u[0] + "\t" + e[0] + "/" + e[1] + "\t" + hyp);
        }
        String head = String.format(Locale.ROOT, "%s | %s | AGC %s | WER %.1f%% | detectadas %d/%d | ASR %.3f s por s de áudio",
                label, condition, agc ? "sim" : "não", 100.0 * res.edits / res.words, res.detected, res.utts, res.asrMs / (double) res.audioMs);
        System.out.println(head);
        Files.write(new File(out, label + "-" + condition + (agc ? "-agc" : "") + ".tsv").toPath(),
                (head + "\n" + String.join("\n", res.lines) + "\n").getBytes(StandardCharsets.UTF_8));
        return res;
    }

    static double wer(Result r) { return (double) r.edits / r.words; }

    @Test
    void parakeetOnRealSpeechAndFarFieldWithOwnFrontEnd() throws IOException {
        File vadFile = new File(models, "silero-vad-v5.bin");
        try (SpeechEngines.Recognizer asr = SherpaVoice.parakeet(new File(models, "parakeet-tdt-0.6b-v3-int8.d"), 4);
             SpeechEngines.Vad vad = SherpaVoice.silero(vadFile, 1)) {
            Result direct = run("parakeet", asr, vad, EVAL, "direct", true);
            Result pipe = run("parakeet", asr, vad, EVAL, "pipeline", true);
            Result farOff = run("parakeet", asr, vad, EVAL, "far", false);
            Result farOn = run("parakeet", asr, vad, EVAL, "far", true);
            Result noisyOff = run("parakeet", asr, vad, EVAL, "farNoisy", false);
            Result noisyOn = run("parakeet", asr, vad, EVAL, "farNoisy", true);
            assertTrue(wer(direct) < 0.12, "WER direto");
            assertTrue(wer(pipe) < wer(direct) + 0.04, "o pipeline (VAD + fim de fala) não pode piorar muito o direto");
            assertTrue(farOn.detected >= farOff.detected, "o AGC próprio não pode reduzir as detecções em campo distante");
            assertTrue(wer(farOn) <= wer(farOff) + 0.01 && wer(noisyOn) <= wer(noisyOff) + 0.02, "AGC não pode piorar o WER");
        }
    }

    @Test
    void whisperBaseAsLiteFallback() throws IOException {
        File dir = new File(models, "whisper-base-int8.d");
        Assumptions.assumeTrue(dir.isDirectory());
        try (SpeechEngines.Recognizer asr = SherpaVoice.whisper(dir, "base", 4)) {
            Result r = run("whisper-base", asr, null, EVAL.subList(0, 40), "direct", true);
            assertTrue(wer(r) < 0.40);
        }
    }

    @Test
    void calibrationOnRealSpeech() throws IOException {
        float[] speech = load(CAL.get(0)[0]);
        float[] far = farField(speech, -30, -72, 7);
        float[] noise = Arrays.copyOf(far, 16000);            // the first second is noise only
        Calibration c = Calibration.measure(noise, Arrays.copyOfRange(far, 16000, far.length - 16000));
        System.out.println("calibração (campo distante sintético): " + c.toJson());
        assertTrue(c.initialGainDb > 10, "voz distante deve receber ganho inicial");
        Calibration close = Calibration.measure(Arrays.copyOf(padNoise(speech, -70, 1), 16000), speech);
        System.out.println("calibração (perto): " + close.toJson());
        assertTrue(close.initialGainDb < c.initialGainDb);
    }
}
