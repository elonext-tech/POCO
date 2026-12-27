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
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.scene.ObjectDetector;
import tech.elonext.ai.vision.scene.ObjectNames;
import tech.elonext.ai.vision.scene.Scene;
import tech.elonext.ai.vision.scene.SceneAnswer;
import tech.elonext.ai.vision.scene.SceneQuestion;
import tech.elonext.ai.vision.scene.SeenObject;

/**
 * YOLOX tiny (the one in the catalog) and nano (compared, not shipped) on the real ONNX Runtime of the host (x86, not the phone).
 * Pictures: dog.jpg (YOLOX repository) and a seeded draw of COCO val2017 with its labels; YOLOX was trained on
 * train2017, so these pictures were not in its training. Run: -Delx.ort=… -Delx.see=<models> -Delx.see.images=<misc, coco, labels>
 */
class ObjectsIT {
    static ObjectDetector detector(OnnxSession s) { return new ObjectDetector(s, 416); }

    static int count(List<SeenObject> l, int cls, double min) {
        int n = 0;
        for (SeenObject o : l) if (o.cls == cls && o.score >= min) n++;
        return n;
    }

    @ParameterizedTest @ValueSource(strings = {"objects-tiny.onnx", "objects-nano.onnx"})
    void dogBicycleAndCar(String name) throws IOException {
        RgbImage img = SeeFiles.load(SeeFiles.images("misc/dog.jpg"));
        try (OnnxSession s = OnnxSession.open(SeeFiles.model(name), 2, false)) {
            List<SeenObject> l = detector(s).detect(img);
            TreeSet<String> names = new TreeSet<>();
            for (SeenObject o : l) names.add(String.format(Locale.ROOT, "%s %.2f [%.0f,%.0f %.0fx%.0f]", ObjectNames.singular(o.cls), o.score, o.x, o.y, o.w, o.h));
            System.out.println("ObjectsIT " + name + " dog.jpg " + img.width + "x" + img.height + ": " + names);
            assertEquals(1, count(l, 16, 0.5), "um cachorro");
            assertEquals(1, count(l, 1, 0.5), "uma bicicleta");
        }
    }

    /** The sentences the owner would hear about real pictures. */
    @Test void sentencesOnRealPictures() throws IOException {
        File dir = SeeFiles.images("misc");
        try (OnnxSession s = OnnxSession.open(SeeFiles.model("objects-tiny.onnx"), 2, false)) {
            StringBuilder sb = new StringBuilder("ObjectsIT frases:");
            String[][] ask = {{"dog.jpg", "o que tem aqui?"}, {"dog.jpg", "tem uma bicicleta ai?"}, {"dog.jpg", "tem um cachorro ai?"}, {"dog.jpg", "cade o carro?"}, {"a_cats_and_dogs.jpg", "quantos gatos tem aqui?"},
                {"a_burger.jpg", "o que tem aqui?"}, {"street.png", "quantos carros tem?"}, {"street.png", "o que esta mais perto?"}, {"dog.jpg", "tem um aviao ai?"}};
            for (String[] a : ask) {
                RgbImage img = SeeFiles.load(new File(dir, a[0]));
                String t = SceneAnswer.answer(SceneQuestion.parse(tech.elonext.ai.util.Text.fold(a[1])), new Scene(detector(s).detect(img), img.width, img.height, false), null);
                sb.append(String.format("%n  %s \"%s\" → %s", a[0], a[1], t));
                if (a[1].contains("aviao")) assertEquals("Não vejo nenhum avião daqui.", t);
                if (a[1].contains("bicicleta")) assertTrue(t.startsWith("Tem sim"), t);
            }
            System.out.println(sb);
        }
    }

    /** Label rows: class and either cx cy w h or a polygon, all normalized. */
    static List<SeenObject> truth(File f, int w, int h) throws IOException {
        List<SeenObject> out = new ArrayList<>();
        if (!f.isFile()) return out;
        for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
            String[] p = line.trim().split(" ");
            if (p.length < 5) continue;
            float x0 = 1, y0 = 1, x1 = 0, y1 = 0;
            if (p.length == 5) {
                float cx = Float.parseFloat(p[1]), cy = Float.parseFloat(p[2]), bw = Float.parseFloat(p[3]), bh = Float.parseFloat(p[4]);
                x0 = cx - bw / 2; x1 = cx + bw / 2; y0 = cy - bh / 2; y1 = cy + bh / 2;
            } else for (int i = 1; i + 1 < p.length; i += 2) {
                float x = Float.parseFloat(p[i]), y = Float.parseFloat(p[i + 1]);
                x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y);
            }
            out.add(new SeenObject(Integer.parseInt(p[0]), 1, x0 * w, y0 * h, (x1 - x0) * w, (y1 - y0) * h));
        }
        return out;
    }

    /** How often a detection of each score band is right: what "vi" and "parece" may claim. */
    @ParameterizedTest @ValueSource(strings = {"objects-tiny.onnx", "objects-nano.onnx"})
    void scoreBandsOnCoco(String name) throws IOException {
        File model = SeeFiles.model(name), dir = SeeFiles.images("coco"), labels = SeeFiles.images("labels");
        File[] files = dir.listFiles((d, n) -> n.endsWith(".jpg"));
        Arrays.sort(files);
        double[] edges = {0.25, 0.35, 0.45, 0.55, 0.65, 0.8, 1.01};
        int[] right = new int[edges.length - 1], all = new int[edges.length - 1];
        int asked = 0, presentYes = 0, presentMaybe = 0, absentAsked = 0, absentYes = 0, absentMaybe = 0, countAsked = 0, countOk = 0, countNear = 0;
        double before = SeeFiles.rssMb(), ms = 0, worst = 0;
        try (OnnxSession s = OnnxSession.open(model, 2, false)) {
            ObjectDetector det = detector(s);
            det.detect(SeeFiles.load(files[0]));
            double loaded = SeeFiles.rssMb();
            for (File f : files) {
                RgbImage img = SeeFiles.load(f);
                long t = System.nanoTime();
                List<SeenObject> seen = det.detect(img);
                double took = (System.nanoTime() - t) / 1e6;
                ms += took; worst = Math.max(worst, took);
                List<SeenObject> truth = truth(new File(labels, f.getName().replace(".jpg", ".txt")), img.width, img.height);
                boolean[] used = new boolean[truth.size()];
                for (SeenObject o : seen) {
                    int b = 0;
                    while (o.score >= edges[b + 1]) b++;
                    all[b]++;
                    int hit = -1;
                    double best = 0.5;
                    for (int i = 0; i < used.length; i++) if (!used[i] && truth.get(i).cls == o.cls && truth.get(i).iou(o) >= best) { best = truth.get(i).iou(o); hit = i; }
                    if (hit >= 0) { used[hit] = true; right[b]++; }
                }
                for (int c = 0; c < ObjectDetector.CLASSES; c++) {
                    int there = count(truth, c, 0), sure = count(seen, c, Scene.SURE), maybe = count(seen, c, Scene.MAYBE);
                    if (there == 0) { absentAsked++; if (sure > 0) absentYes++; else if (maybe > 0) absentMaybe++; continue; }
                    asked++;
                    if (sure > 0) presentYes++; else if (maybe > 0) presentMaybe++;
                    if (c == ObjectNames.PERSON) { countAsked++; if (maybe == there) countOk++; if (Math.abs(maybe - there) <= Math.max(1, there / 5)) countNear++; }
                }
            }
            StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "ObjectsIT %s: %d fotos do COCO val2017; %.1f ms/foto (pior %.1f) no host x86, 2 threads; memória do modelo ≈ %.0f MB%n  acerto por faixa:", name, files.length, ms / files.length, worst, loaded - before));
            for (int b = 0; b < all.length; b++) sb.append(String.format(Locale.ROOT, " %.2f–%.2f %d/%d;", edges[b], Math.min(1, edges[b + 1]), right[b], all[b]));
            sb.append(String.format(Locale.ROOT, "%n  \"tem X?\" com X presente: sim %d, talvez %d, de %d; com X ausente: sim errado %d, talvez %d, de %d%n  contagem de pessoas: exata %d/%d, erro de no máximo 1 ou 20 %%: %d/%d",
                presentYes, presentMaybe, asked, absentYes, absentMaybe, absentAsked, countOk, countAsked, countNear, countAsked));
            System.out.println(sb);
        }
        assertTrue(files.length >= 50);
        assertTrue(right[all.length - 1] * 10 >= all[all.length - 1] * 8, "a faixa mais alta acerta pelo menos 8 em 10");
    }
}
