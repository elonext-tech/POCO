package tech.elonext.ai.onnx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.vision.ImageClassifier;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.scene.ObjectDetector;
import tech.elonext.ai.vision.scene.PointedObject;
import tech.elonext.ai.vision.scene.Scene;

/**
 * Capability 77, "o que é isso?", measured as image classification with the catalog's YOLOX tiny on the host's ONNX
 * Runtime (x86, not the phone). Pictures: COCO val2017 (YOLOX trained on train2017) restricted to CC BY 2.0, CC BY-SA 2.0
 * and "no known copyright restrictions"; in each, the largest annotated object (≥ 80 px a side) of a class, at most 30
 * per class, cropped with a quarter of its size around it, as when the camera is pointed at it. Right = the class COCO
 * annotated. Index and pictures are downloaded apart (index.tsv: file, class, box, licence, source), never committed.
 * Two pictures ImageIO does not read (000000205289 greyscale, 000000455597) were re-saved as RGB JPEG. Even rows calibrate the limit ({@link PointedObject#SURE}), odd rows are reported.
 * Run: -Delx.ort=… -Delx.see=<dir with objects-tiny.onnx> -Delx.classify.images=<dir with index.tsv and images/>
 * [-Delx.classify.model=<mobilenetv3_large_100_Opset17.onnx> for the combined decision; -Delx.classify.calibrateOnly=true
 * prints only the calibration sweep, so the limits are chosen without seeing the test half]
 */
class ImageClassifyIT {
    static final List<String> COCO = Arrays.asList("person", "bicycle", "car", "motorcycle", "airplane", "bus", "train", "truck", "boat", "traffic light",
        "fire hydrant", "stop sign", "parking meter", "bench", "bird", "cat", "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe", "backpack",
        "umbrella", "handbag", "tie", "suitcase", "frisbee", "skis", "snowboard", "sports ball", "kite", "baseball bat", "baseball glove", "skateboard", "surfboard",
        "tennis racket", "bottle", "wine glass", "cup", "fork", "knife", "spoon", "bowl", "banana", "apple", "sandwich", "orange", "broccoli", "carrot", "hot dog",
        "pizza", "donut", "cake", "chair", "couch", "potted plant", "bed", "dining table", "toilet", "tv", "laptop", "mouse", "remote", "keyboard", "cell phone",
        "microwave", "oven", "toaster", "sink", "refrigerator", "book", "clock", "vase", "scissors", "teddy bear", "hair drier", "toothbrush");
    /** 90 % was asked first: on the calibration half only 0.95 reached it, answering 4.7 % of the pictures; 85 % is kept. */
    static final double TARGET = 0.85;

    static final class Seen {
        final int truth;
        final List<Integer> ranked;
        final Scene.Item main;
        Seen(int truth, List<Integer> ranked, Scene.Item main) { this.truth = truth; this.ranked = ranked; this.main = main; }
        boolean top1() { return !ranked.isEmpty() && ranked.get(0) == truth; }
        boolean top5() { return ranked.contains(truth); }
        boolean answered(double limit) { return main != null && main.other < 0 && main.box.score >= limit; }
    }

    @Test void pointedObjectAsClassifier() throws IOException {
        File model = SeeFiles.model("objects-tiny.onnx");
        String dir = System.getProperty("elx.classify.images", "");
        org.junit.jupiter.api.Assumptions.assumeTrue(!dir.isEmpty() && new File(dir, "index.tsv").isFile(), "conjunto de classificação ausente");
        List<String[]> rows = new ArrayList<>();
        for (String l : Files.readAllLines(new File(dir, "index.tsv").toPath(), StandardCharsets.UTF_8)) if (!l.startsWith("#") && !l.isEmpty()) rows.add(l.split("\t"));
        rows.sort((a, b) -> a[0].compareTo(b[0]));
        List<Seen> cal = new ArrayList<>(), test = new ArrayList<>();
        long nanos = 0;
        try (OnnxSession s = OnnxSession.open(model, 2, false)) {
            ObjectDetector d = new ObjectDetector(s, 416);
            for (int r = 0; r < rows.size(); r++) {
                String[] row = rows.get(r);
                int truth = COCO.indexOf(row[1]);
                assertTrue(truth >= 0, row[1]);
                RgbImage pic = SeeFiles.load(new File(dir, "images/" + row[0]));
                int[] b = Arrays.stream(row[2].split(",")).mapToInt(Integer::parseInt).toArray();
                int mx = b[2] / 4, my = b[3] / 4;
                long t0 = System.nanoTime();
                RgbImage img = pic.crop(b[0] - mx, b[1] - my, b[2] + 2 * mx, b[3] + 2 * my);
                Scene sc = new Scene(d.detect(img), img.width, img.height, false);
                nanos += System.nanoTime() - t0;
                (r % 2 == 0 ? cal : test).add(new Seen(truth, PointedObject.ranked(sc), PointedObject.main(sc)));
            }
        }
        double chosen = Double.NaN;
        StringBuilder sweep = new StringBuilder();
        for (int k = 35; k <= 95; k += 5) {
            double t = k / 100.0;
            double[] p = answered(cal, t);
            sweep.append(String.format(Locale.ROOT, " %.2f:%.3f/%.3f", t, p[0], p[1]));
            if (Double.isNaN(chosen) && p[0] >= TARGET) chosen = t;
        }
        double[] cut = answered(test, PointedObject.SURE);
        System.out.println(String.format(Locale.ROOT, "ImageClassifyIT %d imagens (%d calibração, %d teste), %.1f ms/imagem (host, 2 threads)", rows.size(), cal.size(), test.size(), nanos / 1e6 / rows.size()));
        System.out.println("ImageClassifyIT calibração limite:precisão/cobertura" + sweep + " → escolhido " + chosen);
        for (String[] h : new String[][] {{"calibração", "0"}, {"teste", "1"}}) {
            List<Seen> l = h[1].equals("0") ? cal : test;
            double[] a = answered(l, PointedObject.SURE);
            System.out.println(String.format(Locale.ROOT, "ImageClassifyIT %s: top-1 %.3f, top-5 %.3f, nada reconhecido %.3f; com abstenção (%.2f): responde %.3f, acerta %.3f das respostas",
                h[0], rate(l, 1), rate(l, 5), rate(l, 0), PointedObject.SURE, a[1], a[0]));
        }
        assertEquals(chosen, PointedObject.SURE, 1e-9, "o limite do código é o escolhido na metade de calibração");
        assertTrue(rate(test, 1) > 0.5 && cut[0] >= 0.8, "classificação no teste muito abaixo do esperado");
    }

    /** Precision of the answers given and share of pictures answered, at this limit. */
    static double[] answered(List<Seen> l, double limit) {
        int n = 0, ok = 0;
        for (Seen s : l) if (s.answered(limit)) { n++; if (s.top1()) ok++; }
        return new double[] {n == 0 ? 0 : (double) ok / n, (double) n / l.size()};
    }

    static double rate(List<Seen> l, int k) {
        int n = 0;
        for (Seen s : l) if (k == 1 ? s.top1() : k == 5 ? s.top5() : s.ranked.isEmpty()) n++;
        return (double) n / l.size();
    }

    /** Calibration precision the combined limits must reach (90 % asked on the test half, plus a margin for 379 pictures). */
    static final double COMBINED_TARGET = 0.92;
    static final double[] AGREE = {0, 0.2, 0.4, 0.6}, DETECTOR = {0.85, 0.90, 0.95, 2}, CLASSIFIER = {0.7, 0.8, 0.9, 0.95, 2};

    static final class Both {
        final int truth;
        final Scene.Item main;
        final ImageClassifier.Result r;
        Both(int truth, Scene.Item main, ImageClassifier.Result r) { this.truth = truth; this.main = main; this.r = r; }
    }

    @Test void detectorAndClassifierCombined() throws IOException {
        File det = SeeFiles.model("objects-tiny.onnx");
        String dir = System.getProperty("elx.classify.images", ""), cm = System.getProperty("elx.classify.model", "");
        org.junit.jupiter.api.Assumptions.assumeTrue(!dir.isEmpty() && new File(dir, "index.tsv").isFile(), "conjunto de classificação ausente");
        org.junit.jupiter.api.Assumptions.assumeTrue(!cm.isEmpty() && new File(cm).isFile(), "classificador ausente");
        boolean calibrateOnly = Boolean.getBoolean("elx.classify.calibrateOnly");
        List<String[]> rows = new ArrayList<>();
        for (String l : Files.readAllLines(new File(dir, "index.tsv").toPath(), StandardCharsets.UTF_8)) if (!l.startsWith("#") && !l.isEmpty()) rows.add(l.split("\t"));
        rows.sort((a, b) -> a[0].compareTo(b[0]));
        List<Both> cal = new ArrayList<>(), test = new ArrayList<>();
        long detNanos = 0, clsNanos = 0;
        try (OnnxSession s = OnnxSession.open(det, 2, false); OnnxSession c = OnnxSession.open(new File(cm), 2, false)) {
            ObjectDetector d = new ObjectDetector(s, 416);
            ImageClassifier k = new ImageClassifier(c);
            for (int r = 0; r < rows.size(); r++) {
                String[] row = rows.get(r);
                int truth = COCO.indexOf(row[1]);
                RgbImage pic = SeeFiles.load(new File(dir, "images/" + row[0]));
                int[] b = Arrays.stream(row[2].split(",")).mapToInt(Integer::parseInt).toArray();
                int mx = b[2] / 4, my = b[3] / 4;
                RgbImage img = pic.crop(b[0] - mx, b[1] - my, b[2] + 2 * mx, b[3] + 2 * my);
                long t0 = System.nanoTime();
                Scene sc = new Scene(d.detect(img), img.width, img.height, false);
                long t1 = System.nanoTime();
                ImageClassifier.Result res = k.classify(img);
                clsNanos += System.nanoTime() - t1;
                detNanos += t1 - t0;
                (r % 2 == 0 ? cal : test).add(new Both(truth, PointedObject.main(sc), res));
            }
        }
        double[] best = null;
        double bestP = 0, bestC = -1;
        StringBuilder sweep = new StringBuilder();
        for (double a : AGREE) for (double dd : DETECTOR) for (double cc : CLASSIFIER) {
            double[] p = combined(cal, a, dd, cc);
            if (p[0] >= 0.85) sweep.append(String.format(Locale.ROOT, " %.1f/%.2f/%.2f:%.3f/%.3f", a, dd, cc, p[0], p[1]));
            if (p[0] >= COMBINED_TARGET && (p[1] > bestC || p[1] == bestC && p[0] > bestP)) { best = new double[] {a, dd, cc}; bestP = p[0]; bestC = p[1]; }
        }
        System.out.println(String.format(Locale.ROOT, "ImageClassifyIT combinado %d imagens; host x86, 2 threads: detector %.1f ms, classificador %.1f ms por imagem",
            rows.size(), detNanos / 1e6 / rows.size(), clsNanos / 1e6 / rows.size()));
        System.out.println("ImageClassifyIT combinado, calibração concorda/detector/classificador:precisão/cobertura (só ≥ 0,85)" + sweep);
        System.out.println("ImageClassifyIT combinado, escolhido na calibração (precisão ≥ " + COMBINED_TARGET + ", maior cobertura): "
            + (best == null ? "nenhum" : Arrays.toString(best) + String.format(Locale.ROOT, " → precisão %.3f, cobertura %.3f", bestP, bestC)));
        if (calibrateOnly) return;
        for (String[] h : new String[][] {{"calibração", "0"}, {"teste", "1"}}) {
            List<Both> l = h[1].equals("0") ? cal : test;
            double[] p = combined(l, PointedObject.AGREE, PointedObject.DETECTOR_ALONE, PointedObject.CLASSIFIER_ALONE);
            int mapped = 0, ok = 0, ok1 = 0;
            for (Both x : l) {
                if (!hasMapped(x.truth)) continue;
                mapped++;
                if (x.r.coco == x.truth) ok++;
                if (ImageClassifier.cocoOf(x.r.top5.get(0)) == x.truth) ok1++;
            }
            System.out.println(String.format(Locale.ROOT, "ImageClassifyIT combinado %s: responde %.3f (%d de %d), acerta %.3f das respostas; classificador sozinho nas %d fotos de classes mapeadas: top-1 por classe COCO somada %.3f, top-1 ImageNet mapeado %.3f",
                h[0], p[1], Math.round(p[1] * l.size()), l.size(), p[0], mapped, (double) ok / mapped, (double) ok1 / mapped));
        }
        assertTrue(best != null && best[0] == PointedObject.AGREE && best[1] == PointedObject.DETECTOR_ALONE && best[2] == PointedObject.CLASSIFIER_ALONE,
            "os limites do código são os escolhidos na metade de calibração");
    }

    static boolean hasMapped(int coco) {
        for (int i = 0; i < ImageClassifier.CLASSES; i++) if (ImageClassifier.cocoOf(i) == coco) return true;
        return false;
    }

    /** Precision of the answers and share of pictures answered by the combined decision. */
    static double[] combined(List<Both> l, double agree, double det, double cls) {
        int n = 0, ok = 0;
        for (Both b : l) {
            int c = PointedObject.decide(b.main, b.r, agree, det, cls);
            if (c < 0) continue;
            n++;
            if (c == b.truth) ok++;
        }
        return new double[] {n == 0 ? 0 : (double) ok / n, (double) n / l.size()};
    }
}
