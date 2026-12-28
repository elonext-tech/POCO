package tech.elonext.ai.vision.owner;

import tech.elonext.ai.vision.RgbImage;

/**
 * Five-point alignment to SFace's 112×112 template, as OpenCV's FaceRecognizerSF.alignCrop does: the least-squares
 * similarity (scale, rotation, shift; no reflection) from the detected landmarks to the template, then a bilinear
 * affine warp with black outside the picture.
 */
public final class FaceAligner {
    private FaceAligner() {}

    public static final int SIZE = 112;
    /** Landmark positions in the 112×112 crop (OpenCV face_recognize.cpp). */
    public static final double[] TEMPLATE = {38.2946, 51.6963, 73.5318, 51.5014, 56.0252, 71.7366, 41.5493, 92.3655, 70.7299, 92.2041};

    /**
     * Row-major 2×3 matrix {a, −b, tx, b, a, ty} that maps the landmarks onto the template with the least squared error
     * (the Umeyama solution restricted to 2-D similarities).
     */
    public static double[] similarity(float[] k) {
        double sx = 0, sy = 0, dx = 0, dy = 0;
        for (int i = 0; i < 5; i++) { sx += k[2 * i]; sy += k[2 * i + 1]; dx += TEMPLATE[2 * i]; dy += TEMPLATE[2 * i + 1]; }
        sx /= 5; sy /= 5; dx /= 5; dy /= 5;
        double num1 = 0, num2 = 0, den = 0;
        for (int i = 0; i < 5; i++) {
            double px = k[2 * i] - sx, py = k[2 * i + 1] - sy, qx = TEMPLATE[2 * i] - dx, qy = TEMPLATE[2 * i + 1] - dy;
            num1 += px * qx + py * qy;
            num2 += px * qy - py * qx;
            den += px * px + py * py;
        }
        if (den < 1e-9) throw new IllegalArgumentException("pontos do rosto coincidentes");
        double a = num1 / den, b = num2 / den;
        return new double[] {a, -b, dx - (a * sx - b * sy), b, a, dy - (b * sx + a * sy)};
    }

    /** The 112×112 face crop for SFace. */
    public static RgbImage align(RgbImage img, float[] landmarks) {
        double[] m = similarity(landmarks);
        // Inverse of [a −b; b a]: [a b; −b a] / (a² + b²).
        double a = m[0], b = m[3], d = a * a + b * b;
        double ia = a / d, ib = b / d;
        int[] p = new int[SIZE * SIZE];
        for (int v = 0; v < SIZE; v++) {
            for (int u = 0; u < SIZE; u++) {
                double x = u - m[2], y = v - m[5];
                p[v * SIZE + u] = sample(img, ia * x + ib * y, -ib * x + ia * y);
            }
        }
        return new RgbImage(SIZE, SIZE, p);
    }

    /** Bilinear sample at integer-centred coordinates (OpenCV's convention), black outside. */
    private static int sample(RgbImage img, double fx, double fy) {
        int x0 = (int) Math.floor(fx), y0 = (int) Math.floor(fy);
        double ax = fx - x0, ay = fy - y0;
        double r = 0, g = 0, bl = 0;
        for (int j = 0; j < 2; j++) {
            for (int i = 0; i < 2; i++) {
                int x = x0 + i, y = y0 + j;
                double wgt = (i == 0 ? 1 - ax : ax) * (j == 0 ? 1 - ay : ay);
                if (wgt == 0 || x < 0 || y < 0 || x >= img.width || y >= img.height) continue;
                int c = img.argb[y * img.width + x];
                r += wgt * (c >> 16 & 255); g += wgt * (c >> 8 & 255); bl += wgt * (c & 255);
            }
        }
        return 0xFF000000 | (int) Math.round(r) << 16 | (int) Math.round(g) << 8 | (int) Math.round(bl);
    }
}
