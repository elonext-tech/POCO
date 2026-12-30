package tech.elonext.ai.voice;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The numbers Java computes from the sound are the ones the model was trained with in Python. */
public class SpeechMelTest {
    public static Map<String, float[]> expected() throws IOException {
        Map<String, float[]> out = new HashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(SpeechMelTest.class.getResourceAsStream("/voice/wake-parity.tsv"), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                if (l.startsWith("#")) continue;
                String[] p = l.split("[\t ]");
                float[] v = new float[p.length - 1];
                for (int i = 0; i < v.length; i++) v[i] = Float.parseFloat(p[i + 1]);
                out.put(p[0], v);
            }
        }
        return out;
    }

    /** The same sound made by export.py. */
    public static float[] sound() {
        float[] x = new float[32000];
        for (int i = 0; i < 24000; i++) x[i] = (float) (.2 * Math.sin(i * (.05 + i * 2e-6)) + .1 * Math.sin(i * (.31 - i * 3e-6)));
        return x;
    }

    @Test void sameAsTraining() throws IOException {
        Map<String, float[]> want = expected();
        float[] x = sound(), got = new float[32];
        SpeechMel mel = new SpeechMel();
        mel.frame(x, 50 * SpeechMel.HOP, got, 0);
        assertArrayEquals(want.get("mel50"), got, 1e-3f);
        mel.frame(x, 197 * SpeechMel.HOP, got, 0);
        assertArrayEquals(want.get("mel197"), got, 1e-3f);
    }
}
