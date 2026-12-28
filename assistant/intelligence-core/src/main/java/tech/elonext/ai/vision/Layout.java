package tech.elonext.ai.vision;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Reading order for positioned text (OCR lines or PDF text runs) by recursive XY-cut: a region is split at
 * a clear vertical gutter only when both sides are wide enough to be text columns (so the labels and values
 * of a form or the cells of a table stay on their rows), otherwise at horizontal gaps of at least about a
 * line height; leaves are grouped into rows by vertical overlap and read left to right.
 */
public final class Layout {
    private Layout() {}

    /** Gap (in median line heights) that separates bands top to bottom. */
    static final double BAND_GAP = 0.9;
    /** Minimum gutter width and minimum column width, in median line heights. */
    static final double GUTTER = 1.0, COLUMN = 8.0;

    public static List<List<List<OcrPage.Line>>> blocks(List<OcrPage.Line> lines) {
        List<List<List<OcrPage.Line>>> out = new ArrayList<>();
        if (lines.isEmpty()) return out;
        double[] h = new double[lines.size()];
        for (int i = 0; i < h.length; i++) h[i] = Math.max(1, lines.get(i).height());
        Arrays.sort(h);
        cut(new ArrayList<>(lines), h[h.length / 2], out, 0);
        return out;
    }

    private static void cut(List<OcrPage.Line> items, double lh, List<List<List<OcrPage.Line>>> out, int depth) {
        if (items.size() > 1 && depth < 32) {
            List<List<OcrPage.Line>> cols = split(items, false, GUTTER * lh);
            if (cols.size() > 1 && allWide(cols, COLUMN * lh)) {
                for (List<OcrPage.Line> c : cols) cut(c, lh, out, depth + 1);
                return;
            }
            List<List<OcrPage.Line>> bands = split(items, true, BAND_GAP * lh);
            if (bands.size() > 1) {
                for (List<OcrPage.Line> b : bands) cut(b, lh, out, depth + 1);
                return;
            }
        }
        out.add(rows(items));
    }

    private static boolean allWide(List<List<OcrPage.Line>> cols, double min) {
        for (List<OcrPage.Line> c : cols) {
            double x0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE;
            for (OcrPage.Line l : c) { x0 = Math.min(x0, l.x0); x1 = Math.max(x1, l.x1); }
            if (x1 - x0 < min) return false;
        }
        return true;
    }

    /** Splits items at gaps ≥ minGap along y (horizontal bands) or along x (vertical columns). */
    private static List<List<OcrPage.Line>> split(List<OcrPage.Line> items, boolean alongY, double minGap) {
        List<OcrPage.Line> sorted = new ArrayList<>(items);
        Collections.sort(sorted, (a, b) -> Double.compare(alongY ? a.y0 : a.x0, alongY ? b.y0 : b.x0));
        List<List<OcrPage.Line>> groups = new ArrayList<>();
        List<OcrPage.Line> cur = new ArrayList<>();
        double end = -Double.MAX_VALUE;
        for (OcrPage.Line l : sorted) {
            double s = alongY ? l.y0 : l.x0, e = alongY ? l.y1 : l.x1;
            if (!cur.isEmpty() && s - end >= minGap) { groups.add(cur); cur = new ArrayList<>(); }
            cur.add(l);
            end = Math.max(end, e);
        }
        if (!cur.isEmpty()) groups.add(cur);
        return groups;
    }

    /** Groups a block into rows: a segment joins a row when it overlaps the row vertically by half its height. */
    static List<List<OcrPage.Line>> rows(List<OcrPage.Line> items) {
        List<OcrPage.Line> sorted = new ArrayList<>(items);
        Collections.sort(sorted, (a, b) -> Double.compare(a.centerY(), b.centerY()));
        List<List<OcrPage.Line>> rows = new ArrayList<>();
        List<OcrPage.Line> cur = new ArrayList<>();
        double top = 0, bottom = 0;
        for (OcrPage.Line l : sorted) {
            double overlap = Math.min(bottom, l.y1) - Math.max(top, l.y0);
            if (!cur.isEmpty() && overlap < 0.5 * Math.min(l.height(), bottom - top)) {
                rows.add(cur);
                cur = new ArrayList<>();
            }
            if (cur.isEmpty()) { top = l.y0; bottom = l.y1; }
            else { top = Math.min(top, l.y0); bottom = Math.max(bottom, l.y1); }
            cur.add(l);
        }
        if (!cur.isEmpty()) rows.add(cur);
        for (List<OcrPage.Line> r : rows) Collections.sort(r, (a, b) -> Double.compare(a.x0, b.x0));
        return rows;
    }
}
