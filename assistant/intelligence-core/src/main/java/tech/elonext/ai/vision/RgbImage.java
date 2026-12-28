package tech.elonext.ai.vision;

/**
 * An 8-bit RGB image as packed 0xAARRGGBB pixels, independent of Android's Bitmap and of java.awt, so the
 * whole vision pipeline runs on the JVM. Android converts a Bitmap with getPixels; tests draw with AWT.
 * Operations return new images and never keep more than the source and the result in memory.
 */
public final class RgbImage {
    public static final long MAX_PIXELS = 40_000_000L;

    public final int width, height;
    public final int[] argb;

    public RgbImage(int width, int height, int[] argb) {
        if (width <= 0 || height <= 0 || (long) width * height > MAX_PIXELS) throw new IllegalArgumentException("dimensões inválidas: " + width + "x" + height);
        if (argb.length != width * height) throw new IllegalArgumentException("pixels não conferem com " + width + "x" + height);
        this.width = width;
        this.height = height;
        this.argb = argb;
    }

    public static RgbImage filled(int width, int height, int rgb) {
        int[] p = new int[width * height];
        java.util.Arrays.fill(p, 0xFF000000 | rgb);
        return new RgbImage(width, height, p);
    }

    public int pixel(int x, int y) { return argb[y * width + x]; }

    public long pixels() { return (long) width * height; }

    public RgbImage crop(int x, int y, int w, int h) {
        int x0 = Math.max(0, x), y0 = Math.max(0, y);
        int x1 = Math.min(width, x + w), y1 = Math.min(height, y + h);
        if (x1 <= x0 || y1 <= y0) throw new IllegalArgumentException("recorte fora da imagem");
        int cw = x1 - x0, ch = y1 - y0;
        int[] p = new int[cw * ch];
        for (int r = 0; r < ch; r++) System.arraycopy(argb, (y0 + r) * width + x0, p, r * cw, cw);
        return new RgbImage(cw, ch, p);
    }

    /** Bilinear resize. */
    public RgbImage resize(int w, int h) {
        if (w == width && h == height) return this;
        int[] p = new int[w * h];
        double sx = (double) width / w, sy = (double) height / h;
        for (int y = 0; y < h; y++) {
            double fy = (y + 0.5) * sy - 0.5;
            for (int x = 0; x < w; x++) p[y * w + x] = sample((x + 0.5) * sx - 0.5, fy);
        }
        return new RgbImage(w, h, p);
    }

    /** Rotates clockwise by quarter turns (1 = 90°, 2 = 180°, 3 = 270°). */
    public RgbImage rotate(int quarterTurns) {
        int q = ((quarterTurns % 4) + 4) % 4;
        if (q == 0) return this;
        int w = q == 2 ? width : height, h = q == 2 ? height : width;
        int[] p = new int[w * h];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int nx, ny;
                if (q == 1) { nx = height - 1 - y; ny = x; }
                else if (q == 2) { nx = width - 1 - x; ny = height - 1 - y; }
                else { nx = y; ny = width - 1 - x; }
                p[ny * w + nx] = argb[y * width + x];
            }
        }
        return new RgbImage(w, h, p);
    }

    /**
     * Samples the quadrilateral (x0,y0 top-left, x1,y1 top-right, x2,y2 bottom-right, x3,y3 bottom-left) into
     * a w×h image. Exact for rectangles and parallelograms (the boxes the detector produces).
     */
    public RgbImage warp(double[] quad, int w, int h) {
        int[] p = new int[w * h];
        for (int y = 0; y < h; y++) {
            double v = (y + 0.5) / h;
            double lx = quad[0] + (quad[6] - quad[0]) * v, ly = quad[1] + (quad[7] - quad[1]) * v;
            double rx = quad[2] + (quad[4] - quad[2]) * v, ry = quad[3] + (quad[5] - quad[3]) * v;
            for (int x = 0; x < w; x++) {
                double u = (x + 0.5) / w;
                p[y * w + x] = sample(lx + (rx - lx) * u - 0.5, ly + (ry - ly) * u - 0.5);
            }
        }
        return new RgbImage(w, h, p);
    }

    /** Bilinear sample with edge replication. */
    int sample(double fx, double fy) {
        if (fx < 0) fx = 0;
        if (fy < 0) fy = 0;
        if (fx > width - 1) fx = width - 1;
        if (fy > height - 1) fy = height - 1;
        int x0 = (int) fx, y0 = (int) fy;
        int x1 = Math.min(x0 + 1, width - 1), y1 = Math.min(y0 + 1, height - 1);
        double ax = fx - x0, ay = fy - y0;
        int c00 = argb[y0 * width + x0], c10 = argb[y0 * width + x1], c01 = argb[y1 * width + x0], c11 = argb[y1 * width + x1];
        int r = mix(c00 >> 16 & 255, c10 >> 16 & 255, c01 >> 16 & 255, c11 >> 16 & 255, ax, ay);
        int g = mix(c00 >> 8 & 255, c10 >> 8 & 255, c01 >> 8 & 255, c11 >> 8 & 255, ax, ay);
        int b = mix(c00 & 255, c10 & 255, c01 & 255, c11 & 255, ax, ay);
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    private static int mix(int a, int b, int c, int d, double ax, double ay) {
        double top = a + (b - a) * ax, bottom = c + (d - c) * ax;
        return (int) Math.round(top + (bottom - top) * ay);
    }

    /** Mean luminance 0..255, used to tell blank regions from content. */
    public double meanLuma() {
        long s = 0;
        for (int c : argb) s += (c >> 16 & 255) * 299 + (c >> 8 & 255) * 587 + (c & 255) * 114;
        return s / 1000.0 / argb.length;
    }

    /** Standard deviation of luminance: near zero for a blank page or an empty region. */
    public double lumaStdDev() {
        double mean = meanLuma(), s = 0;
        for (int c : argb) {
            double l = ((c >> 16 & 255) * 299 + (c >> 8 & 255) * 587 + (c & 255) * 114) / 1000.0 - mean;
            s += l * l;
        }
        return Math.sqrt(s / argb.length);
    }
}
