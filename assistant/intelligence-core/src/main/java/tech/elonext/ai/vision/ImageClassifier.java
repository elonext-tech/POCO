package tech.elonext.ai.vision;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Capability 77, the dedicated image classifier: MobileNetV3 large (timm {@code mobilenetv3_large_100}, ImageNet-1k,
 * ONNX Model Zoo export). Short side to 256, centre 224, ImageNet mean and deviation, RGB planes; softmax over the 1000
 * classes. Only the ImageNet classes with one unequivocal COCO class (every dog breed → dog, every domestic cat → cat)
 * name anything: the others are never said, since nothing here has a checked Portuguese name for them. The Portuguese
 * name is the COCO one ({@code scene.ObjectNames}).
 */
public final class ImageClassifier {
    public static final int SIZE = 224, CLASSES = 1000;
    private static final int RESIZE = 256;   // 224 / 0.875, the crop the model was evaluated with
    private static final float[] MEAN = {0.485f, 0.456f, 0.406f}, STD = {0.229f, 0.224f, 0.225f};

    /** English ImageNet name and COCO class (-1: none) of each output, from the resource list. */
    static final String[] NAMES = new String[CLASSES];
    static final int[] COCO = new int[CLASSES];

    static {
        try (InputStream in = ImageClassifier.class.getResourceAsStream("/tech/elonext/ai/vision/imagenet-classes.tsv")) {
            if (in == null) throw new IOException("imagenet-classes.tsv ausente");
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            int n = 0;
            for (String l; (l = r.readLine()) != null; ) {
                if (l.startsWith("#") || l.isEmpty()) continue;
                String[] f = l.split("\t", -1);
                int id = Integer.parseInt(f[0]);
                if (id != n) throw new IOException("imagenet-classes.tsv fora de ordem em " + id);
                NAMES[id] = f[1];
                COCO[id] = Integer.parseInt(f[2]);
                n++;
            }
            if (n != CLASSES) throw new IOException("imagenet-classes.tsv com " + n + " classes");
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    /** What the classifier saw in one picture. */
    public static final class Result {
        /** Softmax over the 1000 ImageNet classes. */
        public final double[] probabilities;
        /** The five likeliest ImageNet classes, likeliest first. */
        public final List<Integer> top5;
        /** The likeliest COCO class, adding up its ImageNet classes (all the breeds for "cachorro"), or -1. */
        public final int coco;
        /** That sum, in [0, 1]. */
        public final double cocoProbability;

        Result(double[] p) {
            probabilities = p;
            Integer[] order = new Integer[p.length];
            for (int i = 0; i < p.length; i++) order[i] = i;
            java.util.Arrays.sort(order, (a, b) -> Double.compare(p[b], p[a]));
            List<Integer> t = new ArrayList<>(5);
            for (int i = 0; i < Math.min(5, p.length); i++) t.add(order[i]);
            top5 = Collections.unmodifiableList(t);
            double[] sum = new double[80];
            int best = -1;
            for (int i = 0; i < p.length; i++) {
                int c = cocoOf(i);
                if (c < 0) continue;
                sum[c] += p[i];
                if (sum[c] > 0 && (best < 0 || sum[c] > sum[best])) best = c;
            }
            coco = best;
            cocoProbability = best < 0 ? 0 : sum[best];
        }
    }

    private final TensorModel model;

    public ImageClassifier(TensorModel model) { this.model = model; }

    public static String englishName(int imagenet) { return NAMES[imagenet]; }

    /** COCO class of an ImageNet class, or -1 when there is no unequivocal one. */
    public static int cocoOf(int imagenet) { return imagenet >= 0 && imagenet < CLASSES ? COCO[imagenet] : -1; }

    public Result classify(RgbImage img) throws IOException {
        Tensor t = model.run(new Tensor(input(img), 1, 3, SIZE, SIZE));
        if (t.data.length != CLASSES) throw new IOException("saída inesperada do classificador: " + t.data.length);
        return new Result(softmax(t.data));
    }

    /** The picture as the model takes it: short side to 256, centre 224×224, normalized R, G and B planes. */
    public static float[] input(RgbImage img) {
        double s = (double) RESIZE / Math.min(img.width, img.height);
        int w = Math.max(SIZE, (int) Math.round(img.width * s)), h = Math.max(SIZE, (int) Math.round(img.height * s));
        RgbImage r = img.resize(w, h).crop((w - SIZE) / 2, (h - SIZE) / 2, SIZE, SIZE);
        int plane = SIZE * SIZE;
        float[] d = new float[3 * plane];
        for (int i = 0; i < plane; i++) {
            int c = r.argb[i];
            d[i] = ((c >> 16 & 255) / 255f - MEAN[0]) / STD[0];
            d[plane + i] = ((c >> 8 & 255) / 255f - MEAN[1]) / STD[1];
            d[2 * plane + i] = ((c & 255) / 255f - MEAN[2]) / STD[2];
        }
        return d;
    }

    /** Numerically stable softmax. */
    public static double[] softmax(float[] logits) {
        double max = Double.NEGATIVE_INFINITY, sum = 0;
        for (float v : logits) max = Math.max(max, v);
        double[] p = new double[logits.length];
        for (int i = 0; i < p.length; i++) sum += p[i] = Math.exp(logits[i] - max);
        for (int i = 0; i < p.length; i++) p[i] /= sum;
        return p;
    }

    /** For tests and evaluation: a result from given probabilities. */
    public static Result of(double[] probabilities) { return new Result(probabilities); }
}
