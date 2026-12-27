package tech.elonext.ai.onnx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.scene.Hand;
import tech.elonext.ai.vision.scene.HandFinder;
import tech.elonext.ai.vision.scene.HandSign;

/**
 * Hand signs with the real palm and hand models on the host (x86, not the phone). Pictures: MediaPipe's own test photos
 * (a handful) and "Rock Paper Scissors" (Laurence Moroney, CC BY 4.0), 372 computer-rendered hands, the fists all seen from behind: they check the
 * geometry with many skin tones and poses, they are not photos from the phone's camera.
 */
class GesturesIT {
    static HandSign best(HandFinder f, RgbImage img) throws IOException {
        List<Hand> l = f.find(img, 2);
        return l.isEmpty() ? null : HandSign.of(l.get(0));
    }

    @Test void photosOfClearSigns() throws IOException {
        File dir = SeeFiles.images("misc");
        try (OnnxSession palm = OnnxSession.open(SeeFiles.model("palm.onnx"), 2, false); OnnxSession hand = OnnxSession.open(SeeFiles.model("hand.onnx"), 2, false)) {
            HandFinder f = new HandFinder(palm, hand);
            Object[][] want = {{"a_thumb_up.jpg", HandSign.THUMB_UP}, {"victory.jpg", HandSign.TWO}, {"a_fist.jpg", HandSign.FIST}, {"pointing_up.jpg", HandSign.NONE},
                {"a_left_hands.jpg", HandSign.OPEN}, {"a_right_hands.jpg", HandSign.OPEN}, {"a_woman_hands.jpg", HandSign.OPEN}, {"dog.jpg", null}, {"a_burger.jpg", null}};
            StringBuilder sb = new StringBuilder("GesturesIT fotos:");
            int ok = 0;
            for (Object[] w : want) {
                List<Hand> l = f.find(SeeFiles.load(new File(dir, (String) w[0])), 2);
                HandSign got = l.isEmpty() ? null : HandSign.of(l.get(0));
                if (got == w[1]) ok++;
                sb.append(' ').append(w[0]).append('=').append(l.size()).append(" mãos,").append(got).append(got == w[1] ? ";" : " (esperado " + w[1] + ");");
            }
            System.out.println(sb);
            assertEquals(want.length, ok, sb.toString());
        }
    }

    @Test void renderedHands() throws IOException {
        File root = SeeFiles.images("rps/rps-test-set");
        double before = SeeFiles.rssMb();
        try (OnnxSession palm = OnnxSession.open(SeeFiles.model("palm.onnx"), 2, false); OnnxSession hand = OnnxSession.open(SeeFiles.model("hand.onnx"), 2, false)) {
            HandFinder f = new HandFinder(palm, hand);
            double ms = 0;
            int n = 0, wrongSign = 0;
            StringBuilder sb = new StringBuilder();
            Object[][] want = {{"paper", HandSign.OPEN}, {"rock", HandSign.FIST}, {"scissors", HandSign.TWO}};
            for (Object[] w : want) {
                Map<HandSign, Integer> got = new EnumMap<>(HandSign.class);
                int none = 0;
                File[] files = new File(root, (String) w[0]).listFiles((d, x) -> x.endsWith(".png"));
                Arrays.sort(files);
                for (File file : files) {
                    RgbImage img = SeeFiles.load(file);
                    // The rendered hand fills the frame; the camera shows it with room around, so it is set on a wider white one.
                    int[] p = new int[600 * 600];
                    Arrays.fill(p, 0xFFFFFFFF);
                    for (int y = 0; y < img.height; y++) System.arraycopy(img.argb, y * img.width, p, (150 + y) * 600 + 150, img.width);
                    RgbImage wide = new RgbImage(600, 600, p);
                    long t = System.nanoTime();
                    HandSign s = best(f, wide);
                    ms += (System.nanoTime() - t) / 1e6; n++;
                    if (s == null) none++; else got.merge(s, 1, Integer::sum);
                    if (s != null && s != HandSign.NONE && s != w[1]) wrongSign++;
                }
                sb.append(String.format(Locale.ROOT, " %s → %s, sem mão %d (de %d);", w[0], got, none, files.length));
                if (w[1] != HandSign.FIST) assertTrue(got.getOrDefault(w[1], 0) * 2 > files.length, sb.toString());   // a fist seen from behind is often "no sign": told, not hidden
            }
            System.out.printf(Locale.ROOT, "GesturesIT desenhadas:%s gesto trocado %d/%d; %.1f ms/quadro no host x86, 2 threads; memória ≈ %.0f MB%n", sb, wrongSign, n, ms / n, SeeFiles.rssMb() - before);
            assertTrue(wrongSign * 20 <= n, "gesto trocado em mais de 5 %");
        }
    }
}
