package tech.elonext.ai.voice;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.onnx.OnnxSession;

/**
 * The light detector of names with the files that go in the app, on the ONNX Runtime of the host (x86, not the phone).
 * The voices are synthetic (Kokoro, Apache-2.0) and did not train the classifier. Run with -Delx.ort=…
 */
class LightWakeSpotterIT {
    private static final File ASSETS = new File("../../app/src/main/assets/wake");

    private static OnnxSession model() throws IOException {
        Assumptions.assumeTrue(!System.getProperty("elx.ort", "").isEmpty(), "sem ONNX Runtime no computador");
        return OnnxSession.open(new File(ASSETS, "embed.onnx"), 1, true);
    }

    private static InputStream names() throws IOException { return new FileInputStream(new File(ASSETS, "names.bin")); }

    private static float[] wav(String name) throws IOException {
        try (InputStream in = LightWakeSpotterIT.class.getResourceAsStream("/wake/" + name + ".wav")) {
            byte[] b = in.readAllBytes();
            float[] x = new float[(b.length - 44) / 2];
            for (int i = 0; i < x.length; i++) x[i] = (short) (b[44 + 2 * i] & 255 | b[45 + 2 * i] << 8) / 32768f;
            return x;
        }
    }

    private static float[] join(float[]... parts) {
        int n = 0, at = 0;
        for (float[] p : parts) n += p.length;
        float[] out = new float[n];
        for (float[] p : parts) { System.arraycopy(p, 0, out, at, p.length); at += p.length; }
        return out;
    }

    private static List<WakeSpotter.Hit> hear(WakeSpotter s, float[] x, int chunk) {
        List<WakeSpotter.Hit> out = new ArrayList<>();
        for (int at = 0; at < x.length; at += chunk) {
            int n = Math.min(chunk, x.length - at);
            WakeSpotter.Hit h = s.feed(Arrays.copyOfRange(x, at, at + n), n);
            if (h != null) out.add(h);
        }
        return out;
    }

    @Test void sameNumbersAsTraining() throws IOException {
        Map<String, float[]> want = SpeechMelTest.expected();
        try (OnnxSession m = model()) {
            List<float[]> v = SpeechEmbedding.of(m, SpeechMelTest.sound());
            assertEquals(25, v.size());
            assertArrayEquals(want.get("som19"), v.get(19), 2e-2f);
            WakeHeads h;
            try (InputStream in = names()) { h = new WakeHeads(in); }
            float[][] ring = v.subList(10, 20).toArray(new float[0][]);
            assertArrayEquals(want.get("nomes"), h.ready.run(ring, 0), 2e-2f);
            assertArrayEquals(want.get("palavra"), h.describe(ring, 0), 2e-3f);
        }
    }

    @Test void hearsTheNameAndNotOtherSpeech() throws IOException {
        float[] quiet = new float[8000];
        try (LightWakeSpotter s = new LightWakeSpotter(model(), names(), Arrays.asList("Elonext", "jarvis"), Collections.emptyList())) {
            assertEquals(Arrays.asList("Elonext", "jarvis"), s.names());
            for (int chunk : new int[] {512, 1280, 3000}) {
                s.reset();
                float[] first = wav("elonext");
                List<WakeSpotter.Hit> l = hear(s, join(first, quiet, wav("fala"), quiet, wav("jarvis"), quiet), chunk);
                assertEquals(2, l.size(), l.toString());
                assertEquals("Elonext", l.get(0).name);
                assertTrue(Math.abs(l.get(0).endSample - first.length) < 6400, l.toString());
                assertEquals("jarvis", l.get(1).name);
            }
        }
    }

    /** The four names the app brings, together, as they are after an update: one hit for each, none for other speech. */
    @Test void hearsItAmongTheReadyNames() throws IOException {
        List<String> ready;
        try (InputStream in = names()) { ready = LightWakeSpotter.readyNames(in); }
        for (String n : new String[] {"Elonext", "Jarvis", "Assistente", "IT"}) assertTrue(LightWakeSpotter.isReady(ready, n), n);
        assertFalse(LightWakeSpotter.isReady(ready, "Zeca"));
        float[] quiet = new float[8000];
        try (LightWakeSpotter s = new LightWakeSpotter(model(), names(), Arrays.asList("Jarvis", "IT"), Collections.emptyList())) {
            List<WakeSpotter.Hit> l = hear(s, join(quiet, wav("fala"), quiet, wav("it"), quiet), 512);
            assertEquals(1, l.size(), l.toString());
            assertEquals("IT", l.get(0).name);
        }
        // The owner's recordings add to the ready name: what only they hear also wakes, under the same name.
        WakeExamples mine;
        try (LightWakeSpotter s = new LightWakeSpotter(model(), names(), Collections.singletonList("Elonext"), Collections.emptyList())) {
            mine = s.learn("IT", Arrays.asList(join(quiet, wav("zeca1"), quiet), join(quiet, wav("zeca2"), quiet), join(quiet, wav("zeca3"), quiet)));
        }
        try (LightWakeSpotter s = new LightWakeSpotter(model(), names(), Arrays.asList("Jarvis", "IT"), Collections.singletonList(mine))) {
            assertEquals(Arrays.asList("Jarvis", "IT"), s.names());
            List<WakeSpotter.Hit> l = hear(s, join(quiet, wav("fala"), quiet, wav("it"), quiet, quiet, wav("zeca4"), quiet), 512);
            assertEquals(2, l.size(), l.toString());
            for (WakeSpotter.Hit h : l) assertEquals("IT", h.name);
        }
    }

    @Test void learnsANameFromThreeRecordings() throws IOException {
        float[] quiet = new float[8000];
        WakeExamples mine;
        try (LightWakeSpotter s = new LightWakeSpotter(model(), names(), Collections.singletonList("Elonext"), Collections.emptyList())) {
            mine = s.learn("Zeca", Arrays.asList(join(quiet, wav("zeca1"), quiet), join(quiet, wav("zeca2"), quiet), join(quiet, wav("zeca3"), quiet)));
            assertThrows(IllegalArgumentException.class, () -> s.learn("Zeca", Arrays.asList(join(quiet, wav("zeca1"), quiet), join(quiet, wav("elonext"), quiet), join(quiet, wav("fala"), quiet))));
            assertThrows(IllegalArgumentException.class, () -> s.learn("Zeca", Arrays.asList(quiet, quiet, quiet)));
        }
        mine = new WakeExamples(mine.name, mine.numbers());
        try (LightWakeSpotter s = new LightWakeSpotter(model(), names(), Collections.singletonList("Zeca"), Collections.singletonList(mine))) {
            List<WakeSpotter.Hit> l = hear(s, join(quiet, wav("fala"), quiet, wav("zeca4"), quiet), 512);
            assertEquals(1, l.size(), l.toString());
            assertEquals("Zeca", l.get(0).name);
            long t = System.nanoTime();
            hear(s, new float[16000 * 30], 512);
            System.out.printf("LightWakeSpotterIT custo no computador: %.4f s por segundo de som%n", (System.nanoTime() - t) / 30e9);
        }
    }

    @Test void refusesAnotherNameWithoutRecordings() throws IOException {
        try (OnnxSession m = model()) {
            assertThrows(IllegalArgumentException.class, () -> new LightWakeSpotter(m, names(), Collections.singletonList("Zeca"), Collections.emptyList()));
        }
    }
}
