package tech.elonext.ai.voice.sherpa;

import org.junit.jupiter.api.Assumptions;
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
 * Speaker check (CAM++ through sherpa-onnx) on real pt-BR speech: FLEURS pt_br dev. FLEURS carries no
 * speaker label, so the pairs rest on two stated assumptions:
 * <ul>
 *   <li>same speaker: pieces of one recording (optimistic: same session, same microphone);</li>
 *   <li>other speaker: other recordings of the same sentence. FLEURS has each sentence read by
 *   different speakers; this is the corpus design, not a verified label, and a pair that breaks it
 *   would show up as a high "other speaker" score.</li>
 * </ul>
 * Files are split in two halves by name: the threshold is chosen on the first half from the owner's
 * scores only (see the report for why the other-speaker pairs are not used) and results are reported
 * on the second. Run with -Delx.voice, -Delx.fleurs
 * and -Dsherpa_onnx.native.path; skipped otherwise. Report: build/reports/voice/speaker.md.
 */
class SpeakerIT {
    static final int SR = 16000;
    static final double[] TURN_S = {1.0, 1.5, 3.0};

    static final class Rec { String file, sentence; List<float[]> enroll = new ArrayList<>(); Map<Double, float[]> probe = new HashMap<>(); }

    @Test
    void ownerAndOtherVoicesOnRealSpeech() throws IOException {
        String m = System.getProperty("elx.voice", ""), f = System.getProperty("elx.fleurs", "");
        Assumptions.assumeTrue(!m.isEmpty() && !f.isEmpty() && !System.getProperty("sherpa_onnx.native.path", "").isEmpty(),
                "modelos de voz/FLEURS/biblioteca nativa ausentes");
        File fleurs = new File(f);
        List<Rec> recs = new ArrayList<>();
        long embedNs = 0; int embeds = 0;
        try (SpeechEngines.SpeakerEmbedder spk = SherpaVoice.speaker(new File(m, "campplus-sv-en-16k.d"), 2)) {
            TreeMap<String, String> sentenceOf = new TreeMap<>();
            for (String line : Files.readAllLines(new File(fleurs, "dev.tsv").toPath(), StandardCharsets.UTF_8)) {
                String[] c = line.split("\t");
                if (c.length > 2 && new File(fleurs, "dev/" + c[1]).isFile()) sentenceOf.put(c[1], c[0]);
            }
            for (Map.Entry<String, String> e : sentenceOf.entrySet()) {
                float[] x = voiced(load(new File(fleurs, "dev/" + e.getKey())));
                // 3 enrollment pieces of 2.5 s and a probe from the rest: at least 10 s of voice.
                int piece = SR * 5 / 2;
                if (x.length < 3 * piece + 3 * SR) continue;
                Rec r = new Rec(); r.file = e.getKey(); r.sentence = e.getValue();
                for (int i = 0; i < 3; i++) r.enroll.add(spk.embed(Arrays.copyOfRange(x, i * piece, (i + 1) * piece), SR));
                for (double s : TURN_S) {
                    long t0 = System.nanoTime();
                    r.probe.put(s, spk.embed(Arrays.copyOfRange(x, 3 * piece, 3 * piece + (int) (s * SR)), SR));
                    if (s == 1.5) { embedNs += System.nanoTime() - t0; embeds++; }
                }
                recs.add(r);
            }
        }
        assertTrue(recs.size() >= 40, "gravações longas o bastante: " + recs.size());
        List<Rec> choose = recs.subList(0, recs.size() / 2), report = recs.subList(recs.size() / 2, recs.size());

        // Threshold from the owner side only: the 5th percentile of the owner's 1.5 s scores on the choosing
        // half, rounded down to 0.05. The "other speaker" pairs are not trusted labels (see the report).
        List<Double> own = scores(choose, 1.5, true);
        Collections.sort(own);
        double best = Math.floor(own.get((int) Math.floor(own.size() * 0.05)) * 20) / 20.0;
        StringBuilder md = new StringBuilder("# Verificação de locutor — CAM++ em fala real (FLEURS pt_br dev)\n\n");
        md.append("Host x86_64, não o aparelho. Mesmo locutor = partes da mesma gravação (otimista: mesma sessão e microfone). ")
          .append("Cadastro: 3 trechos de 2,5 s. Limiar escolhido na primeira metade dos arquivos (")
          .append(choose.size()).append("), resultados na segunda (").append(report.size()).append(").\n\n");
        md.append(String.format(Locale.ROOT, "Limiar (5º percentil dos escores do dono em 1,5 s na metade de escolha, arredondado para baixo): **%.2f**\n\n", best));
        md.append("| Turno | FRR (dono recusado) | pares |\n|---|---|---|\n");
        for (double s : TURN_S) {
            double[] e = errors(report, s, best);
            md.append(String.format(Locale.ROOT, "| %.1f s | %.3f | %d |\n", s, e[0], (int) e[2]));
        }
        md.append("\n**Taxa de aceitação de outra voz (FAR): não medida.** O FLEURS não tem rótulo de locutor. As outras gravações ")
          .append("da mesma frase deveriam ser de outras pessoas, mas os escores formam dois grupos: um bem abaixo de todo escore do dono ")
          .append("e outro dentro da faixa do dono, que pode ser a mesma pessoa regravada ou confusão real; não há como separar sem rótulo. ")
          .append("A separação em vozes sintéticas distintas está no SpeechIT. FAR em vozes reais fica para a homologação, com pessoas reais.\n");
        double minSelf = 1; int weak = 0;
        for (Rec r : report) {
            SpeakerGate.Enrollment en = SpeakerGate.enroll(r.enroll, best, "campplus-sv-en-16k");
            minSelf = Math.min(minSelf, en.minSelfScore); weak += en.weak.size();
        }
        md.append(String.format(Locale.ROOT, "\nAutoverificação do cadastro (cada trecho contra os outros dois): menor %.3f; trechos fracos %d de %d.\n",
                minSelf, weak, report.size() * 3));
        md.append(String.format(Locale.ROOT, "\nTempo do embedding de 1,5 s (2 threads, host): %.1f ms em média.\n", embedNs / 1e6 / Math.max(1, embeds)));
        md.append("\nEscores das outras gravações da mesma frase em 3 s (sem rótulo), ordenados: ").append(impostorScores(report, 3.0)).append("\n");
        md.append("Escores do dono em 3 s, ordenados: ").append(genuineScores(report, 3.0)).append("\n");
        File out = new File("build/reports/voice"); out.mkdirs();
        Files.write(new File(out, "speaker.md").toPath(), md.toString().getBytes(StandardCharsets.UTF_8));
        System.out.print(md);
        double[] at15 = errors(report, 1.5, best);
        assertTrue(at15[0] <= 0.15, "o dono seria recusado demais em 1,5 s: " + at15[0]);
    }

    /** {FRR, FAR, genuine pairs, impostor pairs} at a threshold, for probes of the given length. */
    static double[] errors(List<Rec> recs, double turnS, double threshold) {
        int g = 0, gBad = 0, i = 0, iBad = 0;
        for (Rec owner : recs) {
            SpeakerGate gate = new SpeakerGate(threshold);
            for (float[] e : owner.enroll) gate.enroll(e);
            g++; if (!gate.isOwner(owner.probe.get(turnS))) gBad++;
            for (Rec other : recs) {
                if (other == owner || !other.sentence.equals(owner.sentence)) continue;
                i++; if (gate.isOwner(other.probe.get(turnS))) iBad++;
            }
        }
        return new double[]{g == 0 ? 0 : gBad / (double) g, i == 0 ? 0 : iBad / (double) i, g, i};
    }

    static List<Double> scores(List<Rec> recs, double turnS, boolean owner) {
        List<Double> v = new ArrayList<>();
        for (Rec o : recs) {
            SpeakerGate gate = new SpeakerGate(0);
            for (float[] e : o.enroll) gate.enroll(e);
            if (owner) v.add(gate.score(o.probe.get(turnS)));
            else for (Rec other : recs) if (other != o && other.sentence.equals(o.sentence)) v.add(gate.score(other.probe.get(turnS)));
        }
        return v;
    }

    static String impostorScores(List<Rec> recs, double turnS) {
        List<Double> v = new ArrayList<>();
        for (Rec owner : recs) {
            SpeakerGate gate = new SpeakerGate(0);
            for (float[] e : owner.enroll) gate.enroll(e);
            for (Rec other : recs) if (other != owner && other.sentence.equals(owner.sentence)) v.add(gate.score(other.probe.get(turnS)));
        }
        return fmt(v);
    }

    static String genuineScores(List<Rec> recs, double turnS) {
        List<Double> v = new ArrayList<>();
        for (Rec owner : recs) {
            SpeakerGate gate = new SpeakerGate(0);
            for (float[] e : owner.enroll) gate.enroll(e);
            v.add(gate.score(owner.probe.get(turnS)));
        }
        return fmt(v);
    }

    static String fmt(List<Double> v) {
        Collections.sort(v);
        StringBuilder b = new StringBuilder();
        for (double x : v) b.append(b.length() == 0 ? "" : " ").append(String.format(Locale.ROOT, "%.2f", x));
        return b.toString();
    }

    static float[] load(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            Wav.Audio a = Wav.read(in);
            return Wav.resample(a.samples, a.sampleRate, SR);
        }
    }

    /** Drops 32 ms frames under -45 dBFS (silences between words), keeping the voice. */
    static float[] voiced(float[] x) {
        float[] o = new float[x.length]; int n = 0;
        for (int i = 0; i + 512 <= x.length; i += 512) {
            float[] fr = Arrays.copyOfRange(x, i, i + 512);
            if (Levels.rmsDb(fr) > -45) { System.arraycopy(fr, 0, o, n, 512); n += 512; }
        }
        return Arrays.copyOf(o, n);
    }
}
