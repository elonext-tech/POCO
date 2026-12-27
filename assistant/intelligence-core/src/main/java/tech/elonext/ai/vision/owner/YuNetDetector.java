package tech.elonext.ai.vision.owner;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.Tensor;

/**
 * Face detection with YuNet (OpenCV Zoo, face_detection_yunet_2023mar, MIT), decoded exactly as OpenCV's
 * FaceDetectorYN does: BGR pixels 0–255 without normalization, three strides (8, 16, 32), score = √(cls·obj) with
 * both clamped to [0, 1], boxes from the anchor plus exp() of the size, landmarks from the anchor, then NMS.
 * The ONNX file has a fixed 640×640 input, so the picture is scaled into it and padded with black at the bottom
 * and right. YuNet sees faces of roughly 10–300 px of its input, so a close selfie is looked at a second time with
 * the picture at half that size; that pass only adds faces the first one missed.
 */
public final class YuNetDetector {
    public static final int INPUT = 640;
    public static final String[] OUTPUTS = {"cls_8", "cls_16", "cls_32", "obj_8", "obj_16", "obj_32",
        "bbox_8", "bbox_16", "bbox_32", "kps_8", "kps_16", "kps_32"};
    private static final int[] STRIDES = {8, 16, 32};

    public static final class Settings {
        /** OpenCV's default score threshold for FaceDetectorYN (0.9) and NMS IoU (0.3). */
        public double score = 0.9, nms = 0.3;
        public int topK = 20;
        /** Longest side of the picture inside the 640×640 input on each pass. */
        public int[] passes = {640, 320};
    }

    private final MultiTensorModel model;
    private final Settings settings;

    public YuNetDetector(MultiTensorModel model, Settings settings) {
        this.model = model;
        this.settings = settings;
    }

    /**
     * Faces in picture pixels. The first (largest) pass wins: a face it found keeps its more precise landmarks, and a
     * later pass only adds faces that no earlier pass found (the close-up ones), whatever their score.
     */
    public List<FaceBox> detect(RgbImage img) throws IOException {
        List<FaceBox> keep = new ArrayList<>();
        for (int side : settings.passes) {
            double scale = (double) side / Math.max(img.width, img.height);
            int w = Math.max(1, Math.min(INPUT, (int) Math.round(img.width * scale))), h = Math.max(1, Math.min(INPUT, (int) Math.round(img.height * scale)));
            Tensor[] out = model.run(input(img.resize(w, h)), OUTPUTS);
            float[][] raw = new float[out.length][];
            for (int i = 0; i < out.length; i++) raw[i] = out[i].data;
            List<FaceBox> pass = new ArrayList<>();
            for (FaceBox f : decode(raw, INPUT, settings.score)) pass.add(f.scaled((double) img.width / w));
            for (FaceBox f : nms(pass, settings.nms, settings.topK)) {
                boolean known = false;
                for (FaceBox k : keep) if (f.iou(k) > settings.nms) { known = true; break; }
                if (!known && keep.size() < settings.topK) keep.add(f);
            }
        }
        return keep;
    }

    /** The picture (at most 640×640) in the top-left corner of a black 640×640 BGR float tensor. */
    static Tensor input(RgbImage img) {
        int plane = INPUT * INPUT;
        float[] t = new float[3 * plane];
        for (int y = 0; y < img.height; y++) {
            for (int x = 0; x < img.width; x++) {
                int c = img.argb[y * img.width + x], o = y * INPUT + x;
                t[o] = c & 255;
                t[plane + o] = c >> 8 & 255;
                t[2 * plane + o] = c >> 16 & 255;
            }
        }
        return new Tensor(t, 1, 3, INPUT, INPUT);
    }

    /** Decodes the twelve outputs (in {@link #OUTPUTS} order) of a square input of the given size. */
    public static List<FaceBox> decode(float[][] out, int size, double threshold) {
        List<FaceBox> faces = new ArrayList<>();
        for (int s = 0; s < STRIDES.length; s++) {
            int stride = STRIDES[s], cols = size / stride, rows = size / stride;
            float[] cls = out[s], obj = out[3 + s], bbox = out[6 + s], kps = out[9 + s];
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < cols; c++) {
                    int idx = r * cols + c;
                    double score = Math.sqrt(clamp(cls[idx]) * clamp(obj[idx]));
                    if (score < threshold) continue;
                    double cx = (c + bbox[idx * 4]) * stride, cy = (r + bbox[idx * 4 + 1]) * stride;
                    double w = Math.exp(bbox[idx * 4 + 2]) * stride, h = Math.exp(bbox[idx * 4 + 3]) * stride;
                    float[] k = new float[10];
                    for (int n = 0; n < 5; n++) {
                        k[2 * n] = (kps[idx * 10 + 2 * n] + c) * stride;
                        k[2 * n + 1] = (kps[idx * 10 + 2 * n + 1] + r) * stride;
                    }
                    faces.add(new FaceBox((float) (cx - w / 2), (float) (cy - h / 2), (float) w, (float) h, (float) score, k));
                }
            }
        }
        return faces;
    }

    private static double clamp(float v) { return Math.max(0, Math.min(1, v)); }

    /** Greedy non-maximum suppression, best score first. */
    public static List<FaceBox> nms(List<FaceBox> in, double iou, int topK) {
        List<FaceBox> sorted = new ArrayList<>(in);
        Collections.sort(sorted, (a, b) -> Float.compare(b.score, a.score));
        List<FaceBox> keep = new ArrayList<>();
        for (FaceBox f : sorted) {
            boolean ok = true;
            for (FaceBox k : keep) if (f.iou(k) > iou) { ok = false; break; }
            if (ok) keep.add(f);
            if (keep.size() >= topK) break;
        }
        return keep;
    }
}
