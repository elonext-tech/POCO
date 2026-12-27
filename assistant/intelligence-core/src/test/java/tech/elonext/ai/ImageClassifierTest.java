package tech.elonext.ai;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.vision.ImageClassifier;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.Tensor;
import tech.elonext.ai.vision.TensorModel;
import tech.elonext.ai.vision.scene.PointedObject;
import tech.elonext.ai.vision.scene.Scene;
import tech.elonext.ai.vision.scene.SeenObject;

/** Capability 77: the dedicated classifier's rules (input, softmax, ImageNet → COCO map) and the combined decision. */
class ImageClassifierTest {
    static final int DOG = 16, CAT = 15, CUP = 41, TV = 62, CHIHUAHUA = 151, TABBY = 281, MUG = 504;
    static final int PLANE = ImageClassifier.SIZE * ImageClassifier.SIZE;

    static double[] probs(int... idAndPercent) {
        double[] p = new double[ImageClassifier.CLASSES];
        double left = 1;
        for (int i = 0; i < idAndPercent.length; i += 2) { p[idAndPercent[i]] = idAndPercent[i + 1] / 100.0; left -= p[idAndPercent[i]]; }
        p[0] += left;   // the rest on "tench", which names nothing
        return p;
    }

    static Scene.Item seen(int cls, double score) {
        return new Scene(Arrays.asList(new SeenObject(cls, (float) score, 200, 200, 600, 600)), 1000, 1000, false).items.get(0);
    }

    @Test void mapIsUnequivocal() {
        assertEquals("Chihuahua", ImageClassifier.englishName(CHIHUAHUA));
        for (int dog = 151; dog <= 268; dog++) assertEquals(DOG, ImageClassifier.cocoOf(dog), "every dog breed is a dog: " + dog);
        for (int cat = 281; cat <= 285; cat++) assertEquals(CAT, ImageClassifier.cocoOf(cat));
        assertEquals(CUP, ImageClassifier.cocoOf(MUG));
        // Not one COCO class, or not the same thing: never named.
        for (int none : new int[] {0, 269 /* timber wolf */, 286 /* cougar */, 717 /* pickup: car or truck */, 951 /* lemon */, 919 /* street sign */, 441 /* beer glass */})
            assertEquals(-1, ImageClassifier.cocoOf(none), ImageClassifier.englishName(none));
        int mapped = 0;
        for (int i = 0; i < ImageClassifier.CLASSES; i++) {
            int c = ImageClassifier.cocoOf(i);
            assertTrue(c >= -1 && c < 80);
            if (c >= 0) mapped++;
        }
        assertEquals(312, mapped);
        assertEquals(-1, ImageClassifier.cocoOf(-1));
        assertEquals(-1, ImageClassifier.cocoOf(1000));
    }

    @Test void inputIsCentreCropInRgbPlanes() {
        // 512×256, left half pure red, right half white: short side already 256, so the crop keeps x 144..367.
        int[] px = new int[512 * 256];
        for (int y = 0; y < 256; y++) for (int x = 0; x < 512; x++) px[y * 512 + x] = x < 256 ? 0xFFFF0000 : 0xFFFFFFFF;
        float[] in = ImageClassifier.input(new RgbImage(512, 256, px));
        assertEquals(3 * PLANE, in.length);
        int left = 100 * 224 + 5, right = 100 * 224 + 220;
        assertEquals((1 - 0.485f) / 0.229f, in[left], 1e-4, "R plane first");
        assertEquals((0 - 0.456f) / 0.224f, in[PLANE + left], 1e-4);
        assertEquals((0 - 0.406f) / 0.225f, in[2 * PLANE + left], 1e-4);
        assertEquals((1 - 0.406f) / 0.225f, in[2 * PLANE + right], 1e-4, "white on the right");
        // A small picture is enlarged so its short side is 256 before the 224 crop.
        assertEquals(3 * PLANE, ImageClassifier.input(RgbImage.filled(40, 30, 0x808080)).length);
    }

    @Test void softmaxIsStable() {
        double[] p = ImageClassifier.softmax(new float[] {1000f, 1001f, 999f});
        assertEquals(1, p[0] + p[1] + p[2], 1e-9);
        assertTrue(p[1] > p[0] && p[0] > p[2]);
        assertEquals(1 / (1 + Math.exp(-1) + Math.exp(-2)), p[1], 1e-9);
    }

    @Test void cocoClassAddsUpItsImageNetClasses() {
        ImageClassifier.Result r = ImageClassifier.of(probs(TABBY, 35, CHIHUAHUA, 30, 152, 30));
        assertEquals(TABBY, (int) r.top5.get(0), "the single likeliest ImageNet class is a cat...");
        assertEquals(DOG, r.coco, "...but the dogs together are likelier");
        assertEquals(0.60, r.cocoProbability, 1e-9);
        assertEquals(5, r.top5.size());
        assertEquals(-1, ImageClassifier.of(probs()).coco, "nothing mapped: no COCO class");
    }

    @Test void classifiesThroughTheModel() throws Exception {
        float[] logits = new float[ImageClassifier.CLASSES];
        logits[MUG] = 10;
        long[][] shape = new long[1][];
        TensorModel fake = new TensorModel() {
            @Override public Tensor run(Tensor input) { shape[0] = input.shape; return new Tensor(logits, 1, ImageClassifier.CLASSES); }
            @Override public void close() {}
        };
        ImageClassifier.Result r = new ImageClassifier(fake).classify(RgbImage.filled(640, 480, 0x336699));
        assertArrayEquals(new long[] {1, 3, 224, 224}, shape[0]);
        assertEquals(CUP, r.coco);
        assertTrue(r.cocoProbability > 0.9);
    }

    @Test void combinedDecision() {
        double a = PointedObject.AGREE, d = PointedObject.DETECTOR_ALONE, c = PointedObject.CLASSIFIER_ALONE;
        // Agreement: neither needs to be sure alone.
        assertEquals(CUP, PointedObject.decide(seen(CUP, 0.5), ImageClassifier.of(probs(MUG, 30)), a, d, c));
        // Detector alone above its limit, classifier naming nothing it knows.
        assertEquals(TV, PointedObject.decide(seen(TV, 0.97), ImageClassifier.of(probs()), a, d, c));
        // Classifier alone above its limit, detector saw nothing.
        assertEquals(DOG, PointedObject.decide(null, ImageClassifier.of(probs(CHIHUAHUA, 85)), a, d, c));
        // Both sure of different things: doubt.
        assertEquals(-1, PointedObject.decide(seen(TV, 0.97), ImageClassifier.of(probs(TABBY, 90)), a, d, c));
        // Neither sure and they disagree: doubt.
        assertEquals(-1, PointedObject.decide(seen(TV, 0.7), ImageClassifier.of(probs(TABBY, 60)), a, d, c));
        // Detector below its limit, classifier unmapped: doubt.
        assertEquals(-1, PointedObject.decide(seen(TV, 0.9), ImageClassifier.of(probs()), a, d, c));
    }

    @Test void classifierSettlesTheDetectorsHesitation() {
        Scene s = new Scene(Arrays.asList(new SeenObject(DOG, 0.9f, 200, 200, 600, 600), new SeenObject(CAT, 0.85f, 205, 200, 600, 600)), 1000, 1000, false);
        assertNull(PointedObject.answer(s), "detector alone hesitates");
        assertNull(PointedObject.answer(s, null), "no classifier: as before");
        assertEquals("É um gato.", PointedObject.answer(s, ImageClassifier.of(probs(TABBY, 50))));
        assertNull(PointedObject.answer(s, ImageClassifier.of(probs(MUG, 50))), "a third name: doubt");
    }
}
