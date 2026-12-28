package tech.elonext.ai.vision;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Orientation of a page (0/90/180/270) or of a text line (0/180) with the PP-LCNet classifiers, so a
 * photographed or scanned page lying sideways or upside down is turned upright before reading.
 */
public final class OrientationClassifier {
    public static final class Result {
        public final int degrees;
        public final double confidence;

        Result(int degrees, double confidence) { this.degrees = degrees; this.confidence = confidence; }
    }

    private final TensorModel model;
    private final int width, height;
    private final boolean centerCrop;
    private final int[] degrees;

    private OrientationClassifier(TensorModel model, int width, int height, boolean centerCrop, int[] degrees) {
        this.model = model;
        this.width = width;
        this.height = height;
        this.centerCrop = centerCrop;
        this.degrees = degrees;
    }

    /** PP-LCNet_x1_0_doc_ori: short side to 256, centre crop 224, classes 0/90/180/270. */
    public static OrientationClassifier page(TensorModel model) {
        return new OrientationClassifier(model, 224, 224, true, new int[] {0, 90, 180, 270});
    }

    /** PP-LCNet_x0_25_textline_ori: resized to 160×80, classes 0/180. */
    public static OrientationClassifier textLine(TensorModel model) {
        return new OrientationClassifier(model, 160, 80, false, new int[] {0, 180});
    }

    public List<Result> classify(List<RgbImage> images) throws IOException {
        int b = images.size(), plane = width * height;
        float[] data = new float[b * 3 * plane];
        float m0 = 0.485f, m1 = 0.456f, m2 = 0.406f, s0 = 0.229f, s1 = 0.224f, s2 = 0.225f;
        for (int k = 0; k < b; k++) {
            RgbImage r = prepare(images.get(k));
            int base = k * 3 * plane;
            for (int i = 0; i < plane; i++) {
                int c = r.argb[i];
                data[base + i] = ((c & 255) / 255f - m0) / s0;
                data[base + plane + i] = ((c >> 8 & 255) / 255f - m1) / s1;
                data[base + 2 * plane + i] = ((c >> 16 & 255) / 255f - m2) / s2;
            }
        }
        Tensor t = model.run(new Tensor(data, b, 3, height, width));
        int classes = t.dim(1);
        List<Result> out = new ArrayList<>(b);
        for (int k = 0; k < b; k++) {
            int best = 0;
            for (int c = 1; c < classes; c++) if (t.data[k * classes + c] > t.data[k * classes + best]) best = c;
            out.add(new Result(degrees[Math.min(best, degrees.length - 1)], t.data[k * classes + best]));
        }
        return out;
    }

    private RgbImage prepare(RgbImage img) {
        if (!centerCrop) return img.resize(width, height);
        double s = 256.0 / Math.min(img.width, img.height);
        int w = Math.max(width, (int) Math.round(img.width * s)), h = Math.max(height, (int) Math.round(img.height * s));
        RgbImage r = img.resize(w, h);
        return r.crop((w - width) / 2, (h - height) / 2, width, height);
    }
}
