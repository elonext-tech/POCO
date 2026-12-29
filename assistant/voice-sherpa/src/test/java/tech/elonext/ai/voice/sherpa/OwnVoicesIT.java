package tech.elonext.ai.voice.sherpa;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.voice.*;

import java.io.*;
import java.nio.*;
import java.nio.file.Files;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TITAN and NOVA as the app speaks them: same engine, same planner, two different speakers, understood by the app's own
 * recognizer. Measured on this computer: it proves neither speed on the phone nor naturalness, which only a listener judges.
 */
class OwnVoicesIT {
    /** A mesma prova serve à voz do APK: -Delx.tts=supertonic-3-compacto.d */
    static final String VOICE = System.getProperty("elx.tts", "supertonic-3-int8.d");
    static final String[] PHRASES = {"Olá! Posso organizar a sua agenda. O que você precisa?", "Já entendi. Vou executar a tarefa e aviso quando terminar.",
        "Encontrei um compromisso amanhã às oito e meia.", "Antes de enviar a mensagem, você confirma?", "Não consegui abrir o aplicativo. Quer tentar de novo?",
        "Você pode me interromper quando quiser."};

    @Test
    void titanAndNovaSpeakPortugueseThatTheAppItselfUnderstands() throws IOException {
        String m = System.getProperty("elx.voice", "");
        Assumptions.assumeTrue(!m.isEmpty() && !System.getProperty("sherpa_onnx.native.path", "").isEmpty() && new File(m, VOICE).isDirectory(), "modelos de voz ausentes");
        File models = new File(m), out = new File("build/reports/voice/perfis");
        out.mkdirs();
        SpeechPlanner planner = new SpeechPlanner(new Pronunciation());
        StringBuilder report = new StringBuilder();
        try (SpeechEngines.Synthesizer tts = SherpaVoice.supertonic(new File(models, VOICE), 2);
             SpeechEngines.Recognizer asr = SherpaVoice.parakeet(new File(models, "parakeet-tdt-0.6b-v3-int8.d"), 2)) {
            for (VoiceProfile p : new VoiceProfile[] {VoiceProfile.TITAN, VoiceProfile.NOVA}) {
                int errors = 0, words = 0; long first = 0, synth = 0, audio = 0;
                List<float[]> all = new ArrayList<>();
                for (String t : PHRASES) {
                    List<float[]> said = new ArrayList<>();
                    for (SpeechPlanner.Chunk c : planner.plan(t)) {
                        long t0 = System.nanoTime();
                        float[] pcm = tts.synthesize(c.text, p.speaker(tts.id()), c.speedFactor);
                        long ms = (System.nanoTime() - t0) / 1_000_000;
                        if (first == 0) first = ms;
                        synth += ms; audio += pcm.length * 1000L / tts.sampleRate();
                        assertTrue(pcm.length > tts.sampleRate() / 4, p + " ficou mudo em: " + c.text);
                        said.add(pcm); said.add(new float[tts.sampleRate() * c.pauseAfterMs / 1000]);
                    }
                    float[] one = join(said);
                    all.add(one); all.add(new float[tts.sampleRate() / 5]);
                    String heard = asr.transcribe(Wav.resample(one, tts.sampleRate(), 16000), 16000);
                    String[] want = plain(t), got = plain(heard);
                    errors += distance(want, got); words += want.length;
                    if (distance(want, got) > 0) report.append(p).append(" | ").append(t).append(" | ").append(heard).append('\n');
                }
                wav(new File(out, "ELONEXT_" + p + "_motor.wav"), join(all), tts.sampleRate());
                report.append(p).append(": palavras erradas ").append(errors).append(" de ").append(words).append(", primeira frase ").append(first).append(" ms, síntese ").append(synth).append(" ms para ").append(audio).append(" ms de áudio\n");
                assertTrue(errors * 10 <= words, report.toString());
            }
        }
        System.out.print(report);
        Files.write(new File(out, "medida.txt").toPath(), report.toString().getBytes("UTF-8"));
    }

    static String[] plain(String t) { return java.text.Normalizer.normalize(t.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").replaceAll("[^a-z0-9 ]+", " ").trim().split(" +"); }

    static int distance(String[] a, String[] b) {
        int[] d = new int[b.length + 1];
        for (int j = 0; j <= b.length; j++) d[j] = j;
        for (int i = 1; i <= a.length; i++) {
            int last = d[0]; d[0] = i;
            for (int j = 1; j <= b.length; j++) { int keep = d[j]; d[j] = Math.min(Math.min(d[j], d[j - 1]) + 1, last + (a[i - 1].equals(b[j - 1]) ? 0 : 1)); last = keep; }
        }
        return d[b.length];
    }

    static float[] join(List<float[]> parts) {
        int n = 0, at = 0;
        for (float[] p : parts) n += p.length;
        float[] all = new float[n];
        for (float[] p : parts) { System.arraycopy(p, 0, all, at, p.length); at += p.length; }
        return all;
    }

    static void wav(File f, float[] pcm, int rate) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(44 + pcm.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes("US-ASCII")).putInt(36 + pcm.length * 2).put("WAVEfmt ".getBytes("US-ASCII")).putInt(16).putShort((short) 1).putShort((short) 1)
            .putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16).put("data".getBytes("US-ASCII")).putInt(pcm.length * 2);
        for (float x : pcm) b.putShort((short) Math.round(Math.max(-1, Math.min(1, x)) * 32767));
        Files.write(f.toPath(), b.array());
    }
}
