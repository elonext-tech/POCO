package tech.elonext.ai.vision;

import java.nio.ByteBuffer;

/** Camera pictures (YUV 4:2:0, any row and pixel stride, full-range BT.601 as Android's cameras deliver) to RGB. */
public final class Yuv {
    private Yuv() {}

    public static RgbImage toRgb(ByteBuffer y, int yRow, int yStep, ByteBuffer u, ByteBuffer v, int uvRow, int uvStep, int width, int height) {
        int[] p = new int[width * height];
        for (int r = 0; r < height; r++) {
            for (int c = 0; c < width; c++) {
                int l = y.get(r * yRow + c * yStep) & 255, k = (r >> 1) * uvRow + (c >> 1) * uvStep;
                int cb = (u.get(k) & 255) - 128, cr = (v.get(k) & 255) - 128;
                p[r * width + c] = 0xFF000000 | clamp(l + 1.402 * cr) << 16 | clamp(l - 0.344136 * cb - 0.714136 * cr) << 8 | clamp(l + 1.772 * cb);
            }
        }
        return new RgbImage(width, height, p);
    }

    private static int clamp(double v) { return v <= 0 ? 0 : v >= 255 ? 255 : (int) (v + 0.5); }
}
