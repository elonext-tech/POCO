package tech.elonext.ai.voice.sherpa;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.voice.*;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Real neural TTS (Piper pt_BR faber, Kokoro pt-br voices) measured on the host: synthesis speed and an
 * intelligibility proxy (the synthesized audio recognized back by Parakeet; this measures clarity, not
 * naturalness, which only a listener can judge: samples are written for that). The same synthesized
 * audio drives the wake word end to end and a speaker-separation check (voices are synthetic speakers).
 */
class SpeechIT {
    static File models, out;
    static final String[] SENTENCES = {
            "Bom dia! Hoje a previsão é de sol com algumas nuvens à tarde.",
            "Seu lembrete de tomar o remédio está marcado para as oito da noite.",
            "Encontrei três documentos sobre o contrato de aluguel na sua biblioteca.",
            "Não tenho essa informação na memória. Quer que eu anote para depois?",
            "A reunião com a equipe foi transferida para quinta-feira de manhã.",
            "Desculpe, não entendi o nome do contato. Pode repetir, por favor?",
            "Desliguei o modo econômico porque o aparelho está carregando.",
            "O cachorro Thor tem consulta no veterinário na semana que vem.",
            "Posso ler o resumo agora ou prefere que eu envie para a tela?",
            "Pronto. A lista de compras tem pão, leite, café e frutas.",
            "A temperatura do processador subiu, então reduzi o modelo para economizar energia.",
            "Entendi. Vou lembrar que você prefere respostas curtas pela manhã."};

    @BeforeAll
    static void setup() {
        String m = System.getProperty("elx.voice", "");
        Assumptions.assumeTrue(!m.isEmpty() && !System.getProperty("sherpa_onnx.native.path", "").isEmpty(), "modelos de voz ausentes");
        models = new File(m);
        out = new File("build/reports/voice/tts"); out.mkdirs();
    }

    static final class Voice { final String label; final SpeechEngines.Synthesizer tts; final int sid; Voice(String l, SpeechEngines.Synthesizer t, int s) { label = l; tts = t; sid = s; } }

    static List<Voice> voices(SpeechEngines.Synthesizer piper, SpeechEngines.Synthesizer kokoro) {
        return Arrays.asList(new Voice("piper-cadu", piper, 0), new Voice("kokoro-pf_dora", kokoro, 42),
                new Voice("kokoro-pm_alex", kokoro, 43), new Voice("kokoro-pm_santa", kokoro, 44));
    }

    @Test
    void neuralVoicesSpeedIntelligibilityWakeWordAndSpeakers() throws IOException {
        Pronunciation pronunciation = new Pronunciation();
        SpeechPlanner planner = new SpeechPlanner(pronunciation);
        StringBuilder report = new StringBuilder("# TTS neural no host x86_64 (4 threads)\n\n| Voz | RTF síntese | 1ª frase (ms) | WER da volta pelo Parakeet |\n|---|---|---|---|\n");
        try (SpeechEngines.Synthesizer piper = SherpaVoice.piper(new File(models, "piper-pt-br-cadu-medium.d"), new File(models, "espeak-ng-data-pt.d"), 4);
             SpeechEngines.Synthesizer kokoro = SherpaVoice.kokoro(new File(models, "kokoro-82m-int8-v1.0.d"), new File(models, "espeak-ng-data-pt.d"), 4);
             SpeechEngines.Recognizer asr = SherpaVoice.parakeet(new File(models, "parakeet-tdt-0.6b-v3-int8.d"), 4);
             SpeechEngines.Vad vad = SherpaVoice.silero(new File(models, "silero-vad-v5.bin"), 1);
             SpeechEngines.SpeakerEmbedder spk = SherpaVoice.speaker(new File(models, "campplus-sv-en-16k.d"), 2)) {
            Map<String, List<float[]>> embeddings = new LinkedHashMap<>();
            Map<String, Double> wers = new LinkedHashMap<>();
            StringBuilder transcripts = new StringBuilder("\n## Frases com erro na volta pelo reconhecedor\n\n");
            for (Voice v : voices(piper, kokoro)) {
                long synthMs = 0, audioMs = 0, firstMs = -1; int edits = 0, words = 0;
                List<float[]> emb = new ArrayList<>();
                for (int i = 0; i < SENTENCES.length; i++) {
                    // Every planned chunk is spoken, joined by its planned pause, as SpeechOutput plays it.
                    List<float[]> parts = new ArrayList<>();
                    for (SpeechPlanner.Chunk c : planner.plan(SENTENCES[i])) {
                        long t0 = System.nanoTime();
                        float[] part = v.tts.synthesize(c.text, v.sid, 1.0f);
                        long ms = (System.nanoTime() - t0) / 1_000_000;
                        if (firstMs < 0) firstMs = ms;
                        synthMs += ms;
                        parts.add(part);
                        parts.add(new float[c.pauseAfterMs * v.tts.sampleRate() / 1000]);
                    }
                    float[] pcm = concat(parts);
                    audioMs += pcm.length * 1000L / v.tts.sampleRate();
                    float[] a16 = Wav.resample(pcm, v.tts.sampleRate(), 16000);
                    String heard = asr.transcribe(a16, 16000);
                    int[] e = Wer.edits(SENTENCES[i], heard);
                    edits += e[0]; words += e[1];
                    if (e[0] > 0) transcripts.append("- ").append(v.label).append(": \"").append(SENTENCES[i]).append("\" → \"").append(heard).append("\"\n");
                    emb.add(spk.embed(a16, 16000));
                    if (i < 2) Files.write(new File(out, v.label + "-" + i + ".wav").toPath(), Wav.write16(pcm, v.tts.sampleRate()));
                }
                embeddings.put(v.label, emb);
                double wer = (double) edits / words;
                wers.put(v.label, wer);
                String line = String.format(Locale.ROOT, "| %s | %.3f | %d | %.1f%% |", v.label, synthMs / (double) audioMs, firstMs, 100 * wer);
                System.out.println(line);
                report.append(line).append('\n');
            }
            report.append(transcripts);
            System.out.print(transcripts);
            for (double w : wers.values()) assertTrue(w < 0.15, "inteligibilidade " + wers);

            // Wake word end to end: synthesized "Elonext, <comando>" through the whole listener in WAKE mode.
            String[] calls = {"Elonext, que horas são?", "Elonext, apaga a luz da sala.", "Ei Elonext, qual é a minha agenda de amanhã?"};
            int hits = 0, commandsOk = 0, total = 0;
            report.append("\n## Palavra de ativação (áudio sintetizado, ponta a ponta)\n\n");
            for (Voice v : voices(piper, kokoro)) for (String call : calls) {
                total++;
                // The synthetic speaker says the name as the product's own voice does (same pronunciation dictionary).
                float[] a = Wav.resample(v.tts.synthesize(pronunciation.normalize(call), v.sid, 1.0f), v.tts.sampleRate(), 16000);
                List<String> turns = new ArrayList<>();
                List<String> heard = new ArrayList<>();
                Endpointer.Config cfg = new Endpointer.Config();
                vad.reset();
                Listener l = new Listener(vad, asr, new FrontEnd(0), new Endpointer(cfg, 512, 16000), WakeWord.defaults(), new VoiceDiagnostics(),
                        new Listener.Sink() {
                            public void onTurn(String t, VoiceDiagnostics.Turn d) { turns.add(t); heard.add(d.text); }
                            public void onIgnored(VoiceDiagnostics.Turn d) { heard.add(d.text); }
                        }, () -> 0L, cfg);
                float[] padded = new float[a.length + 48000];
                System.arraycopy(a, 0, padded, 8000, a.length);
                l.feed(padded, 0, padded.length);
                boolean woke = l.mode() == Listener.Mode.SESSION;
                if (woke) hits++;
                String expect = call.substring(call.indexOf(',') + 1).trim();
                if (!turns.isEmpty() && Wer.edits(expect, turns.get(0))[0] <= 1) commandsOk++;
                report.append("- ").append(v.label).append(": \"").append(call).append("\" → ouvido \"").append(String.join(" | ", heard))
                        .append("\" → ").append(woke ? "ativou" : "NÃO ativou").append(turns.isEmpty() ? "" : ", comando \"" + turns.get(0) + "\"").append('\n');
            }
            report.append(String.format(Locale.ROOT, "\nAtivações: %d/%d; comando correto: %d/%d\n", hits, total, commandsOk, total));
            System.out.println("wake " + hits + "/" + total + " comandos " + commandsOk);

            // Speaker separation on synthetic speakers: enroll 4 sentences, score the other 8.
            double minGenuine = 1, maxImpostor = -1;
            for (Map.Entry<String, List<float[]>> owner : embeddings.entrySet()) {
                SpeakerGate g = new SpeakerGate(0.5);
                for (int i = 0; i < 4; i++) g.enroll(owner.getValue().get(i));
                for (Map.Entry<String, List<float[]>> other : embeddings.entrySet())
                    for (int i = 4; i < other.getValue().size(); i++) {
                        double s = g.score(other.getValue().get(i));
                        if (other.getKey().equals(owner.getKey())) minGenuine = Math.min(minGenuine, s); else maxImpostor = Math.max(maxImpostor, s);
                    }
            }
            String sep = String.format(Locale.ROOT, "\n## Locutor (CAM++, vozes sintéticas como locutores)\n\nmenor escore do próprio locutor %.3f; maior escore de outro locutor %.3f\n", minGenuine, maxImpostor);
            System.out.print(sep);
            report.append(sep);
            Files.write(new File("build/reports/voice/tts.md").toPath(), report.toString().getBytes(StandardCharsets.UTF_8));
            assertTrue(hits >= total - 1, "ativações " + hits + "/" + total);
            assertTrue(minGenuine > maxImpostor, "locutores não separados");
        }
    }

    /**
     * Semantic turn-taking with the real detector and recognizer: a sentence that stops on an open word
     * ("Me lembra de") and resumes after a 900 ms pause must reach the assistant as one turn, while a
     * complete sentence followed by the same pause is answered at once (two turns). Speech is synthesized
     * by the voices the packs install (Cadu, light; Kokoro), so the pause is a real silence between two real utterances.
     * Until 0.8.0 only Faber spoke here and the "dentista" case failed about half of the time: its samples vary and
     * swallow the start of short sentences ("a gente está"), which the recognizer transcribed faithfully. The
     * criterion (one turn, at most one wrong word) is the same; every voice must meet it.
     */
    @Test
    void unfinishedSentenceIsJoinedAcrossAPauseWithRealModels() throws IOException {
        File esp = new File(models, "espeak-ng-data-pt.d");
        try (SpeechEngines.Synthesizer cadu = SherpaVoice.piper(new File(models, "piper-pt-br-cadu-medium.d"), esp, 4);
             SpeechEngines.Synthesizer kokoro = SherpaVoice.kokoro(new File(models, "kokoro-82m-int8-v1.0.d"), esp, 4);
             SpeechEngines.Recognizer asr = SherpaVoice.parakeet(new File(models, "parakeet-tdt-0.6b-v3-int8.d"), 4);
             SpeechEngines.Vad vad = SherpaVoice.silero(new File(models, "silero-vad-v5.bin"), 1)) {
            String[][] cases = {
                    {"Me lembra de", "comprar pão amanhã cedo.", "1"},
                    {"Anota que eu preciso ligar para o", "dentista na segunda-feira.", "1"},
                    {"Que horas são?", "Me lembra de comprar pão.", "2"}};
            StringBuilder report = new StringBuilder("\n## Fim de turno semântico (Silero + Parakeet reais, pausa de 900 ms)\n\n");
            int ok = 0, total = 0;
            for (Voice v : Arrays.asList(new Voice("cadu", cadu, 0), new Voice("dora", kokoro, 42), new Voice("alex", kokoro, 43))) for (String[] c : cases) {
                total++;
                float[] a = Wav.resample(v.tts.synthesize(c[0], v.sid, 1.0f), v.tts.sampleRate(), 16000);
                float[] b = Wav.resample(v.tts.synthesize(c[1], v.sid, 1.0f), v.tts.sampleRate(), 16000);
                int pause = 16000 * 9 / 10, lead = 8000, tail = 48000;
                float[] x = new float[lead + a.length + pause + b.length + tail];
                System.arraycopy(a, 0, x, lead, a.length);
                System.arraycopy(b, 0, x, lead + a.length + pause, b.length);
                List<String> turns = new ArrayList<>();
                List<Integer> held = new ArrayList<>();
                Endpointer.Config cfg = new Endpointer.Config();
                vad.reset();
                Listener l = new Listener(vad, asr, new FrontEnd(0), new Endpointer(cfg, 512, 16000), WakeWord.defaults(), new VoiceDiagnostics(),
                        new Listener.Sink() { public void onTurn(String t, VoiceDiagnostics.Turn d) { turns.add(t); held.add(d.heldMs); } }, () -> 0L, cfg);
                l.startSession();
                l.feed(x, 0, x.length);
                boolean pass = turns.size() == Integer.parseInt(c[2]);
                if (pass && turns.size() == 1) pass = Wer.edits(c[0] + " " + c[1], turns.get(0))[0] <= 1;
                if (pass) ok++;
                report.append("- ").append(v.label).append(": \"").append(c[0]).append("\" + pausa + \"").append(c[1]).append("\" → ").append(turns.size()).append(" turno(s): ")
                        .append(turns).append(", espera extra ").append(held).append(" ms").append(pass ? "" : " **FALHOU**").append('\n');
            }
            System.out.print(report);
            File r = new File("build/reports/voice/turn-taking.md");
            r.getParentFile().mkdirs();
            Files.write(r.toPath(), report.toString().getBytes(StandardCharsets.UTF_8));
            assertEquals(total, ok, report.toString());
        }
    }

    /**
     * No text may stop the process: symbols without a Portuguese name crashed the phonemizer with the
     * Portuguese-only data the app installs. Known triggers first, then random mixes with a fixed seed.
     */
    @Test
    void noTextStopsTheVoice() throws IOException {
        String[] known = {"...a casa", "... a", "— casa", "• casa", "🙂", "🙂 casa", "x² + y²", "", " ", "日本", "Привет", "½ xícara → 120 ml", "“ok” ™ ©", "a\u0301", "\u200b", "@juni #1 *a* _b_ ~c~ |d| {e} [f] <g> \\h ^i `j`"};
        String mix = "abcçãéô ,.;:!?'\"()-–—…•·→²³½ºª°€$%&*/\\@#+=<>[]{}|~^_`´¨😀👍日жλ019 ABZ\n\t";
        int[] cps = mix.codePoints().toArray();
        java.util.Random rnd = new java.util.Random(42);
        List<String> all = new ArrayList<>(Arrays.asList(known));
        for (int i = 0; i < 400; i++) {
            StringBuilder b = new StringBuilder();
            for (int k = 1 + rnd.nextInt(14); k > 0; k--) b.appendCodePoint(cps[rnd.nextInt(cps.length)]);
            all.add(b.toString());
        }
        File esp = new File(models, "espeak-ng-data-pt.d");
        try (SpeechEngines.Synthesizer piper = SherpaVoice.piper(new File(models, "piper-pt-br-cadu-medium.d"), esp, 4)) {
            for (String s : all) assertNotNull(piper.synthesize(s, 0, 1f), s);
        }
        try (SpeechEngines.Synthesizer kokoro = SherpaVoice.kokoro(new File(models, "kokoro-82m-int8-v1.0.d"), esp, 4)) {
            for (String s : all.subList(0, known.length + 40)) assertNotNull(kokoro.synthesize(s, 42, 1f), s);
        }
    }

    /** The 13 sample recordings published with the model, through the product's own wording (module 61). Small set: not an accuracy figure. */
    @Test
    void ambientSoundsAreNamed() throws IOException {
        File samples = new File(models, "sounds-samples");
        Assumptions.assumeTrue(samples.isDirectory() && new File(models, "sounds-ced-tiny-int8.d").isDirectory(), "modelo de sons ausente");
        String[][] expect = {{"1", "um gato"}, {"2", "um assobio"}, {"3", "alguém cantando"}, {"4", "uma risada"}, {"5", "um estalo de dedos"}, {"6", "um choro de bebê"},
                {"7", "um alarme de fumaça ou de incêndio"}, {"8", "uma sirene"}, {"9", "uma sirene"}, {"10", "água correndo"}, {"11", "um gato"}, {"12", "um cachorro"}, {"13", "um porco"}};
        StringBuilder report = new StringBuilder("# Sons do ambiente (CED tiny int8, host)\n\n");
        List<String> wrong = new ArrayList<>();
        long ms = 0;
        try (SpeechEngines.SoundTagger t = SherpaVoice.sounds(new File(models, "sounds-ced-tiny-int8.d"), 2)) {
            for (String[] e : expect) {
                Wav.Audio a;
                try (java.io.InputStream in = Files.newInputStream(new File(samples, e[0] + ".wav").toPath())) { a = Wav.read(in); }
                float[] x = Wav.resample(a.samples, a.sampleRate, 16000);
                long t0 = System.nanoTime();
                String said = AmbientSounds.describe(t.tag(x, 16000), Levels.rmsDb(x));
                ms += (System.nanoTime() - t0) / 1_000_000;
                report.append("- ").append(e[0]).append(": ").append(said).append('\n');
                if (!said.contains(e[1])) wrong.add(e[0] + ": " + said);
            }
        }
        report.append("\n").append(expect.length - wrong.size()).append('/').append(expect.length).append(", ").append(ms / expect.length).append(" ms por gravação\n");
        System.out.print(report);
        File r = new File("build/reports/voice/sounds.md"); r.getParentFile().mkdirs();
        Files.write(r.toPath(), report.toString().getBytes(StandardCharsets.UTF_8));
        assertEquals(Collections.emptyList(), wrong);
    }

    static long rssMb() throws IOException {
        for (String l : Files.readAllLines(new File("/proc/self/status").toPath()))
            if (l.startsWith("VmRSS:")) return Long.parseLong(l.replaceAll("\\D+", "")) / 1024;
        return -1;
    }

    interface Loader { AutoCloseable load() throws Exception; }

    /** Native memory each engine adds once loaded and used once (process RSS delta on the host). */
    @Test
    void residentMemoryOfEachEngine() throws Exception {
        Assumptions.assumeTrue(new File("/proc/self/status").isFile());
        float[] speech = new float[16000 * 5];
        for (int i = 0; i < speech.length; i++) speech[i] = (float) (0.1 * Math.sin(i * 0.07) * Math.sin(i * 0.0009));
        File esp = new File(models, "espeak-ng-data-pt.d");
        Map<String, Loader> engines = new LinkedHashMap<>();
        engines.put("silero-vad-v5", () -> { SpeechEngines.Vad v = SherpaVoice.silero(new File(models, "silero-vad-v5.bin"), 1); v.speechProbability(Arrays.copyOf(speech, 512)); return v; });
        engines.put("parakeet-tdt-0.6b-v3-int8", () -> { SpeechEngines.Recognizer r = SherpaVoice.parakeet(new File(models, "parakeet-tdt-0.6b-v3-int8.d"), 4); r.transcribe(speech, 16000); return r; });
        engines.put("whisper-base-int8", () -> { SpeechEngines.Recognizer r = SherpaVoice.whisper(new File(models, "whisper-base-int8.d"), 4); r.transcribe(speech, 16000); return r; });
        engines.put("piper-pt-br-cadu-medium", () -> { SpeechEngines.Synthesizer t = SherpaVoice.piper(new File(models, "piper-pt-br-cadu-medium.d"), esp, 4); t.synthesize(SENTENCES[0], 0, 1f); return t; });
        engines.put("kokoro-82m-int8-v1.0", () -> { SpeechEngines.Synthesizer t = SherpaVoice.kokoro(new File(models, "kokoro-82m-int8-v1.0.d"), esp, 4); t.synthesize(SENTENCES[0], 42, 1f); return t; });
        engines.put("campplus-sv-en-16k", () -> { SpeechEngines.SpeakerEmbedder e = SherpaVoice.speaker(new File(models, "campplus-sv-en-16k.d"), 2); e.embed(speech, 16000); return e; });
        StringBuilder r = new StringBuilder("\n## Memória residente por motor (delta de RSS do processo no host, após 1 uso)\n\n");
        for (Map.Entry<String, Loader> e : engines.entrySet()) {
            System.gc();
            long before = rssMb();
            AutoCloseable eng = e.getValue().load();
            long after = rssMb();
            eng.close();
            System.gc();
            long released = rssMb();
            String line = String.format(Locale.ROOT, "- %s: +%d MB carregado; após liberar, %+d MB em relação ao início", e.getKey(), after - before, released - before);
            System.out.println(line);
            r.append(line).append('\n');
        }
        Files.write(new File("build/reports/voice/memory.md").toPath(), r.toString().getBytes(StandardCharsets.UTF_8));
    }

    static float[] concat(List<float[]> parts) {
        int n = 0;
        for (float[] p : parts) n += p.length;
        float[] out = new float[n];
        int o = 0;
        for (float[] p : parts) { System.arraycopy(p, 0, out, o, p.length); o += p.length; }
        return out;
    }
}
