package tech.elonext.ai.vision;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Text-line detection with a DB (differentiable binarization) model such as PP-OCRv6 det: the model gives a
 * per-pixel text probability; this class binarizes it, separates connected regions, fits a minimum-area
 * rectangle to each, scores it by the mean probability inside, expands it ("unclip") and maps it back to
 * the source image. Pre-processing follows the model's inference.yml: BGR channels, ImageNet mean/std,
 * sides rounded to multiples of 32, and the longest side bounded so memory stays predictable.
 */
public final class TextDetector {
    public static final class Settings {
        public int maxSide = 1600;        // longest side fed to the model (memory/latency bound)
        public int minSide = 64;          // small images are enlarged up to this
        public float thresh = 0.2f;       // pixel probability threshold
        public float boxThresh = 0.45f;   // mean probability inside a box to keep it
        public double unclipRatio = 1.4;
        public int minBoxSide = 3;
        public int maxCandidates = 3000;
    }

    /** A detected text region: corners TL, TR, BR, BL in source-image pixels, and its score. */
    public static final class Box {
        public final double[] quad;
        public final double score;

        Box(double[] quad, double score) { this.quad = quad; this.score = score; }

        public double minX() { return Math.min(Math.min(quad[0], quad[2]), Math.min(quad[4], quad[6])); }
        public double maxX() { return Math.max(Math.max(quad[0], quad[2]), Math.max(quad[4], quad[6])); }
        public double minY() { return Math.min(Math.min(quad[1], quad[3]), Math.min(quad[5], quad[7])); }
        public double maxY() { return Math.max(Math.max(quad[1], quad[3]), Math.max(quad[5], quad[7])); }
        public double width() { return Math.max(Math.hypot(quad[2] - quad[0], quad[3] - quad[1]), Math.hypot(quad[4] - quad[6], quad[5] - quad[7])); }
        public double height() { return Math.max(Math.hypot(quad[6] - quad[0], quad[7] - quad[1]), Math.hypot(quad[4] - quad[2], quad[5] - quad[3])); }
    }

    private final TensorModel model;
    private final Settings settings;

    public TextDetector(TensorModel model, Settings settings) {
        this.model = model;
        this.settings = settings;
    }

    /** Model input size for an image: scaled so the longest side ≤ maxSide, the shortest ≥ minSide, multiples of 32. */
    static int[] inputSize(int w, int h, int maxSide, int minSide) {
        double scale = 1;
        if (Math.max(w, h) > maxSide) scale = (double) maxSide / Math.max(w, h);
        if (Math.min(w, h) * scale < minSide) scale = Math.min((double) minSide / Math.min(w, h), (double) maxSide * 2 / Math.max(w, h));
        int nw = Math.max(32, (int) Math.round(w * scale / 32) * 32);
        int nh = Math.max(32, (int) Math.round(h * scale / 32) * 32);
        return new int[] {nw, nh};
    }

    static Tensor toTensor(RgbImage img) {
        int w = img.width, h = img.height, plane = w * h;
        float[] d = new float[3 * plane];
        // BGR order with the ImageNet statistics in the same order, as the Paddle exports expect.
        float m0 = 0.485f, m1 = 0.456f, m2 = 0.406f, s0 = 0.229f, s1 = 0.224f, s2 = 0.225f;
        for (int i = 0; i < plane; i++) {
            int c = img.argb[i];
            d[i] = ((c & 255) / 255f - m0) / s0;
            d[plane + i] = ((c >> 8 & 255) / 255f - m1) / s1;
            d[2 * plane + i] = ((c >> 16 & 255) / 255f - m2) / s2;
        }
        return new Tensor(d, 1, 3, h, w);
    }

    public List<Box> detect(RgbImage img) throws IOException {
        int[] size = inputSize(img.width, img.height, settings.maxSide, settings.minSide);
        Tensor out = model.run(toTensor(img.resize(size[0], size[1])));
        int ph = out.dim(out.rank() - 2), pw = out.dim(out.rank() - 1);
        return boxes(out.data, pw, ph, img.width, img.height, settings);
    }

    /** DB post-processing of a probability map pw×ph into boxes in source coordinates (srcW×srcH). */
    static List<Box> boxes(float[] prob, int pw, int ph, int srcW, int srcH, Settings s) {
        int n = pw * ph;
        int[] label = new int[n];
        int[] stack = new int[n];
        int[] rowMin = new int[ph], rowMax = new int[ph];
        java.util.Arrays.fill(rowMin, Integer.MAX_VALUE);
        java.util.Arrays.fill(rowMax, -1);
        int next = 0;
        List<Box> out = new ArrayList<>();
        double sx = (double) srcW / pw, sy = (double) srcH / ph;
        for (int start = 0; start < n && next < s.maxCandidates; start++) {
            if (label[start] != 0 || prob[start] <= s.thresh) continue;
            next++;
            // Flood fill (8-connected) recording, per row, the leftmost and rightmost pixel of the region.
            // The first pixel met in raster order is on the region's top row.
            int top = start / pw, bottom = top, area = 0, sp = 0;
            stack[sp++] = start;
            label[start] = next;
            while (sp > 0) {
                int p = stack[--sp];
                int x = p % pw, y = p / pw;
                area++;
                if (x < rowMin[y]) rowMin[y] = x;
                if (x > rowMax[y]) rowMax[y] = x;
                if (y > bottom) bottom = y;
                for (int dy = -1; dy <= 1; dy++) {
                    int yy = y + dy;
                    if (yy < 0 || yy >= ph) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int xx = x + dx;
                        if (xx < 0 || xx >= pw || (dx == 0 && dy == 0)) continue;
                        int q = yy * pw + xx;
                        if (label[q] == 0 && prob[q] > s.thresh) { label[q] = next; stack[sp++] = q; }
                    }
                }
            }
            int span = bottom - top + 1;
            // The hull of the pixel squares at each row's extremes equals the hull of the whole region.
            double[] xs = new double[span * 4], ys = new double[span * 4];
            int m = 0;
            for (int y = top; y <= bottom; y++) {
                if (rowMax[y] >= 0) {
                    xs[m] = rowMin[y]; ys[m++] = y;
                    xs[m] = rowMax[y] + 1; ys[m++] = y;
                    xs[m] = rowMin[y]; ys[m++] = y + 1;
                    xs[m] = rowMax[y] + 1; ys[m++] = y + 1;
                }
                rowMin[y] = Integer.MAX_VALUE;
                rowMax[y] = -1;
            }
            if (area < 4) continue;
            double[] rect = Geometry.minAreaRect(Geometry.hull(xs, ys, m));
            if (Math.min(rect[2], rect[3]) < s.minBoxSide) continue;
            double score = meanInside(prob, pw, ph, rect);
            if (score < s.boxThresh) continue;
            // Unclip: offset the rectangle by area·ratio/perimeter on every side (what a polygon offset does to a rectangle).
            double d = rect[2] * rect[3] * s.unclipRatio / (2 * (rect[2] + rect[3]));
            double[] grown = {rect[0], rect[1], rect[2] + 2 * d, rect[3] + 2 * d, rect[4]};
            if (Math.min(grown[2], grown[3]) < s.minBoxSide + 2) continue;
            double[] q = Geometry.corners(grown);
            for (int k = 0; k < 4; k++) {
                q[2 * k] = clamp(q[2 * k] * sx, 0, srcW);
                q[2 * k + 1] = clamp(q[2 * k + 1] * sy, 0, srcH);
            }
            out.add(new Box(q, score));
        }
        Collections.sort(out, (a, b) -> {
            int c = Double.compare(Math.round(a.minY() / 10), Math.round(b.minY() / 10));
            return c != 0 ? c : Double.compare(a.minX(), b.minX());
        });
        return out;
    }

    private static double meanInside(float[] prob, int pw, int ph, double[] rect) {
        double[] c = Geometry.corners(rect);
        int x0 = (int) Math.max(0, Math.floor(Math.min(Math.min(c[0], c[2]), Math.min(c[4], c[6]))));
        int x1 = (int) Math.min(pw - 1, Math.ceil(Math.max(Math.max(c[0], c[2]), Math.max(c[4], c[6]))));
        int y0 = (int) Math.max(0, Math.floor(Math.min(Math.min(c[1], c[3]), Math.min(c[5], c[7]))));
        int y1 = (int) Math.min(ph - 1, Math.ceil(Math.max(Math.max(c[1], c[3]), Math.max(c[5], c[7]))));
        double sum = 0;
        int count = 0;
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                if (!Geometry.inside(rect, x + 0.5, y + 0.5)) continue;
                sum += prob[y * pw + x];
                count++;
            }
        }
        return count == 0 ? 0 : sum / count;
    }

    private static double clamp(double v, double lo, double hi) { return v < lo ? lo : v > hi ? hi : v; }
}
