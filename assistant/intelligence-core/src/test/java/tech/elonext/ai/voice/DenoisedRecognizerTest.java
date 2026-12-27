package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** T64: the optional denoiser stage hands the recognizer the denoised segment and closes both engines. */
class DenoisedRecognizerTest {
    static final class Rec implements SpeechEngines.Recognizer {
        float[] heard; boolean closed;
        public String id() { return "asr"; }
        public String transcribe(float[] pcm, int sr) { heard = pcm; return "ok"; }
        public void close() { closed = true; }
    }

    static final class Half implements SpeechEngines.Denoiser {
        final List<Integer> calls = new ArrayList<>(); boolean closed;
        public String id() { return "half"; }
        public float[] denoise(float[] pcm, int sr) {
            calls.add(sr);
            float[] y = new float[pcm.length];
            for (int i = 0; i < y.length; i++) y[i] = pcm[i] / 2;
            return y;
        }
        public void close() { closed = true; }
    }

    @Test void recognizerHearsTheDenoisedAudioAndBothAreClosed() {
        Rec asr = new Rec(); Half d = new Half();
        SpeechEngines.Recognizer r = SpeechEngines.denoised(asr, d);
        assertEquals("asr+half", r.id());
        assertEquals("ok", r.transcribe(new float[]{0.4f, -0.2f}, 16000));
        assertArrayEquals(new float[]{0.2f, -0.1f}, asr.heard, 1e-6f);
        assertEquals(1, d.calls.size());
        r.close();
        assertTrue(asr.closed && d.closed);
    }

    @Test void withoutDenoiserTheRecognizerIsUnchanged() {
        Rec asr = new Rec();
        assertSame(asr, SpeechEngines.denoised(asr, null));
    }

    /**
     * GTCRN raised the WER of Parakeet (docs/benchmarks/gtcrn-fleurs.md), so the app must keep it off: the switch is a
     * constant false, the only call is behind it, and no catalog or pack in the assets offers the model. The app module
     * has no unit tests, so its files are read as text.
     */
    @Test void theAppKeepsTheDenoiserOutOfRecognition() throws IOException {
        File main = new File("../app-android/src/main");
        assertTrue(main.isDirectory(), main.getAbsolutePath());
        List<File> files;
        try (Stream<java.nio.file.Path> w = Files.walk(main.toPath())) {
            files = w.map(java.nio.file.Path::toFile).filter(File::isFile).collect(Collectors.toList());
        }
        int calls = 0;
        for (File f : files) {
            if (f.getName().endsWith(".java")) {
                String src = read(f);
                calls += src.split("SherpaVoice\\.gtcrn\\(|SpeechEngines\\.denoised\\(", -1).length - 1;
            } else if (f.getName().matches(".*\\.(json|tsv|txt|xml|properties)")) {
                assertFalse(read(f).toLowerCase(java.util.Locale.ROOT).contains("gtcrn"), f + " offers the denoiser");
            }
        }
        String stack = read(new File(main, "java/tech/elonext/ai/app/VoiceStack.java"));
        assertTrue(stack.contains("static final boolean USE_DENOISER = false;"));
        assertTrue(stack.contains("final String den = USE_DENOISER ? installed(DENOISER) : null;"));
        int guard = stack.indexOf("if (den != null) {"), call = stack.indexOf("SpeechEngines.denoised(r, SherpaVoice.gtcrn(new File(den)");
        assertTrue(guard > 0 && call > guard && !stack.substring(guard, call).contains("}"), "the call must stay behind the switch");
        assertEquals(2, calls, "a second path to the denoiser");
    }

    private static String read(File f) throws IOException { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }
}
