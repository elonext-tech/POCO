package tech.elonext.ai.vision;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The text read from one page or image: lines with their position and confidence, grouped into blocks in
 * reading order (columns before rows). Low-confidence lines are marked uncertain instead of being guessed.
 */
public final class OcrPage {
    public static final class Line {
        public final String text;
        public final double confidence, minCharConfidence;
        public final double x0, y0, x1, y1;
        public final boolean uncertain;

        public Line(String text, double confidence, double minChar, double x0, double y0, double x1, double y1, boolean uncertain) {
            this.text = text; this.confidence = confidence; this.minCharConfidence = minChar;
            this.x0 = x0; this.y0 = y0; this.x1 = x1; this.y1 = y1; this.uncertain = uncertain;
        }

        public double height() { return y1 - y0; }
        public double centerY() { return (y0 + y1) / 2; }
    }

    public final int width, height;
    /** How far the page was found turned (degrees clockwise) and undone before reading; 0 when upright. */
    public final int rotation;
    /** Blocks in reading order; each block is a list of rows; each row its segments left to right. */
    public final List<List<List<Line>>> blocks;

    public OcrPage(int width, int height, int rotation, List<List<List<Line>>> blocks) {
        this.width = width;
        this.height = height;
        this.rotation = rotation;
        this.blocks = Collections.unmodifiableList(blocks);
    }

    public List<Line> lines() {
        List<Line> out = new ArrayList<>();
        for (List<List<Line>> b : blocks) for (List<Line> r : b) out.addAll(r);
        return out;
    }

    /** Text in reading order: segments of a row joined by a space, rows by a line break, blocks by a blank line. */
    public String text() {
        StringBuilder sb = new StringBuilder();
        for (List<List<Line>> b : blocks) {
            if (sb.length() > 0) sb.append("\n\n");
            for (int r = 0; r < b.size(); r++) {
                if (r > 0) sb.append('\n');
                List<Line> row = b.get(r);
                for (int i = 0; i < row.size(); i++) {
                    if (i > 0) sb.append(' ');
                    sb.append(row.get(i).text);
                }
            }
        }
        return sb.toString();
    }

    public double meanConfidence() {
        double s = 0, chars = 0;
        for (Line l : lines()) { s += l.confidence * l.text.length(); chars += l.text.length(); }
        return chars == 0 ? 0 : s / chars;
    }

    public List<Line> uncertainLines() {
        List<Line> out = new ArrayList<>();
        for (Line l : lines()) if (l.uncertain) out.add(l);
        return out;
    }

    public int characters() {
        int n = 0;
        for (Line l : lines()) n += l.text.length();
        return n;
    }
}
