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
 * Real people (Common Voice, reports/voice/corpus: only the tuning lists) through the listener the app uses, and what is
 * heard through the assistant itself. A clip is right when what would be asked of Android, or answered, is the same as for
 * the sentence the person read. Computer, recorded files: no microphone, room or phone here.
 *   -Delx.voice=… -Dsherpa_onnx.native.path=… -Delx.human=pasta-do-corpus [-Delx.human.sets=comandos-ajuste,…]
 */
class HumanCommandsIT {
    @Test void peopleAreUnderstood() throws IOException {
        String m = System.getProperty("elx.voice", ""), h = System.getProperty("elx.human", "");
        Assumptions.assumeTrue(!m.isEmpty() && !h.isEmpty(), "modelos ou corpus ausentes");
        File models = new File(m), corpus = new File(h);
        String sets = System.getProperty("elx.human.sets", "");
        if (sets.isEmpty()) sets = "comandos-ajuste,variantes-comandos-ajuste";
        File out = new File("build/reports/voice"); out.mkdirs();
        StringBuilder rep = new StringBuilder("# Voz humana, do áudio à ação (computador)\n\n");
        for (String set : sets.split(",")) {
            File cache = new File(out, "ouvido-" + set + (asrDir().isEmpty() ? "" : "-" + new File(asrDir()).getName()) + ".tsv");
            if (!cache.isFile() || Boolean.getBoolean("elx.human.fresh")) listen(models, corpus, set, cache);
            score(set, cache, rep);
        }
        System.out.println(rep);
        Files.write(new File(out, "voz-humana" + (asrDir().isEmpty() ? "" : "-" + new File(asrDir()).getName()) + ".md").toPath(), rep.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** People talking near the phone without calling it: how much of it reaches the recognizer, and whether anything answers. */
    @Test @SuppressWarnings("unchecked") void talkThatIsNotForUsCostsLittle() throws IOException {
        String m = System.getProperty("elx.voice", ""), h = System.getProperty("elx.human", "");
        Assumptions.assumeTrue(!m.isEmpty() && !h.isEmpty(), "modelos ou corpus ausentes");
        List<Object> clips = (List<Object>) Json.parse(new String(Files.readAllBytes(new File(h, "ajuste.json").toPath()), StandardCharsets.UTF_8));
        long[] sent = {0}, total = {0}; int[] calls = {0}; List<String> answered = new ArrayList<>();
        try (SpeechEngines.Recognizer real = installed(new File(m)); SpeechEngines.Vad vad = SherpaVoice.silero(new File(m, "silero-vad-v5.bin"), 1)) {
            SpeechEngines.Recognizer asr = new SpeechEngines.Recognizer() {
                @Override public String id() { return real.id(); }
                @Override public String transcribe(float[] p, int r) { sent[0] += p.length; calls[0]++; return real.transcribe(p, r); }
                @Override public String transcribe(float[] p, int r, String n) { sent[0] += p.length; calls[0]++; return real.transcribe(p, r, n); }
                @Override public boolean usesNames() { return real.usesNames(); }
                @Override public void close() { }
            };
            Endpointer.Config cfg = new Endpointer.Config();
            Listener l = new Listener(vad, asr, new FrontEnd(0), new Endpointer(cfg, 512, 16000), WakeWord.fromList(null), new VoiceDiagnostics(), (t, d) -> answered.add(t), () -> 0L, cfg);
            l.setWholeOrder(KNOWS::wholeOrder); l.setSettled(KNOWS::understood); l.setNames(HumanCommandsIT::names);
            int k = 0;
            for (Object o : clips) {
                Wav.Audio a;
                try (InputStream in = Files.newInputStream(new File(h, (String) ((Map<String, Object>) o).get("file")).toPath())) { a = Wav.read(in); }
                float[] x = a.sampleRate == 16000 ? a.samples : Wav.resample(a.samples, a.sampleRate, 16000);
                l.feed(x, 0, x.length);
                float[] gap = new float[++k % 5 == 0 ? 32000 : 3200];    // five sentences in a row, then a real pause
                l.feed(gap, 0, gap.length);
                total[0] += x.length;
            }
        }
        String r = String.format(Locale.ROOT, "Conversa humana sem chamar: %.0f s de áudio, %d reconhecimentos, %.0f s enviados ao reconhecedor (%.0f%%), respostas indevidas: %s%n", total[0] / 16000.0, calls[0], sent[0] / 16000.0, 100.0 * sent[0] / total[0], answered);
        System.out.println(r);
        new File("build/reports/voice").mkdirs();
        Files.write(new File("build/reports/voice/escuta-de-fundo.md").toPath(), r.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * More than an hour of other people reading (FLEURS pt_br dev), as a television or a conversation nearby: how many times
     * an hour the name is heard where nobody said it. Recordings on a computer; a phone in a room must repeat it.
     */
    @Test void falseCallsPerHour() throws IOException {
        String m = System.getProperty("elx.voice", ""), f = System.getProperty("elx.fleurs", "");
        Assumptions.assumeTrue(!m.isEmpty() && !f.isEmpty(), "modelos ou FLEURS ausentes");
        File[] wavs = new File(f, "dev").listFiles((d, n) -> n.endsWith(".wav"));
        Assumptions.assumeTrue(wavs != null && wavs.length > 0, "FLEURS ausente");
        Arrays.sort(wavs);
        long total = 0; List<String> woke = new ArrayList<>();
        try (SpeechEngines.Recognizer asr = recognizer(new File(m)); SpeechEngines.Vad vad = SherpaVoice.silero(new File(m, "silero-vad-v5.bin"), 1)) {
            Endpointer.Config cfg = new Endpointer.Config();
            long[] now = {0};
            Listener l = new Listener(vad, asr, new FrontEnd(0), new Endpointer(cfg, 512, 16000), WakeWord.fromList(null), new VoiceDiagnostics(), new Listener.Sink() {
                @Override public void onWake() { woke.add("?"); }
                @Override public void onTurn(String t, VoiceDiagnostics.Turn d) { woke.add(d.text); }
            }, () -> now[0], cfg);
            l.setWholeOrder(KNOWS::wholeOrder); l.setSettled(KNOWS::understood); l.setNames(HumanCommandsIT::names);
            for (File w : wavs) {
                Wav.Audio a;
                try (InputStream in = Files.newInputStream(w.toPath())) { a = Wav.read(in); }
                float[] x = a.sampleRate == 16000 ? a.samples : Wav.resample(a.samples, a.sampleRate, 16000);
                l.feed(x, 0, x.length);
                l.feed(new float[16000], 0, 16000);
                total += x.length + 16000;
                now[0] += (x.length + 16000) / 16;
                l.endSession();     // each false call counts on its own: a session it opened does not hide the next
            }
        }
        long calls = woke.stream().filter("?"::equals).count();
        woke.removeIf("?"::equals);
        String r = String.format(Locale.ROOT, "Fala alheia: %.2f h, %d chamadas falsas (%.2f por hora)%s%n", total / 16000. / 3600, calls, calls * 3600 * 16000. / total, woke.isEmpty() ? "" : ": " + woke);
        System.out.println(r);
        Files.write(new File("build/reports/voice/chamadas-falsas.md").toPath(), r.getBytes(StandardCharsets.UTF_8));
    }

    /** Another recognizer of the same kind to compare, or empty for the one the app installs. */
    private static String asrDir() { return System.getProperty("elx.human.asr", ""); }

    /** The app's recognizer; -Delx.names=false hears without the names, to compare. */
    static SpeechEngines.Recognizer installed(File models) {
        boolean on = !"false".equals(System.getProperty("elx.names"));
        return SherpaVoice.parakeet(new File(models, "parakeet-tdt-0.6b-v3-int8.d"), on ? new File("../../app/src/main/assets/elonext/voz/parakeet.vocab").getAbsolutePath() : null, Integer.getInteger("elx.threads", 4));
    }

    /** The app's list for the phone of these tests, plus names of people nobody says in the recordings. */
    static String names() {
        return SpokenNames.list(WakeWord.names(null), SpokenCommandsIT.APPS.keySet(), Arrays.asList(("Adriana,Alessandra,Anderson,Beatriz,Bento,Breno,Caio,Cecília,Daiane,Débora,Denise,Douglas,Edivaldo,Elaine,Emerson,Érica,Evandro,"
            + "Fabiana,Gilson,Gisele,Heitor,Hélio,Igor,Irene,Isis,Ivan,Jaqueline,Jéssica,Josué,Júlio,Keila,Laís,Leandro,Lívia,Lorena,Luana,Maicon,Márcia,Mirela,Murilo,Kauã,Thaynara,Wesley,Jhenifer,Dona Lurdes,Seu Zé").split(",")));
    }

    /** The recognizer under test, chosen by the folder's name; only Parakeet and Whisper base are offered by the app. */
    private static SpeechEngines.Recognizer recognizer(File models) {
        if (asrDir().isEmpty()) return installed(models);
        File d = new File(asrDir());
        if (d.getName().contains("whisper")) return SherpaVoice.whisper(d, d.getName().contains("small") ? "small" : "base", 4);
        if (!d.getName().contains("qwen")) return SherpaVoice.parakeet(d, 4);
        return SherpaVoice.recognizer(false, "qwen3-asr-0.6b-int8", com.k2fsa.sherpa.onnx.OfflineModelConfig.builder().setQwen3Asr(com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig.builder()
            .setConvFrontend(new File(d, "conv_frontend.onnx").getPath()).setEncoder(new File(d, "encoder.int8.onnx").getPath()).setDecoder(new File(d, "decoder.int8.onnx").getPath())
            .setTokenizer(new File(d, "tokenizer").getPath()).build()).setTokens("").setNumThreads(4).setDebug(false).build());
    }

    /** Resident memory of this process now, in MB (Linux only; 0 elsewhere). */
    private static long residentMb() {
        try { for (String l : Files.readAllLines(new File("/proc/self/status").toPath())) if (l.startsWith("VmRSS:")) return Long.parseLong(l.replaceAll("\\D", "")) / 1024; }
        catch (IOException e) { return 0; }
        return 0;
    }

    static final tech.elonext.ai.core.Intelligence KNOWS = SpokenCommandsIT.assistant(new ArrayList<>());
    static {
        // What an owner tells once; every recording of these names is synthetic, and none is in the human corpus.
        for (String f : new String[] {"meu amigo se chama Kauã", "minha amiga se chama Thaynara", "meu primo se chama Wesley", "minha prima se chama Jhenifer", "minha avó se chama Dona Lurdes"})
            KNOWS.handle(tech.elonext.ai.core.Request.text("lembre que " + f), null);
    }

    @SuppressWarnings("unchecked")
    private static void listen(File models, File corpus, String set, File cache) throws IOException {
        List<Object> clips = (List<Object>) Json.parse(new String(Files.readAllBytes(new File(corpus, set + ".json").toPath()), StandardCharsets.UTF_8));
        StringBuilder b = new StringBuilder();
        long before = residentMb(), top = 0;
        List<Long> took = new ArrayList<>();
        try (SpeechEngines.Recognizer asr = recognizer(models);
             SpeechEngines.Vad vad = SherpaVoice.silero(new File(models, "silero-vad-v5.bin"), 1)) {
            for (Object o : clips) {
                Map<String, Object> c = (Map<String, Object>) o;
                Wav.Audio a;
                try (InputStream in = Files.newInputStream(new File(corpus, (String) c.get("file")).toPath())) { a = Wav.read(in); }
                float[] x = a.sampleRate == 16000 ? a.samples : Wav.resample(a.samples, a.sampleRate, 16000);
                List<String> turns = new ArrayList<>();
                Endpointer.Config cfg = new Endpointer.Config();
                vad.reset();
                Listener l = new Listener(vad, asr, new FrontEnd(0), new Endpointer(cfg, 512, 16000), WakeWord.fromList(null), new VoiceDiagnostics(),
                    (t, d) -> { turns.add(t); took.add(d.recognizeMs); }, () -> 0L, cfg);
                l.setWholeOrder(KNOWS::wholeOrder);
                l.setSettled(KNOWS::understood); l.setNames(HumanCommandsIT::names);
                l.startSession();
                float[] padded = new float[x.length + 40000];
                System.arraycopy(x, 0, padded, 8000, x.length);
                l.feed(padded, 0, padded.length);
                top = Math.max(top, residentMb());
                Object cond = c.get("condicao");
                b.append(c.get("id")).append('\t').append(cond == null ? "original" : cond).append('\t')
                 .append((c.get("expect") == null ? "none" : ((Map<String, Object>) c.get("expect")).getOrDefault("command", "none"))).append('\t').append(c.get("text")).append('\t').append(String.join(" / ", turns)).append('\n');
            }
        }
        Files.write(cache.toPath(), b.toString().getBytes(StandardCharsets.UTF_8));
        Collections.sort(took);
        String cost = took.isEmpty() ? "" : String.format(Locale.ROOT, "%s: %d falas, reconhecimento p50 %d ms, p95 %d ms, memória do processo +%d MB (computador)%n", set, took.size(),
            took.get(took.size() / 2), took.get(took.size() * 95 / 100), top - before);
        System.out.print(cost);
        Files.write(new File(cache.getPath().replace(".tsv", "-custo.txt")).toPath(), cost.getBytes(StandardCharsets.UTF_8));
    }

    private static void score(String set, File cache, StringBuilder rep) throws IOException {
        Map<String, int[]> by = new TreeMap<>();
        StringBuilder bad = new StringBuilder();
        Map<String, String> asked = new HashMap<>();
        for (String line : Files.readAllLines(cache.toPath(), StandardCharsets.UTF_8)) {
            String[] f = line.split("\t", -1);
            boolean command = !"none".equals(f[2]);
            // turns: total, same result; commands: total, same; others: device action that the sentence does not ask for; words wrong, words; nothing heard
            int[] n = by.computeIfAbsent(f[1], k -> new int[9]);
            String want = asked.computeIfAbsent(f[3], SpokenCommandsIT::ask), got = f[4].isEmpty() ? "(nada)" : "";
            if (got.isEmpty()) for (String t : f[4].split(" / ")) got += (got.isEmpty() ? "" : "; ") + SpokenCommandsIT.ask(t, true);
            boolean same = command ? got.matches("(?s)" + DOES.get(f[2])) : want.equals(got);
            boolean asked1 = got.startsWith("Não ouvi bem.");
            int[] e = Wer.edits(f[3], f[4].replace(" / ", " "));
            n[0]++; if (same) n[1]++;
            if (command) { n[2]++; if (same) n[3]++; }
            boolean wrong = !same && ran(got);
            if (wrong) n[4]++;
            n[5] += e[0]; n[6] += e[1]; if (f[4].isEmpty()) n[7]++;
            if (asked1) n[8]++;
            if (!same) bad.append("- ").append(command ? "**comando** " : "").append(wrong ? "**AGIU** " : "").append(f[1]).append(" \"").append(f[3]).append("\" → \"").append(f[4]).append("\": ")
                .append(cut(got)).append(" (esperado ").append(cut(want)).append(")\n");
        }
        rep.append("## ").append(set).append("\n\n| Condição | Clipes | Mesmo resultado | Comandos certos | Ação que não foi pedida | Palavras erradas | Nada ouvido | Perguntou |\n|---|---|---|---|---|---|---|---|\n");
        for (Map.Entry<String, int[]> e : by.entrySet()) {
            int[] n = e.getValue();
            rep.append(String.format(Locale.ROOT, "| %s | %d | %d | %d/%d | %d | %.1f%% | %d | %d |%n", e.getKey(), n[0], n[1], n[3], n[2], n[4], 100.0 * n[5] / Math.max(1, n[6]), n[7], n[8]));
        }
        rep.append('\n').append(bad).append('\n');
    }

    /** What each command of the corpus must do; the sentence itself read wrong by the assistant counts as wrong too. */
    static final Map<String, String> DOES = new HashMap<>();
    static {
        String[][] d = {{"app.open", "(?:OPEN_APP|Não encontrei um aplicativo chamado \"firefox).*"}, {"util.time", "Agora são.*"}, {"util.date", "Hoje é.*"}, {"util.calc", "O resultado é.*"},
            {"media.next", "MEDIA \\{action=next.*"}, {"media.play", "(?:MEDIA \\{action=play|Não tem nada pela metade).*"}, {"control.cancel", "Tudo bem.*"}, {"volume.up", "VOLUME \\{direction=up.*"},
            {"volume.set", "VOLUME \\{direction=set.*"}, {"volume.mute", "VOLUME \\{direction=mute.*"}, {"panel.settings", "SCREEN \\{screen=Ajustes.*"}};
        for (String[] x : d) DOES.put(x[0], x[1]);
    }

    private static boolean ran(String got) { return got.matches("(?s)(?:.*; )?[A-Z_]{4,}[ :{].*"); }
    private static String cut(String s) { return s.length() > 70 ? s.substring(0, 70) + "…" : s; }
}
