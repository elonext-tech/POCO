package tech.elonext.ai.vision.scene;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import tech.elonext.ai.vision.RgbImage;

/**
 * What the MediaPipe hand and body models (OpenCV Zoo) share: the SSD anchor grid, the picture centred over black, the
 * NMS of the first model's candidates and the upright square cut for the second one.
 */
final class Landmarks {
    private Landmarks() {}

    /** One candidate of the first model: box and key points in picture pixels. */
    static final class Found {
        final float score, x, y, w, h;
        final float[] points;

        Found(float score, float x, float y, float w, float h, float[] points) { this.score = score; this.x = x; this.y = y; this.w = w; this.h = h; this.points = points; }

        SeenObject box() { return new SeenObject(0, score, x, y, w, h); }
    }

    /** Anchor centres (x, y in 0–1), {@code per[i]} at every cell of stride {@code strides[i]}. */
    static float[] anchors(int input, int[] strides, int[] per) {
        int n = 0;
        for (int s = 0; s < strides.length; s++) n += (input / strides[s]) * (input / strides[s]) * per[s];
        float[] a = new float[2 * n];
        int i = 0;
        for (int s = 0; s < strides.length; s++) {
            int side = input / strides[s];
            for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) for (int k = 0; k < per[s]; k++) { a[i++] = (x + 0.5f) / side; a[i++] = (y + 0.5f) / side; }
        }
        return a;
    }

    /** The whole picture, in proportion, centred in a black square of {@code size}. */
    static final class Boxed {
        final int left, top;
        final double scale;
        final RgbImage small;

        Boxed(RgbImage img, int size) {
            scale = (double) size / Math.max(img.width, img.height);
            // Halved until near the target first: a plain bilinear jump from a camera picture skips most pixels.
            RgbImage s = img;
            int w = Math.max(1, Math.min(size, (int) (img.width * scale))), h = Math.max(1, Math.min(size, (int) (img.height * scale)));
            while (s.width >= 2 * w && s.height >= 2 * h && s.width / 2 > 0 && s.height / 2 > 0) s = s.resize(s.width / 2, s.height / 2);
            small = s.resize(w, h);
            left = (size - w) / 2; top = (size - h) / 2;
        }
    }

    /** Candidates over the threshold, decoded from the anchors, then greedy NMS (0.3, as the Zoo does). */
    static List<Found> decode(float[] boxes, float[] scores, float[] anchors, int points, int input, Boxed in, double threshold, int max) {
        int row = 4 + 2 * points;
        if (scores.length * 2 != anchors.length || boxes.length != scores.length * row) throw new IllegalArgumentException("saída do modelo não confere");
        List<Found> l = new ArrayList<>();
        for (int i = 0; i < scores.length; i++) {
            float score = (float) (1 / (1 + Math.exp(-Math.max(-100, Math.min(100, scores[i])))));
            if (score < threshold) continue;
            float ax = anchors[2 * i] * input, ay = anchors[2 * i + 1] * input, w = boxes[i * row + 2], h = boxes[i * row + 3];
            float[] p = new float[2 * points];
            for (int k = 0; k < points; k++) {
                p[2 * k] = (float) ((boxes[i * row + 4 + 2 * k] + ax - in.left) / in.scale);
                p[2 * k + 1] = (float) ((boxes[i * row + 5 + 2 * k] + ay - in.top) / in.scale);
            }
            l.add(new Found(score, (float) ((boxes[i * row] + ax - w / 2 - in.left) / in.scale), (float) ((boxes[i * row + 1] + ay - h / 2 - in.top) / in.scale),
                (float) (w / in.scale), (float) (h / in.scale), p));
        }
        Collections.sort(l, (a, b) -> Float.compare(b.score, a.score));
        List<Found> keep = new ArrayList<>();
        for (Found f : l) {
            boolean ok = true;
            for (Found k : keep) if (f.box().iou(k.box()) > 0.3) { ok = false; break; }
            if (ok) keep.add(f);
            if (keep.size() >= max) break;
        }
        return keep;
    }

    /** A square turned so that {@code (ux, uy)} (a unit vector of the picture) points up in the cut. */
    static final class Cut {
        final double cx, cy, side, ux, uy;

        Cut(double cx, double cy, double side, double ux, double uy) { this.cx = cx; this.cy = cy; this.side = side; this.ux = ux; this.uy = uy; }

        /** Picture position of a point of the cut, in 0–1 of its side. */
        double px(double u, double v) { return cx + (-uy * (u - 0.5) - ux * (v - 0.5)) * side; }

        double py(double u, double v) { return cy + (ux * (u - 0.5) - uy * (v - 0.5)) * side; }

        /** RGB 0–1, height × width × 3; black outside the picture. */
        float[] pixels(RgbImage img, int n) {
            float[] t = new float[n * n * 3];
            int over = Math.max(1, Math.min(4, (int) Math.round(side / n)));   // averages the pixels each output one covers
            for (int y = 0, o = 0; y < n; y++) {
                for (int x = 0; x < n; x++, o += 3) {
                    float r = 0, g = 0, b = 0;
                    for (int sy = 0; sy < over; sy++) for (int sx = 0; sx < over; sx++) {
                        double u = (x + (sx + 0.5) / over) / n, v = (y + (sy + 0.5) / over) / n;
                        int ix = (int) Math.floor(px(u, v)), iy = (int) Math.floor(py(u, v));
                        if (ix < 0 || iy < 0 || ix >= img.width || iy >= img.height) continue;
                        int c = img.argb[iy * img.width + ix];
                        r += c >> 16 & 255; g += c >> 8 & 255; b += c & 255;
                    }
                    float k = 1 / (255f * over * over);
                    t[o] = r * k; t[o + 1] = g * k; t[o + 2] = b * k;
                }
            }
            return t;
        }
    }

    /** Angle in degrees between segments a→b and b→c of 3-D points: 0 is straight, 180 is folded back. */
    static double bend(float[] p, int a, int b, int c) {
        double dot = 0, n1 = 0, n2 = 0;
        for (int k = 0; k < 3; k++) {
            double v = p[3 * b + k] - p[3 * a + k], w = p[3 * c + k] - p[3 * b + k];
            dot += v * w; n1 += v * v; n2 += w * w;
        }
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dot / Math.max(1e-9, Math.sqrt(n1 * n2))))));
    }
}
