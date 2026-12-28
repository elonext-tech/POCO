package tech.elonext.ai.vision;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Text-line recognition with a CTC model (PP-OCR rec): each line crop is resized to height 48 keeping its
 * proportions, normalized to [-1, 1] in BGR order, right-padded to the widest crop of its batch and decoded
 * greedily (best class per step, repeats collapsed, blanks dropped). Batches are formed by width so a long
 * line never forces a large padded tensor on short ones, and their size adapts to a pixel budget.
 */
public final class TextRecognizer {
    public static final int HEIGHT = 48;

    public static final class Result {
        public final String text;
        /** Mean probability of the emitted characters (0 when nothing was read). */
        public final double confidence;
        /** Lowest probability among the emitted characters: one unsure character makes a field uncertain. */
        public final double minCharConfidence;

        Result(String text, double confidence, double minChar) { this.text = text; this.confidence = confidence; this.minCharConfidence = minChar; }
    }

    private final TensorModel model;
    private final List<String> chars;
    private final int maxWidth;
    private final int batchColumns;

    /**
     * @param chars        the model's character list (class i+1 is chars.get(i); class 0 is the CTC blank)
     * @param maxWidth     widest input fed to the model; longer lines are compressed to it
     * @param batchColumns pixel columns per batch (batch count × padded width), the memory budget of one run
     */
    public TextRecognizer(TensorModel model, List<String> chars, int maxWidth, int batchColumns) {
        this.model = model;
        this.chars = chars;
        this.maxWidth = maxWidth;
        this.batchColumns = batchColumns;
    }

    /** Width a crop takes at height 48, bounded by [minWidth, maxWidth]. */
    static int targetWidth(int w, int h, int maxWidth) {
        return Math.max(8, Math.min(maxWidth, (int) Math.ceil(HEIGHT * (double) w / Math.max(1, h))));
    }

    public List<Result> recognize(List<RgbImage> crops) throws IOException {
        int n = crops.size();
        Result[] out = new Result[n];
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> Integer.compare(targetWidth(crops.get(a).width, crops.get(a).height, maxWidth),
                targetWidth(crops.get(b).width, crops.get(b).height, maxWidth)));
        int i = 0;
        while (i < n) {
            // Sorted by width: the batch's padded width is the width of its last (widest) crop.
            int j = i + 1;
            while (j < n) {
                int w = Math.max(320, targetWidth(crops.get(order[j]).width, crops.get(order[j]).height, maxWidth));
                if ((long) (j - i + 1) * w > batchColumns) break;
                j++;
            }
            int width = Math.max(320, targetWidth(crops.get(order[j - 1]).width, crops.get(order[j - 1]).height, maxWidth));
            int b = j - i;
            float[] data = new float[b * 3 * HEIGHT * width];
            for (int k = 0; k < b; k++) fill(data, k, width, crops.get(order[i + k]));
            Tensor t = model.run(new Tensor(data, b, 3, HEIGHT, width));
            int steps = t.dim(1), classes = t.dim(2);
            for (int k = 0; k < b; k++) out[order[i + k]] = decode(t.data, k * steps * classes, steps, classes, chars);
            i = j;
        }
        List<Result> list = new ArrayList<>(n);
        Collections.addAll(list, out);
        return list;
    }

    /** Writes crop k of the batch, resized to height 48, normalized to [-1, 1], BGR, zero (mid-gray) padded. */
    private void fill(float[] data, int k, int width, RgbImage crop) {
        int w = Math.min(width, targetWidth(crop.width, crop.height, maxWidth));
        RgbImage r = crop.resize(w, HEIGHT);
        int plane = HEIGHT * width, base = k * 3 * plane;
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < w; x++) {
                int c = r.argb[y * w + x], o = base + y * width + x;
                data[o] = (c & 255) / 127.5f - 1f;
                data[o + plane] = (c >> 8 & 255) / 127.5f - 1f;
                data[o + 2 * plane] = (c >> 16 & 255) / 127.5f - 1f;
            }
        }
    }

    /** Greedy CTC decoding of one sequence of {@code steps} × {@code classes} probabilities. */
    static Result decode(float[] p, int offset, int steps, int classes, List<String> chars) {
        StringBuilder sb = new StringBuilder();
        double sum = 0, min = 1;
        int count = 0, prev = 0;
        boolean spaceClass = classes == chars.size() + 2;
        for (int t = 0; t < steps; t++) {
            int base = offset + t * classes, best = 0;
            float bp = p[base];
            for (int c = 1; c < classes; c++) if (p[base + c] > bp) { bp = p[base + c]; best = c; }
            if (best != 0 && best != prev) {
                String ch = best <= chars.size() ? chars.get(best - 1) : (spaceClass && best == chars.size() + 1 ? " " : "");
                sb.append(ch);
                sum += bp;
                min = Math.min(min, bp);
                count++;
            }
            prev = best;
        }
        return new Result(sb.toString().trim(), count == 0 ? 0 : sum / count, count == 0 ? 0 : min);
    }

    /**
     * Reads the character list of a PaddleOCR model: the {@code character_dict} list of its inference.yml,
     * or a plain dictionary with one character per line.
     */
    public static List<String> dictionary(byte[] file) {
        String text = new String(file, StandardCharsets.UTF_8);
        int at = text.indexOf("character_dict:");
        List<String> out = new ArrayList<>();
        if (at < 0) {
            for (String line : text.split("\n", -1)) {
                String c = line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
                if (!c.isEmpty()) out.add(c);
            }
            return out;
        }
        String[] lines = text.substring(at).split("\n");
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            String t = line.trim();
            if (!t.startsWith("- ")) {
                if (t.isEmpty()) continue;
                break;
            }
            out.add(scalar(t.substring(2)));
        }
        return out;
    }

    /** One YAML scalar as PaddleOCR writes them: plain, 'single-quoted' or "double-quoted". */
    static String scalar(String v) {
        if (v.length() >= 2 && v.charAt(0) == '\'' && v.charAt(v.length() - 1) == '\'') return v.substring(1, v.length() - 1).replace("''", "'");
        if (v.length() >= 2 && v.charAt(0) == '"' && v.charAt(v.length() - 1) == '"') {
            String s = v.substring(1, v.length() - 1);
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c != '\\' || i + 1 >= s.length()) { b.append(c); continue; }
                char e = s.charAt(++i);
                if (e == 'n') b.append('\n');
                else if (e == 't') b.append('\t');
                else if (e == 'u' && i + 4 < s.length()) { b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 4; }
                else if (e == 'x' && i + 2 < s.length()) { b.append((char) Integer.parseInt(s.substring(i + 1, i + 3), 16)); i += 2; }
                else b.append(e);
            }
            return b.toString();
        }
        return v;
    }
}
