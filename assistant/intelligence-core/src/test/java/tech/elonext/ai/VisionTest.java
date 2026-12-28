package tech.elonext.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.vision.OcrEngine;
import tech.elonext.ai.vision.OcrPage;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.Tensor;
import tech.elonext.ai.vision.TensorModel;
import tech.elonext.ai.vision.TextDetector;
import tech.elonext.ai.vision.TextRecognizer;

/** The OCR rules around the models (pre/post-processing, decoding, batching, reading order) on the JVM. */
class VisionTest {

    /** A detector stand-in: its "probability map" is 1 inside the given rectangles (in model-input pixels). */
    static final class FakeDetector implements TensorModel {
        final int[][] rects;
        int calls;
        long[] lastShape;

        FakeDetector(int[]... rects) { this.rects = rects; }

        @Override public Tensor run(Tensor in) {
            calls++;
            lastShape = in.shape;
            int h = in.dim(2), w = in.dim(3);
            float[] p = new float[w * h];
            for (int[] r : rects) for (int y = r[1]; y < r[3]; y++) for (int x = r[0]; x < r[2]; x++) p[y * w + x] = 0.9f;
            return new Tensor(p, 1, 1, h, w);
        }

        @Override public void close() {}
    }

    /** A recognizer stand-in that "reads" each crop as the character whose class equals the crop width bucket. */
    static final class FakeRecognizer implements TensorModel {
        final List<long[]> shapes = new ArrayList<>();

        @Override public Tensor run(Tensor in) {
            shapes.add(in.shape);
            int b = in.dim(0), w = in.dim(3), steps = w / 8, classes = 5;
            float[] p = new float[b * steps * classes];
            for (int k = 0; k < b; k++) {
                for (int t = 0; t < steps; t++) {
                    // "a" "b" "b" blank "c": spells "abc" after CTC collapsing; repeated across the sequence.
                    int c = new int[] {1, 2, 2, 0, 3}[t % 5];
                    p[(k * steps + t) * classes + c] = 0.95f;
                }
            }
            return new Tensor(p, b, steps, classes);
        }

        @Override public void close() {}
    }

    @Test
    void detectorInputIsBoundedAndRoundedToMultiplesOf32() throws IOException {
        FakeDetector det = new FakeDetector();
        TextDetector.Settings s = new TextDetector.Settings();
        s.maxSide = 960;
        new TextDetector(det, s).detect(RgbImage.filled(2480, 3508, 0xFFFFFF));
        assertEquals(960, det.lastShape[2]);
        assertEquals(0, det.lastShape[3] % 32);
        assertTrue(det.lastShape[3] <= 960 && det.lastShape[3] >= 640, Arrays.toString(det.lastShape));
        // A tiny image is enlarged so its shortest side reaches the minimum.
        new TextDetector(det, s).detect(RgbImage.filled(200, 20, 0xFFFFFF));
        assertTrue(det.lastShape[2] >= 64, Arrays.toString(det.lastShape));
    }

    @Test
    void probabilityRegionsBecomeGrownBoxesInSourceCoordinates() throws IOException {
        // Two text kernels in a 320×320 map for a 640×640 image: boxes come back at twice the scale, unclipped.
        FakeDetector det = new FakeDetector(new int[] {40, 50, 200, 60}, new int[] {40, 120, 120, 130});
        TextDetector.Settings s = new TextDetector.Settings();
        s.maxSide = 320;
        List<TextDetector.Box> boxes = new TextDetector(det, s).detect(RgbImage.filled(640, 640, 0xFFFFFF));
        assertEquals(2, boxes.size());
        TextDetector.Box a = boxes.get(0), b = boxes.get(1);
        assertTrue(a.minY() < b.minY(), "ordem de cima para baixo");
        // Kernel 160×10 map pixels → 320×20 source; unclip grows each side by area·1.4/perimeter (≈6.6 map px).
        assertEquals(320 + 2 * 2 * 160 * 10 * 1.4 / (2 * 170), a.width(), 1.0);
        assertEquals(20 + 2 * 2 * 160 * 10 * 1.4 / (2 * 170), a.height(), 1.0);
        assertTrue(a.score > 0.45);
        // Boxes stay inside the image.
        for (TextDetector.Box x : boxes) assertTrue(x.minX() >= 0 && x.maxX() <= 640 && x.minY() >= 0 && x.maxY() <= 640);
    }

    @Test
    void ctcCollapsesRepeatsDropsBlanksAndUsesTheTrailingSpaceClass() throws IOException {
        List<String> chars = Arrays.asList("a", "b", "ç");
        // classes: 0 blank, 1 a, 2 b, 3 ç, 4 space. Sequence: a a blank a space ç ç b → "aa çb"
        int[] best = {1, 1, 0, 1, 4, 3, 3, 2};
        float[] p = new float[best.length * 5];
        for (int t = 0; t < best.length; t++) { p[t * 5 + best[t]] = 0.9f; p[t * 5 + (best[t] + 1) % 5] = 0.05f; }
        p[5 * 5 + 3] = 0.3f;   // one unsure "ç" step is still the best class of its step
        p[5 * 5] = 0.2f;
        // decode is package-private: reach it through a one-crop recognition with a fixed model output.
        TextRecognizer.Result r = new TextRecognizer(new TensorModel() {
            @Override public Tensor run(Tensor in) { return new Tensor(p, 1, best.length, 5); }
            @Override public void close() {}
        }, chars, 800, 4000).recognize(java.util.Collections.singletonList(RgbImage.filled(60, 20, 0))).get(0);
        assertEquals("aa çb", r.text);
        assertTrue(r.minCharConfidence < 0.9 && r.confidence > 0.5);
    }

    @Test
    void recognitionBatchesBySortedWidthWithinTheColumnBudget() throws IOException {
        FakeRecognizer m = new FakeRecognizer();
        TextRecognizer rec = new TextRecognizer(m, Arrays.asList("a", "b", "c", "d"), 1200, 1600);
        List<RgbImage> crops = new ArrayList<>();
        int[] widths = {500, 60, 1000, 90, 200};   // at height 24 → 1000, 120, 2000(capped 1200), 180, 400 px at height 48
        for (int w : widths) crops.add(RgbImage.filled(w, 24, 0xFFFFFF));
        List<TextRecognizer.Result> out = rec.recognize(crops);
        assertEquals(5, out.size());
        for (TextRecognizer.Result r : out) assertTrue(r.text.startsWith("abc"), r.text);
        long cols = 0;
        for (long[] s : m.shapes) {
            assertEquals(48, s[2]);
            assertTrue(s[3] >= 320 && s[3] <= 1200, Arrays.toString(s));
            assertTrue(s[0] == 1 || s[0] * s[3] <= 1600, "lote acima do orçamento: " + Arrays.toString(s));
            cols += s[0];
        }
        assertEquals(5, cols);
        assertTrue(m.shapes.size() >= 2 && m.shapes.size() <= 4, "lotes: " + m.shapes.size());
    }

    @Test
    void paddleDictionariesAreReadWithTheirYamlQuoting() {
        String yml = "PostProcess:\n  name: CTCLabelDecode\n  character_dict:\n  - '!'\n  - '\"'\n  - ''''\n  - $\n  - ç\n  - \"\\u00e3\"\nSomethingElse: 1\n";
        assertEquals(Arrays.asList("!", "\"", "'", "$", "ç", "ã"), TextRecognizer.dictionary(yml.getBytes(StandardCharsets.UTF_8)));
        assertEquals(Arrays.asList("a", "ã", "€"), TextRecognizer.dictionary("a\nã\r\n€\n".getBytes(StandardCharsets.UTF_8)));
    }

    static OcrPage.Line seg(String t, double x0, double y0, double x1, double y1) {
        return new OcrPage.Line(t, 0.99, 0.95, x0, y0, x1, y1, false);
    }

    @Test
    void twoColumnsAreReadColumnByColumnButFormRowsStayTogether() {
        List<OcrPage.Line> page = new ArrayList<>();
        page.add(seg("Título do relatório", 100, 40, 900, 80));
        for (int i = 0; i < 4; i++) {
            page.add(seg("esquerda " + i, 100, 150 + i * 40, 520, 180 + i * 40));
            page.add(seg("direita " + i, 600, 150 + i * 40, 1020, 180 + i * 40));
        }
        // A form below: short labels and values aligned in two narrow columns must be read row by row.
        page.add(seg("Nome:", 100, 400, 180, 430));
        page.add(seg("Maria", 300, 400, 380, 430));
        page.add(seg("Cidade:", 100, 440, 200, 470));
        page.add(seg("Recife", 300, 440, 390, 470));
        String text = new OcrPage(1100, 600, 0, tech.elonext.ai.vision.Layout.blocks(page)).text();
        assertTrue(text.indexOf("esquerda 3") < text.indexOf("direita 0"), text);
        assertTrue(text.indexOf("Título") < text.indexOf("esquerda 0"), text);
        assertTrue(text.contains("Nome: Maria\nCidade: Recife"), text);
    }

    @Test
    void uncertainLinesAreMarkedAndNoiseIsDropped() throws IOException {
        FakeDetector det = new FakeDetector(new int[] {20, 20, 300, 34}, new int[] {20, 60, 300, 74}, new int[] {20, 100, 300, 114});
        TextDetector.Settings ds = new TextDetector.Settings();
        ds.maxSide = 320;
        final float[] conf = {0.98f, 0.7f, 0.3f};
        final int[] call = {0};
        TensorModel rec = new TensorModel() {
            @Override public Tensor run(Tensor in) {
                int b = in.dim(0), steps = 4;
                float[] p = new float[b * steps * 3];
                for (int k = 0; k < b; k++) {
                    float c = conf[Math.min(2, call[0]++)];
                    for (int t = 0; t < steps; t++) { int cls = t % 2 == 0 ? 1 : 0; p[(k * steps + t) * 3 + cls] = c; }
                }
                return new Tensor(p, b, steps, 3);
            }
            @Override public void close() {}
        };
        OcrEngine ocr = new OcrEngine(new TextDetector(det, ds), new TextRecognizer(rec, Arrays.asList("x"), 1000, 1000), null, null, new OcrEngine.Options());
        OcrPage p = ocr.read(RgbImage.filled(320, 320, 0xFFFFFF));
        assertEquals(2, p.lines().size(), "a linha com confiança 0,3 é ruído");
        assertEquals(1, p.uncertainLines().size(), "a linha com 0,7 é mantida como incerta");
        assertFalse(p.lines().get(0).uncertain);
    }

    @Test
    void imagesRotateCropAndResizeWithoutLosingPixels() {
        int[] px = new int[6];
        for (int i = 0; i < 6; i++) px[i] = 0xFF000000 | i;
        RgbImage img = new RgbImage(3, 2, px);   // 0 1 2 / 3 4 5
        RgbImage r = img.rotate(1);              // 3 0 / 4 1 / 5 2
        assertEquals(2, r.width);
        assertEquals(3, r.height);
        assertEquals(3, r.pixel(0, 0) & 0xFF);
        assertEquals(2, r.pixel(1, 2) & 0xFF);
        assertEquals(img.argb[5], img.rotate(4).argb[5]);
        assertEquals(5, img.rotate(2).pixel(0, 0) & 0xFF);
        assertEquals(4, img.crop(1, 1, 5, 5).pixel(0, 0) & 0xFF);
        RgbImage big = RgbImage.filled(100, 40, 0x808080).resize(50, 20);
        assertEquals(0x80, big.pixel(25, 10) & 0xFF);
        assertEquals(0, big.lumaStdDev(), 1e-9);
    }
}
