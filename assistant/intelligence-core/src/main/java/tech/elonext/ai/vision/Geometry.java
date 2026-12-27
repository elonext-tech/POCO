package tech.elonext.ai.vision;

import java.util.Arrays;

/** Plane geometry for text boxes: convex hull, minimum-area rectangle and corner ordering. */
final class Geometry {
    private Geometry() {}

    /** Convex hull (Andrew's monotone chain) of n points; returns the hull as x0,y0,x1,y1,… counter-clockwise. */
    static double[] hull(double[] xs, double[] ys, int n) {
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        Arrays.sort(idx, (a, b) -> xs[a] != xs[b] ? Double.compare(xs[a], xs[b]) : Double.compare(ys[a], ys[b]));
        int[] h = new int[2 * n + 1];
        int k = 0;
        for (int i = 0; i < n; i++) {
            while (k >= 2 && cross(xs, ys, h[k - 2], h[k - 1], idx[i]) <= 0) k--;
            h[k++] = idx[i];
        }
        for (int i = n - 2, t = k + 1; i >= 0; i--) {
            while (k >= t && cross(xs, ys, h[k - 2], h[k - 1], idx[i]) <= 0) k--;
            h[k++] = idx[i];
        }
        int m = Math.max(1, k - 1);
        double[] out = new double[2 * m];
        for (int i = 0; i < m; i++) { out[2 * i] = xs[h[i]]; out[2 * i + 1] = ys[h[i]]; }
        return out;
    }

    private static double cross(double[] xs, double[] ys, int o, int a, int b) {
        return (xs[a] - xs[o]) * (ys[b] - ys[o]) - (ys[a] - ys[o]) * (xs[b] - xs[o]);
    }

    /**
     * Minimum-area rectangle enclosing a convex polygon (one of its sides lies on a hull edge).
     * Returns {cx, cy, w, h, angle}: w is measured along the direction angle (radians), h across it.
     */
    static double[] minAreaRect(double[] hull) {
        int n = hull.length / 2;
        if (n == 1) return new double[] {hull[0], hull[1], 0, 0, 0};
        double best = Double.MAX_VALUE;
        double[] rect = null;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            double ex = hull[2 * j] - hull[2 * i], ey = hull[2 * j + 1] - hull[2 * i + 1];
            double len = Math.hypot(ex, ey);
            if (len < 1e-9) continue;
            double ux = ex / len, uy = ey / len;
            double minU = Double.MAX_VALUE, maxU = -Double.MAX_VALUE, minV = Double.MAX_VALUE, maxV = -Double.MAX_VALUE;
            for (int k = 0; k < n; k++) {
                double px = hull[2 * k], py = hull[2 * k + 1];
                double u = px * ux + py * uy, v = -px * uy + py * ux;
                minU = Math.min(minU, u); maxU = Math.max(maxU, u);
                minV = Math.min(minV, v); maxV = Math.max(maxV, v);
            }
            double area = (maxU - minU) * (maxV - minV);
            if (area < best - 1e-9) {
                best = area;
                double cu = (minU + maxU) / 2, cv = (minV + maxV) / 2;
                rect = new double[] {cu * ux - cv * uy, cu * uy + cv * ux, maxU - minU, maxV - minV, Math.atan2(uy, ux)};
            }
        }
        return rect != null ? rect : new double[] {hull[0], hull[1], 0, 0, 0};
    }

    /** Corners of a rectangle ordered top-left, top-right, bottom-right, bottom-left (x0,y0,…,x3,y3). */
    static double[] corners(double[] r) {
        double ux = Math.cos(r[4]), uy = Math.sin(r[4]);
        double hw = r[2] / 2, hh = r[3] / 2;
        double[][] p = {
            {r[0] - ux * hw + uy * hh, r[1] - uy * hw - ux * hh},
            {r[0] + ux * hw + uy * hh, r[1] + uy * hw - ux * hh},
            {r[0] + ux * hw - uy * hh, r[1] + uy * hw + ux * hh},
            {r[0] - ux * hw - uy * hh, r[1] - uy * hw + ux * hh},
        };
        Arrays.sort(p, (a, b) -> Double.compare(a[0], b[0]));
        double[] tl = p[0][1] <= p[1][1] ? p[0] : p[1], bl = p[0][1] <= p[1][1] ? p[1] : p[0];
        double[] tr = p[2][1] <= p[3][1] ? p[2] : p[3], br = p[2][1] <= p[3][1] ? p[3] : p[2];
        return new double[] {tl[0], tl[1], tr[0], tr[1], br[0], br[1], bl[0], bl[1]};
    }

    /** True when (x, y) lies inside the rectangle {cx, cy, w, h, angle}. */
    static boolean inside(double[] r, double x, double y) {
        double ux = Math.cos(r[4]), uy = Math.sin(r[4]);
        double dx = x - r[0], dy = y - r[1];
        return Math.abs(dx * ux + dy * uy) <= r[2] / 2 && Math.abs(-dx * uy + dy * ux) <= r[3] / 2;
    }
}
