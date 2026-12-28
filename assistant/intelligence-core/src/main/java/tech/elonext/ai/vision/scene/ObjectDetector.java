package tech.elonext.ai.vision.scene;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.Tensor;
import tech.elonext.ai.vision.TensorModel;

/**
 * Object detection with YOLOX (Megvii, Apache-2.0, release 0.1.1rc0), decoded as its own onnx_inference.py does: BGR
 * pixels 0–255 without normalization, the picture in the top-left corner over grey 114, three strides (8, 16, 32), box
 * from the grid cell plus exp() of the size, score = object · class, then NMS inside each class.
 */
public final class ObjectDetector {
    public static final int CLASSES = 80;
    /** Below this nothing is kept; {@link SceneAnswer} decides what is said with certainty and what "parece". */
    public static final double FLOOR = 0.25;
    static final double NMS = 0.45;
    private static final int[] STRIDES = {8, 16, 32};
    private static final int MAX = 100;

    private final TensorModel model;
    private final int size;

    /** @param size side of the model's square input: 416 for nano and tiny */
    public ObjectDetector(TensorModel model, int size) { this.model = model; this.size = size; }

    /** Objects in picture pixels, best score first. */
    public List<SeenObject> detect(RgbImage img) throws IOException {
        double scale = Math.min((double) size / img.width, (double) size / img.height);
        int w = Math.max(1, (int) (img.width * scale)), h = Math.max(1, (int) (img.height * scale));
        List<SeenObject> out = new ArrayList<>();
        for (SeenObject o : nms(decode(model.run(input(img.resize(w, h), size)).data, size, FLOOR), NMS)) {
            float x0 = clamp(o.x / scale, img.width), y0 = clamp(o.y / scale, img.height);
            float x1 = clamp((o.x + o.w) / scale, img.width), y1 = clamp((o.y + o.h) / scale, img.height);
            if (x1 - x0 >= 1 && y1 - y0 >= 1) out.add(new SeenObject(o.cls, o.score, x0, y0, x1 - x0, y1 - y0));
        }
        return out;
    }

    private static float clamp(double v, int max) { return (float) Math.max(0, Math.min(max, v)); }

    static Tensor input(RgbImage img, int size) {
        int plane = size * size;
        float[] t = new float[3 * plane];
        java.util.Arrays.fill(t, 114);
        for (int y = 0; y < img.height; y++) {
            for (int x = 0; x < img.width; x++) {
                int c = img.argb[y * img.width + x], o = y * size + x;
                t[o] = c & 255;
                t[plane + o] = c >> 8 & 255;
                t[2 * plane + o] = c >> 16 & 255;
            }
        }
        return new Tensor(t, 1, 3, size, size);
    }

    /** Raw output (cells × 85: cx, cy, w, h, object, 80 classes) to boxes in input pixels, best class of each cell. */
    public static List<SeenObject> decode(float[] out, int size, double threshold) {
        List<SeenObject> found = new ArrayList<>();
        int row = 5 + CLASSES, i = 0, cells = 0;
        for (int stride : STRIDES) cells += (size / stride) * (size / stride);
        if (out.length != cells * row) throw new IllegalArgumentException("saída do detector não confere com a entrada de " + size);
        for (int stride : STRIDES) {
            int n = size / stride;
            for (int gy = 0; gy < n; gy++) {
                for (int gx = 0; gx < n; gx++, i += row) {
                    float obj = out[i + 4];
                    if (obj < threshold) continue;
                    int best = 0;
                    for (int c = 1; c < CLASSES; c++) if (out[i + 5 + c] > out[i + 5 + best]) best = c;
                    float score = obj * out[i + 5 + best];
                    if (score < threshold) continue;
                    double w = Math.exp(out[i + 2]) * stride, h = Math.exp(out[i + 3]) * stride;
                    double cx = (out[i] + gx) * stride, cy = (out[i + 1] + gy) * stride;
                    found.add(new SeenObject(best, score, (float) (cx - w / 2), (float) (cy - h / 2), (float) w, (float) h));
                }
            }
        }
        return found;
    }

    /** Greedy non-maximum suppression inside each class, best score first. */
    public static List<SeenObject> nms(List<SeenObject> in, double iou) {
        List<SeenObject> sorted = new ArrayList<>(in), keep = new ArrayList<>();
        Collections.sort(sorted, (a, b) -> Float.compare(b.score, a.score));
        for (SeenObject o : sorted) {
            boolean ok = true;
            for (SeenObject k : keep) if (k.cls == o.cls && o.iou(k) > iou) { ok = false; break; }
            if (ok) keep.add(o);
            if (keep.size() >= MAX) break;
        }
        return keep;
    }
}
