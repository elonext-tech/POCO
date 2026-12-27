package tech.elonext.ai;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.Tensor;
import tech.elonext.ai.vision.owner.FaceAligner;
import tech.elonext.ai.vision.owner.FaceBox;
import tech.elonext.ai.vision.owner.FaceQuality;
import tech.elonext.ai.vision.owner.MultiTensorModel;
import tech.elonext.ai.vision.owner.OwnerConsent;
import tech.elonext.ai.vision.owner.OwnerEnrollment;
import tech.elonext.ai.vision.owner.OwnerFace;
import tech.elonext.ai.vision.owner.OwnerMatcher;
import tech.elonext.ai.vision.owner.OwnerProfile;
import tech.elonext.ai.vision.owner.SFaceEmbedder;
import tech.elonext.ai.vision.owner.YuNetDetector;

/**
 * Owner recognition (T64, agent 4) without the models: YuNet decoding and NMS, five-point alignment, the SFace input
 * layout, quality gates, consent, enrollment, the stored profile and the owner/not-owner decision. Embeddings here are
 * synthetic unit vectors; the real models are measured in onnx-bridge's OwnerFaceIT.
 */
class OwnerFaceTest {
    static final String MODEL = "sface-test";

    // ------------------------------------------------------------------ synthetic embeddings

    static float[] unit(Random r) {
        float[] v = new float[128];
        for (int i = 0; i < v.length; i++) v[i] = (float) r.nextGaussian();
        return OwnerMatcher.normalized(v);
    }

    /** The same "person" seen again: the base direction plus noise (cosine to the base ≈ 0.8). */
    static float[] again(float[] base, Random r, double noise) {
        float[] v = new float[base.length];
        for (int i = 0; i < v.length; i++) v[i] = (float) (base[i] + noise * r.nextGaussian() / Math.sqrt(base.length));
        return OwnerMatcher.normalized(v);
    }

    static FaceBox box(float x, float y, float w, float h) {
        // Landmarks of a frontal face in the box: eyes at 35 % height, nose at 55 %, mouth at 75 %.
        float[] k = {x + 0.32f * w, y + 0.36f * h, x + 0.68f * w, y + 0.36f * h, x + 0.5f * w, y + 0.55f * h, x + 0.36f * w, y + 0.76f * h, x + 0.64f * w, y + 0.76f * h};
        return new FaceBox(x, y, w, h, 0.95f, k);
    }

    static OwnerFace.Observation single(float[] e) {
        return OwnerFace.Observation.of(Collections.singletonList(box(100, 100, 200, 240)), FaceQuality.Issue.OK, e.clone(), 0);
    }

    static OwnerConsent.Record consent() { return OwnerConsent.given(1_700_000_000_000L); }

    static OwnerProfile enrolled(float[] base, Random r) {
        OwnerEnrollment en = new OwnerEnrollment(consent(), MODEL, OwnerEnrollment.SAMPLES);
        while (!en.complete()) assertEquals(OwnerEnrollment.Outcome.ACCEPTED, en.offer(single(again(base, r, 0.6))).outcome);
        return en.finish(1_700_000_100_000L);
    }

    // ------------------------------------------------------------------ YuNet decoding

    /** Raw outputs of the 640×640 YuNet, all zero except the anchors the test sets. */
    static float[][] emptyOutputs() {
        float[][] o = new float[12][];
        int[] strides = {8, 16, 32};
        for (int s = 0; s < 3; s++) {
            int n = (640 / strides[s]) * (640 / strides[s]);
            o[s] = new float[n]; o[3 + s] = new float[n]; o[6 + s] = new float[n * 4]; o[9 + s] = new float[n * 10];
        }
        return o;
    }

    static void anchor(float[][] o, int strideIndex, int row, int col, float cls, float obj, float[] bbox, float[] kps) {
        int cols = 640 / new int[] {8, 16, 32}[strideIndex], idx = row * cols + col;
        o[strideIndex][idx] = cls;
        o[3 + strideIndex][idx] = obj;
        System.arraycopy(bbox, 0, o[6 + strideIndex], idx * 4, 4);
        System.arraycopy(kps, 0, o[9 + strideIndex], idx * 10, 10);
    }

    @Test void yunetDecodesAnchorsLikeOpenCv() {
        float[][] o = emptyOutputs();
        anchor(o, 0, 10, 20, 0.98f, 0.95f, new float[] {0.5f, 0.5f, (float) Math.log(4), (float) Math.log(5)}, new float[] {0, 0, 1, 0, 0.5f, 1, 0, 2, 1, 2});
        anchor(o, 1, 3, 3, 0.5f, 0.5f, new float[] {0, 0, 0, 0}, new float[10]);   // score 0.5: below the threshold
        anchor(o, 2, 1, 1, 1.7f, 0.9f, new float[] {0, 0, 1, 1}, new float[10]);   // scores are clamped to [0, 1] before sqrt
        List<FaceBox> faces = YuNetDetector.decode(o, 640, 0.9);
        assertEquals(2, faces.size());
        FaceBox f = faces.get(0);
        assertEquals(Math.sqrt(0.98 * 0.95), f.score, 1e-6);
        assertEquals(20.5 * 8 - 16, f.x, 1e-3);   // cx = (c + dx)·stride, w = e^dw·stride, x1 = cx − w/2
        assertEquals(10.5 * 8 - 20, f.y, 1e-3);
        assertEquals(32, f.w, 1e-3);
        assertEquals(40, f.h, 1e-3);
        assertEquals(20 * 8, f.landmarks[0], 1e-3);   // (kx + c)·stride
        assertEquals(10 * 8, f.landmarks[1], 1e-3);
        assertEquals(21 * 8, f.landmarks[2], 1e-3);
        assertEquals(12 * 8, f.landmarks[9], 1e-3);
        assertEquals(Math.sqrt(0.9), faces.get(1).score, 1e-6);
    }

    @Test void nmsKeepsTheBestOfOverlappingBoxes() {
        List<FaceBox> in = new ArrayList<>(Arrays.asList(
            new FaceBox(100, 100, 100, 100, 0.92f, new float[10]),
            new FaceBox(105, 102, 100, 100, 0.97f, new float[10]),
            new FaceBox(400, 100, 100, 100, 0.91f, new float[10])));
        List<FaceBox> out = YuNetDetector.nms(in, 0.3, 10);
        assertEquals(2, out.size());
        assertEquals(0.97f, out.get(0).score, 1e-6);
        assertEquals(400, out.get(1).x, 1e-6);
        assertEquals(1, YuNetDetector.nms(in, 0.3, 1).size());
    }

    /** A YuNet stand-in: reports one face at a fixed place of its 640×640 input and records what it was given. */
    static final class FakeYuNet implements MultiTensorModel {
        final List<Tensor> inputs = new ArrayList<>();
        final boolean[] faceOnCall;

        FakeYuNet(boolean... faceOnCall) { this.faceOnCall = faceOnCall; }

        @Override public Tensor[] run(Tensor input, String... outputs) {
            int call = inputs.size();
            inputs.add(input);
            assertArrayEquals(YuNetDetector.OUTPUTS, outputs);
            float[][] o = emptyOutputs();
            // A 64×64 face centred at (160, 96) of the model input, stride 32: row 3, col 5 → cx = 5.0·32, cy = 3.0·32.
            // On the second (half-size) pass the same face of the picture is half as big: stride 16, same row and column,
            // and a higher score, so the test also shows that the first pass wins on overlap whatever the score.
            if (call < faceOnCall.length && faceOnCall[call]) anchor(o, call == 0 ? 2 : 1, 3, 5, call == 0 ? 0.99f : 1f, call == 0 ? 0.99f : 1f, new float[] {0, 0, (float) Math.log(2), (float) Math.log(2)}, new float[10]);
            Tensor[] t = new Tensor[12];
            for (int i = 0; i < 12; i++) t[i] = new Tensor(o[i], 1, o[i].length / (i < 6 ? 1 : i < 9 ? 4 : 10), i < 6 ? 1 : i < 9 ? 4 : 10);
            return t;
        }

        @Override public void close() {}
    }

    @Test void yunetInputIsLetterboxedBgrAndBoxesComeBackInImagePixels() throws IOException {
        RgbImage img = RgbImage.filled(1280, 960, 0x102030);   // R=16 G=32 B=48
        FakeYuNet m = new FakeYuNet(true, false);
        List<FaceBox> faces = new YuNetDetector(m, new YuNetDetector.Settings()).detect(img);
        assertEquals(2, m.inputs.size(), "duas escalas: rosto pequeno e rosto grande");
        Tensor t = m.inputs.get(0);
        assertArrayEquals(new long[] {1, 3, 640, 640}, t.shape);
        int plane = 640 * 640;
        assertEquals(48f, t.data[0], 0.01);           // B first: OpenCV's blobFromImage of a BGR picture
        assertEquals(32f, t.data[plane], 0.01);
        assertEquals(16f, t.data[2 * plane], 0.01);
        assertEquals(0f, t.data[639 * 640 + 10], 0.0); // row 639 is padding: 960·(640/1280) = 480 rows of content
        assertEquals(48f, t.data[479 * 640 + 10], 0.01);
        assertEquals(1, faces.size());
        FaceBox f = faces.get(0);
        assertEquals((160 - 32) * 2, f.x, 0.5);        // scale 0.5 → back to the 1280×960 picture
        assertEquals((96 - 32) * 2, f.y, 0.5);
        assertEquals(128, f.w, 0.5);
        // Both passes see the face: the first pass keeps it (finer landmarks), the second adds nothing.
        FakeYuNet both = new FakeYuNet(true, true);
        List<FaceBox> once = new YuNetDetector(both, new YuNetDetector.Settings()).detect(RgbImage.filled(640, 640, 0x808080));
        assertEquals(1, once.size());
        assertEquals(128, once.get(0).x, 0.5);
        assertEquals(0.99f, once.get(0).score, 1e-6);
        // Only the half-size pass sees it (a close-up): it is reported, in picture pixels.
        List<FaceBox> close = new YuNetDetector(new FakeYuNet(false, true), new YuNetDetector.Settings()).detect(RgbImage.filled(640, 640, 0x808080));
        assertEquals(1, close.size());
        assertEquals(128, close.get(0).x, 0.5);
        assertEquals(1f, close.get(0).score, 1e-6);
    }

    // ------------------------------------------------------------------ alignment and embedding input

    @Test void alignmentRecoversASimilarityTransform() {
        double[] t = FaceAligner.TEMPLATE;
        float[] src = new float[10];
        double s = 2.5, a = Math.toRadians(20), c = Math.cos(a), sn = Math.sin(a);
        for (int i = 0; i < 5; i++) {   // landmarks = inverse of (scale s, rotation a, shift) applied to the template
            double x = t[2 * i], y = t[2 * i + 1];
            src[2 * i] = (float) (s * (c * x - sn * y) + 300);
            src[2 * i + 1] = (float) (s * (sn * x + c * y) + 120);
        }
        double[] m = FaceAligner.similarity(src);
        for (int i = 0; i < 5; i++) {
            double u = m[0] * src[2 * i] + m[1] * src[2 * i + 1] + m[2], v = m[3] * src[2 * i] + m[4] * src[2 * i + 1] + m[5];
            assertEquals(t[2 * i], u, 1e-3);
            assertEquals(t[2 * i + 1], v, 1e-3);
        }
        float[] same = new float[10];
        for (int i = 0; i < 10; i++) same[i] = (float) t[i];
        double[] id = FaceAligner.similarity(same);
        assertArrayEquals(new double[] {1, 0, 0, 0, 1, 0}, id, 1e-4);
    }

    @Test void alignedCropIs112AndKeepsColours() {
        float[] same = new float[10];
        for (int i = 0; i < 10; i++) same[i] = (float) FaceAligner.TEMPLATE[i] + 50;   // the face sits 50 px right and down
        int[] p = new int[300 * 300];
        Arrays.fill(p, 0xFF000000);
        for (int y = 50; y < 162; y++) for (int x = 50; x < 162; x++) p[y * 300 + x] = 0xFFC08040;
        RgbImage crop = FaceAligner.align(new RgbImage(300, 300, p), same);
        assertEquals(112, crop.width);
        assertEquals(112, crop.height);
        assertEquals(0xFFC08040, crop.pixel(56, 56));
        assertEquals(0xFFC08040, crop.pixel(1, 1));
    }

    static final class FakeSFace implements MultiTensorModel {
        Tensor last;
        @Override public Tensor[] run(Tensor input, String... outputs) {
            last = input;
            assertArrayEquals(new String[] {"fc1"}, outputs);
            float[] v = new float[128];
            v[0] = 3; v[1] = 4;
            return new Tensor[] {new Tensor(v, 1, 128)};
        }
        @Override public void close() {}
    }

    @Test void sfaceGetsRgbPixelsAndReturnsAUnitVector() throws IOException {
        FakeSFace m = new FakeSFace();
        float[] e = new SFaceEmbedder(m).embed(RgbImage.filled(112, 112, 0x102030));
        assertArrayEquals(new long[] {1, 3, 112, 112}, m.last.shape);
        assertEquals(16f, m.last.data[0], 0.01);              // R first: FaceRecognizerSF swaps BGR to RGB
        assertEquals(48f, m.last.data[2 * 112 * 112], 0.01);
        assertEquals(0.6f, e[0], 1e-6);
        assertEquals(0.8f, e[1], 1e-6);
        assertThrows(IllegalArgumentException.class, () -> new SFaceEmbedder(m).embed(RgbImage.filled(100, 112, 0)));
    }

    // ------------------------------------------------------------------ quality

    @Test void qualityGates() {
        int[] p = new int[640 * 480];
        Random r = new Random(1);
        for (int i = 0; i < p.length; i++) { int g = 60 + r.nextInt(120); p[i] = 0xFF000000 | g << 16 | g << 8 | g; }
        RgbImage img = new RgbImage(640, 480, p);
        FaceQuality q = new FaceQuality(FaceQuality.Rules.enrollment());
        assertEquals(FaceQuality.Issue.NO_FACE, q.check(img, Collections.<FaceBox>emptyList()));
        assertEquals(FaceQuality.Issue.OK, q.check(img, Collections.singletonList(box(200, 100, 200, 240))));
        assertEquals(FaceQuality.Issue.MULTIPLE_FACES, q.check(img, Arrays.asList(box(20, 100, 200, 240), box(400, 100, 200, 240))));
        assertEquals(FaceQuality.Issue.TOO_SMALL, q.check(img, Collections.singletonList(box(200, 100, 40, 50))));
        assertEquals(FaceQuality.Issue.CUT_OFF, q.check(img, Collections.singletonList(box(500, 100, 200, 240))));
        FaceBox turned = box(200, 100, 200, 240);
        turned.landmarks[4] = turned.landmarks[2] + 10;   // the nose past the eye: head turned sideways
        assertEquals(FaceQuality.Issue.TURNED, q.check(img, Collections.singletonList(turned)));
        assertEquals(FaceQuality.Issue.TOO_DARK, q.check(RgbImage.filled(640, 480, 0x080808), Collections.singletonList(box(200, 100, 200, 240))));
        assertEquals(FaceQuality.Issue.TOO_BRIGHT, q.check(RgbImage.filled(640, 480, 0xFAFAFA), Collections.singletonList(box(200, 100, 200, 240))));
        assertEquals(FaceQuality.Issue.LOW_CONTRAST, q.check(RgbImage.filled(640, 480, 0x808080), Collections.singletonList(box(200, 100, 200, 240))));
        for (FaceQuality.Issue i : FaceQuality.Issue.values()) assertFalse(i.message.isEmpty());
    }

    // ------------------------------------------------------------------ consent and enrollment

    @Test void enrollmentNeedsConsentFirst() {
        assertThrows(IllegalStateException.class, () -> new OwnerEnrollment(null, MODEL, 5));
        assertTrue(OwnerConsent.TEXT.contains("só os números") && OwnerConsent.TEXT.contains("apagar"), "o texto diz o que fica guardado e como apagar");
        assertTrue(OwnerConsent.TEXT.contains("não é senha"));
        OwnerConsent.Record c = consent();
        assertEquals(OwnerConsent.VERSION, c.version);
    }

    @Test void enrollmentCollectsConsistentSamplesFromDifferentPrompts() {
        Random r = new Random(7);
        float[] owner = unit(r);
        OwnerEnrollment en = new OwnerEnrollment(consent(), MODEL, 5);
        List<String> prompts = new ArrayList<>();
        while (!en.complete()) {
            prompts.add(en.prompt());
            OwnerEnrollment.Step s = en.offer(single(again(owner, r, 0.6)));
            assertEquals(OwnerEnrollment.Outcome.ACCEPTED, s.outcome);
        }
        assertEquals(5, prompts.size());
        assertEquals(5, new java.util.HashSet<>(prompts).size(), "cada amostra pede um ângulo diferente");
        OwnerProfile p = en.finish(42);
        assertEquals(5, p.sampleCount());
        assertEquals(128, p.dim());
        assertEquals(MODEL, p.modelId);
        assertEquals(1_700_000_000_000L, p.consentAt);
        float[] ref = p.reference();
        double n = 0;
        for (float x : ref) n += x * x;
        assertEquals(1, n, 1e-4, "referência = média normalizada");
        assertThrows(IllegalStateException.class, () -> en.offer(single(owner)));
    }

    @Test void enrollmentRejectsAnotherPersonDuplicatesAndBadPictures() {
        Random r = new Random(11);
        float[] owner = unit(r), other = unit(r);
        OwnerEnrollment en = new OwnerEnrollment(consent(), MODEL, 5);
        assertEquals(OwnerEnrollment.Outcome.ACCEPTED, en.offer(single(again(owner, r, 0.6))).outcome);
        OwnerEnrollment.Step s = en.offer(single(other));
        assertEquals(OwnerEnrollment.Outcome.NOT_SAME_PERSON, s.outcome);
        assertEquals(1, s.collected, "o rosto de outra pessoa não entra no cadastro");
        float[] dup = again(owner, r, 0.6);
        assertEquals(OwnerEnrollment.Outcome.ACCEPTED, en.offer(single(dup)).outcome);
        assertEquals(OwnerEnrollment.Outcome.DUPLICATE, en.offer(single(dup)).outcome);
        OwnerFace.Observation two = OwnerFace.Observation.of(Arrays.asList(box(0, 0, 100, 100), box(200, 0, 100, 100)), FaceQuality.Issue.MULTIPLE_FACES, null, 0);
        s = en.offer(two);
        assertEquals(OwnerEnrollment.Outcome.POOR_QUALITY, s.outcome);
        assertEquals(FaceQuality.Issue.MULTIPLE_FACES.message, s.message);
        assertEquals(2, s.collected);
        assertThrows(IllegalStateException.class, () -> en.finish(0));
    }

    @Test void enrollmentStartsOverAfterRepeatedMismatches() {
        Random r = new Random(13);
        float[] first = unit(r);
        OwnerEnrollment en = new OwnerEnrollment(consent(), MODEL, 5);
        en.offer(single(first));
        OwnerEnrollment.Step s = null;
        for (int i = 0; i < OwnerEnrollment.MAX_MISMATCHES; i++) s = en.offer(single(unit(r)));
        assertEquals(OwnerEnrollment.Outcome.RESTARTED, s.outcome);
        assertEquals(0, s.collected);
    }

    // ------------------------------------------------------------------ stored profile

    @Test void profileRoundTripsAndRejectsDamage() {
        Random r = new Random(3);
        OwnerProfile p = enrolled(unit(r), r);
        byte[] b = p.toBytes();
        OwnerProfile q = OwnerProfile.fromBytes(b);
        assertEquals(p.modelId, q.modelId);
        assertEquals(p.consentAt, q.consentAt);
        assertEquals(p.consentVersion, q.consentVersion);
        assertEquals(p.createdAt, q.createdAt);
        assertArrayEquals(p.reference(), q.reference());
        assertArrayEquals(p.samples()[4], q.samples()[4]);
        byte[] cut = Arrays.copyOf(b, b.length - 3);
        assertThrows(IllegalArgumentException.class, () -> OwnerProfile.fromBytes(cut));
        byte[] magic = b.clone();
        magic[0] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> OwnerProfile.fromBytes(magic));
        List<float[]> bad = new ArrayList<>();
        for (int i = 0; i < 5; i++) bad.add(unit(r));
        bad.get(2)[0] = Float.NaN;
        assertThrows(IllegalArgumentException.class, () -> OwnerProfile.of(MODEL, consent(), 0, bad));
        assertThrows(IllegalArgumentException.class, () -> OwnerProfile.of(MODEL, null, 0, Collections.singletonList(unit(r))));
        p.wipe();
        for (float[] s : p.samples()) for (float x : s) assertEquals(0f, x);
    }

    // ------------------------------------------------------------------ decision

    @Test void matcherSaysOnlyOwnerOrNotOwner() {
        Random r = new Random(5);
        float[] owner = unit(r);
        OwnerProfile p = enrolled(owner, r);
        assertEquals(0.363, OwnerMatcher.SFACE_COSINE, 0.0, "limiar publicado do SFace (OpenCV Zoo), não ajustado");
        int ok = 0, wrong = 0;
        for (int i = 0; i < 200; i++) {
            if (OwnerMatcher.verify(p, MODEL, single(again(owner, r, 0.6))).verdict == OwnerMatcher.Verdict.OWNER) ok++;
            if (OwnerMatcher.verify(p, MODEL, single(unit(r))).verdict == OwnerMatcher.Verdict.OWNER) wrong++;
        }
        assertEquals(200, ok);
        assertEquals(0, wrong);
        OwnerMatcher.Result res = OwnerMatcher.verify(p, MODEL, single(again(owner, r, 0.6)));
        assertEquals("Reconheci você.", res.message);
        assertEquals("Não reconheço como o dono.", OwnerMatcher.verify(p, MODEL, single(unit(r))).message);
        float[] probe = again(owner, r, 0.6);
        double mean = 0;
        for (float[] s : p.samples()) mean += OwnerMatcher.cosine(probe, s);
        assertEquals(mean / p.sampleCount(), OwnerMatcher.score(p, probe), 1e-6, "decisão pela média dos cossenos par a par");
    }

    @Test void matcherNeverConfirmsWithMoreThanOneFaceOrWithoutProfile() {
        Random r = new Random(9);
        float[] owner = unit(r);
        OwnerProfile p = enrolled(owner, r);
        OwnerFace.Observation two = OwnerFace.Observation.of(Arrays.asList(box(0, 0, 100, 100), box(200, 0, 100, 100)), FaceQuality.Issue.MULTIPLE_FACES, null, 0);
        assertEquals(OwnerMatcher.Verdict.MULTIPLE_FACES, OwnerMatcher.verify(p, MODEL, two).verdict);
        OwnerFace.Observation none = OwnerFace.Observation.of(Collections.<FaceBox>emptyList(), FaceQuality.Issue.NO_FACE, null, 0);
        assertEquals(OwnerMatcher.Verdict.NO_FACE, OwnerMatcher.verify(p, MODEL, none).verdict);
        OwnerFace.Observation dark = OwnerFace.Observation.of(Collections.singletonList(box(0, 0, 100, 100)), FaceQuality.Issue.TOO_DARK, null, 0);
        OwnerMatcher.Result d = OwnerMatcher.verify(p, MODEL, dark);
        assertEquals(OwnerMatcher.Verdict.POOR_QUALITY, d.verdict);
        assertTrue(d.message.startsWith(FaceQuality.Issue.TOO_DARK.message));
        assertEquals(OwnerMatcher.Verdict.NOT_ENROLLED, OwnerMatcher.verify(null, MODEL, single(owner)).verdict);
        assertEquals(OwnerMatcher.Verdict.MODEL_CHANGED, OwnerMatcher.verify(p, "outro-modelo", single(owner)).verdict);
        for (OwnerMatcher.Verdict v : OwnerMatcher.Verdict.values()) {
            assertFalse(v.message.isEmpty());
            assertFalse(v.message.matches(".*\\b(é o|é a|chama|nome)\\b.*"), "nunca nomeia ninguém: " + v.message);
        }
        assertNotEquals(OwnerMatcher.Verdict.OWNER.message, OwnerMatcher.Verdict.NOT_OWNER.message);
    }

    @Test void observationWithoutASingleGoodFaceCarriesNoEmbeddingAndWipes() {
        OwnerFace.Observation two = OwnerFace.Observation.of(Arrays.asList(box(0, 0, 100, 100), box(200, 0, 100, 100)), FaceQuality.Issue.OK, new float[] {1, 2}, 0);
        assertNull(two.embedding(), "com dois rostos nenhum vetor existe");
        OwnerFace.Observation one = single(new float[] {0.6f, 0.8f});
        one.wipe();
        assertNull(one.embedding());
    }
}
