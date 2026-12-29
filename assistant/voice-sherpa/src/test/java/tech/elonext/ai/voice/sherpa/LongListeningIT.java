package tech.elonext.ai.voice.sherpa;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.util.Json;
import tech.elonext.ai.voice.*;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/**
 * What the one-clip-at-a-time tests cannot show: a microphone that stays open. Real people (tuning lists of
 * reports/voice/corpus), real room noise between and under the sentences, the same listener from the first to the last
 * one, and a recognizer that takes the time a phone takes. Computer, recorded files: it is not the phone.
 *   -Delx.voice=… -Dsherpa_onnx.native.path=… -Delx.human=pasta-do-corpus
 */
class LongListeningIT {
    static final int SR = 16000;

    private static float[] wav(File f) throws IOException {
        try (InputStream in = Files.newInputStream(f.toPath())) { Wav.Audio a = Wav.read(in); return a.sampleRate == SR ? a.samples : Wav.resample(a.samples, a.sampleRate, SR); }
    }

    private static float[] scaled(float[] x, double db) { float[] y = new float[x.length]; double g = Levels.dbToGain(db); for (int i = 0; i < x.length; i++) y[i] = (float) (x[i] * g); return y; }

    @SuppressWarnings("unchecked") private static List<Map<String, Object>> commands(File corpus) throws IOException {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : (List<Object>) Json.parse(new String(Files.readAllBytes(new File(corpus, "comandos-ajuste.json").toPath()), StandardCharsets.UTF_8)))
            if ("command".equals(((Map<String, Object>) ((Map<String, Object>) o).get("expect")).get("kind"))) out.add((Map<String, Object>) o);
        return out;
    }

    private static void report(String name, String text) throws IOException {
        System.out.println(text);
        File f = new File("build/reports/voice", name); f.getParentFile().mkdirs();
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    /** The listener of the app over one continuous sound; {@code said} receives every text delivered as a request. */
    private static Listener open(SpeechEngines.Vad vad, SpeechEngines.Recognizer asr, List<String> said, long[] now) {
        Endpointer.Config cfg = new Endpointer.Config();
        vad.reset();
        Listener l = new Listener(vad, asr, new FrontEnd(0), new Endpointer(cfg, 512, SR), WakeWord.fromList(null), new VoiceDiagnostics(), (t, d) -> said.add(t), () -> now[0], cfg);
        l.setWholeOrder(HumanCommandsIT.KNOWS::wholeOrder); l.setSettled(HumanCommandsIT.KNOWS::knownOrder);
        l.setSessionMs(Long.MAX_VALUE / 4);
        l.startSession();
        return l;
    }

    private static boolean right(Map<String, Object> clip, List<String> said) {
        String want = (String) ((Map<?, ?>) clip.get("expect")).get("command");
        for (String t : said) if (SpokenCommandsIT.ask(t, true).matches("(?s)" + HumanCommandsIT.DOES.get(want))) return true;
        return false;
    }

    /** People at several distances taking turns with the microphone open: what is learned from one must not spoil the next. */
    @Test void distancesTakeTurns() throws IOException {
        String m = System.getProperty("elx.voice", ""), h = System.getProperty("elx.human", "");
        Assumptions.assumeTrue(!m.isEmpty() && !h.isEmpty(), "modelos ou corpus ausentes");
        File models = new File(m), corpus = new File(h);
        float[] room = wav(new File(corpus, "noise/ruido-a.wav"));
        double roomDb = Levels.rmsDb(room);
        StringBuilder rep = new StringBuilder("# Microfone sempre aberto, pessoas a várias distâncias (computador)\n\n| Sala | Voz 0 dB | -12 dB | -20 dB | -30 dB | Trechos sem fala que viraram pedido |\n|---|---|---|---|---|---|\n");
        StringBuilder bad = new StringBuilder();
        try (SpeechEngines.Recognizer asr = SherpaVoice.parakeet(new File(models, "parakeet-tdt-0.6b-v3-int8.d"), 4); SpeechEngines.Vad vad = SherpaVoice.silero(new File(models, "silero-vad-v5.bin"), 1)) {
            for (int floor : new int[] {-75, -60}) {
                double[] drops = {0, -20, -12, -30};
                int[][] n = new int[4][2]; int noise = 0, at = 0, k = 0;
                List<String> said = new ArrayList<>(); long[] now = {0};
                Listener l = open(vad, asr, said, now);
                for (Map<String, Object> c : commands(corpus)) {
                    int d = k++ % 4;
                    float[] x = scaled(wav(new File(corpus, (String) c.get("file"))), drops[d]);
                    float[] quiet = new float[SR * 3], y = new float[x.length + SR * 2];
                    System.arraycopy(x, 0, y, 0, x.length);
                    for (float[] part : new float[][] {quiet, y}) {
                        for (int i = 0; i < part.length; i++) part[i] += (float) (room[at++ % room.length] * Levels.dbToGain(floor - roomDb));
                        said.clear();
                        l.feed(part, 0, part.length);
                        now[0] += part.length / 16;
                        if (part == quiet) noise += said.size();
                    }
                    n[d][1]++;
                    if (right(c, said)) n[d][0]++; else bad.append("- sala ").append(floor).append(", ").append(drops[d]).append(" dB, \"").append(c.get("text")).append("\" → ").append(said).append(String.format(Locale.ROOT, " (ganho %.0f, ruído %.0f)%n", l.frontEnd().gainDb(), l.frontEnd().noiseDb()));
                }
                rep.append(String.format(Locale.ROOT, "| %d dBFS | %d/%d | %d/%d | %d/%d | %d/%d | %d |%n", floor, n[0][0], n[0][1], n[2][0], n[2][1], n[1][0], n[1][1], n[3][0], n[3][1], noise));
            }
        }
        report("microfone-aberto.md", rep + "\n" + bad);
    }

    /**
     * The microphone's own memory is short and Android throws away what does not fit. Two orders in a row, one second
     * apart: the first one waits for the recognizer to load (about 4 s measured on the POCO) and to recognize.
     */
    @Test void aSlowPhoneLosesNothing() throws IOException {
        String m = System.getProperty("elx.voice", ""), h = System.getProperty("elx.human", "");
        Assumptions.assumeTrue(!m.isEmpty() && !h.isEmpty(), "modelos ou corpus ausentes");
        File models = new File(m), corpus = new File(h);
        List<Map<String, Object>> all = commands(corpus);
        StringBuilder rep = new StringBuilder("# Pedido dito enquanto o anterior ainda é reconhecido (computador, espera simulada)\n\n| Carregar + reconhecer | Memória de 4 s | Fila da captura |\n|---|---|---|\n");
        int[][] ok = new int[3][2]; double[] waits = {1, 4.5, 8};
        try (SpeechEngines.Recognizer real = SherpaVoice.parakeet(new File(models, "parakeet-tdt-0.6b-v3-int8.d"), 4); SpeechEngines.Vad vad = SherpaVoice.silero(new File(models, "silero-vad-v5.bin"), 1)) {
            for (int w = 0; w < waits.length; w++) for (int q = 0; q < 2; q++) {
                int room = q == 0 ? 4 * SR : AudioPipe.CAPACITY;
                for (int i = 0; i + 1 < all.size(); i += 2) {
                    float[] a = wav(new File(corpus, (String) all.get(i).get("file"))), b = wav(new File(corpus, (String) all.get(i + 1).get("file")));
                    float[] x = new float[SR + a.length + SR * 2 + b.length + SR * 2];
                    System.arraycopy(a, 0, x, SR, a.length); System.arraycopy(b, 0, x, SR + a.length + SR * 2, b.length);
                    boolean[] first = {true}; long[] blocked = {0}; final double wait = waits[w];
                    SpeechEngines.Recognizer slow = new SpeechEngines.Recognizer() {
                        @Override public String id() { return real.id(); }
                        @Override public boolean ready() { return !first[0]; }      // loads on the first use
                        @Override public String transcribe(float[] p, int r) { if (first[0]) { first[0] = false; blocked[0] = (long) (wait * SR); } return real.transcribe(p, r); }
                        @Override public void close() { }
                    };
                    List<String> said = new ArrayList<>(); long[] now = {0};
                    Listener l = open(vad, slow, said, now);
                    for (int p = 0; p < x.length; p += 512) {
                        l.feed(x, p, Math.min(512, x.length - p));
                        if (blocked[0] > 0) { p += (int) Math.max(0, blocked[0] - room) / 512 * 512; blocked[0] = 0; }    // what did not fit never arrives
                    }
                    if (right(all.get(i + 1), said)) ok[w][q]++;
                }
            }
        }
        for (int w = 0; w < waits.length; w++) rep.append(String.format(Locale.ROOT, "| %.1f s | %d/%d | %d/%d |%n", waits[w], ok[w][0], all.size() / 2, ok[w][1], all.size() / 2));
        report("fila-da-captura.md", rep.toString());
    }

    /** Each name, said by five computer voices before five orders: woke, and the order understood. */
    @Test void whichNameIsHeardBest() throws IOException {
        String m = System.getProperty("elx.voice", "");
        Assumptions.assumeTrue(!m.isEmpty() && !System.getProperty("sherpa_onnx.native.path", "").isEmpty(), "modelos ausentes");
        File models = new File(m), esp = new File(models, "espeak-ng-data-pt.d");
        String[][] orders = {{"abre o zap", "OPEN_APP:com.whatsapp"}, {"abre o efe efe", "OPEN_APP:com.dts.freefireth"}, {"liga a lanterna", "TORCH.*"}, {"aumenta o volume", "VOLUME.*"}, {"que horas são", "Agora são.*"}};
        String[][] names = {{"Elonext", "Elonext"}, {"IT", "ai ti"}, {"IT", "i tê"}, {"Ei IT", "ei, ai ti"}, {"Jarvis", "Járvis"}, {"Nexus", "Néxus"}, {"Assistente", "assistente"}, {"Ei Elo", "ei, élo"}};
        StringBuilder rep = new StringBuilder("# Palavras de ativação (vozes sintéticas, computador)\n\n| Nome | Dito como | Acordou | Pedido certo |\n|---|---|---|---|\n"), bad = new StringBuilder();
        try (SpeechEngines.Synthesizer cadu = SherpaVoice.piper(new File(models, "piper-pt-br-cadu-medium.d"), esp, 4); SpeechEngines.Synthesizer faber = SherpaVoice.piper(new File(models, "piper-pt-br-faber-medium.d"), esp, 4);
             SpeechEngines.Synthesizer kokoro = SherpaVoice.kokoro(new File(models, "kokoro-82m-int8-v1.0.d"), esp, 4);
             SpeechEngines.Recognizer asr = SherpaVoice.parakeet(new File(models, "parakeet-tdt-0.6b-v3-int8.d"), 4); SpeechEngines.Vad vad = SherpaVoice.silero(new File(models, "silero-vad-v5.bin"), 1)) {
            Object[][] voices = {{cadu, 0}, {faber, 0}, {kokoro, 42}, {kokoro, 43}, {kokoro, 44}};
            for (String[] name : names) {
                int woke = 0, done = 0, n = 0;
                for (Object[] v : voices) for (String[] o : orders) {
                    SpeechEngines.Synthesizer tts = (SpeechEngines.Synthesizer) v[0];
                    float[] a = Wav.resample(tts.synthesize(name[1] + ", " + o[0] + ".", (Integer) v[1], 1f), tts.sampleRate(), SR), x = new float[a.length + SR * 3];
                    System.arraycopy(a, 0, x, SR / 2, a.length);
                    List<String> turns = new ArrayList<>(), heard = new ArrayList<>(); int[] w = {0};
                    Endpointer.Config cfg = new Endpointer.Config(); vad.reset();
                    String list = name[0].startsWith("Ei ") ? name[0].substring(3) : name[0];
                    Listener l = new Listener(vad, asr, new FrontEnd(0), new Endpointer(cfg, 512, SR), WakeWord.fromList(list), new VoiceDiagnostics(), new Listener.Sink() {
                        @Override public void onWake() { w[0] = 1; }
                        @Override public void onTurn(String t, VoiceDiagnostics.Turn d) { turns.add(t); heard.add(d.text); }
                        @Override public void onIgnored(VoiceDiagnostics.Turn d) { heard.add(d.text); }
                    }, () -> 0L, cfg);
                    l.setWholeOrder(HumanCommandsIT.KNOWS::wholeOrder); l.setSettled(HumanCommandsIT.KNOWS::knownOrder);
                    l.feed(x, 0, x.length);
                    n++; woke += w[0];
                    boolean fine = !turns.isEmpty() && SpokenCommandsIT.ok(o[1], SpokenCommandsIT.ask(turns.get(0), true));
                    if (fine) done++; else bad.append("- ").append(name[1]).append(", ").append(o[0]).append(" → ").append(heard).append('\n');
                }
                rep.append("| ").append(name[0]).append(" | ").append(name[1]).append(" | ").append(woke).append('/').append(n).append(" | ").append(done).append('/').append(n).append(" |\n");
            }
        }
        report("nomes.md", rep + "\n" + bad);
    }
}
