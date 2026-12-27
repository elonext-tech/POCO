package tech.elonext.ai.vision.scene;

import java.util.ArrayList;
import java.util.List;
import tech.elonext.ai.vision.ImageClassifier;

/**
 * Capability 77, "o que é isso?": the object the camera is pointed at, classified by the object detector (80 COCO
 * classes in Portuguese). The one asked about is the one that weighs most: score × √(share of the picture) × nearness
 * to the centre. Below {@link #SURE}, or when the detector hesitated between two names, nothing is claimed: the visual
 * language model answers, or, without it, {@link #UNSURE}.
 */
public final class PointedObject {
    private PointedObject() {}

    /**
     * Chosen in {@code ImageClassifyIT} on the calibration half (host, COCO val2017 pictures under CC BY/BY-SA, the object
     * cropped as if pointed at): the lowest limit whose answers were right at least 85 % of the time (90 % only at 0.95,
     * answering one picture in twenty). Most misses are a neighbour taken for the object (cups on the table, a person on the bench).
     */
    public static final double SURE = 0.85;
    public static final String UNSURE = "Não tenho certeza do que é isso.";
    private static final int TOP = 5;

    static double weight(Scene.Item i, Scene s) {
        double dx = (i.box.cx() - s.width / 2.0) / (s.width / 2.0), dy = (i.box.cy() - s.height / 2.0) / (s.height / 2.0);
        double off = Math.min(1, Math.sqrt(dx * dx + dy * dy) / Math.sqrt(2));
        return i.box.score * Math.sqrt(s.share(i.box)) * (1 - 0.5 * off);
    }

    private static List<Scene.Item> byWeight(Scene s) {
        List<Scene.Item> l = new ArrayList<>(s.items);
        l.sort((a, b) -> Double.compare(weight(b, s), weight(a, s)));
        return l;
    }

    /** The object asked about, or null when nothing was recognized. */
    public static Scene.Item main(Scene s) {
        List<Scene.Item> l = byWeight(s);
        return l.isEmpty() ? null : l.get(0);
    }

    /** Up to five distinct classes, most likely first (the second name of a hesitation right after the first). */
    public static List<Integer> ranked(Scene s) {
        List<Integer> out = new ArrayList<>();
        for (Scene.Item i : byWeight(s)) {
            if (out.size() < TOP && !out.contains(i.box.cls)) out.add(i.box.cls);
            if (i.other >= 0 && out.size() < TOP && !out.contains(i.other)) out.add(i.other);
        }
        return out;
    }

    /** "É um copo.", or null when unsure (the caller then asks the visual model or says {@link #UNSURE}). */
    public static String answer(Scene s) {
        Scene.Item m = main(s);
        if (m == null || m.other >= 0 || m.box.score < SURE) return null;
        return "É " + ObjectNames.one(m.box.cls) + ".";
    }

    /**
     * With the dedicated classifier ({@link ImageClassifier}) as well. The name is said when detector and classifier agree
     * (classifier at least {@link #AGREE}), or when one of them alone passes its own high limit and the other is not as
     * sure of something else. Chosen in {@code ImageClassifyIT} on the calibration half only (80 combinations; the
     * one answering most pictures with at least 92 % of the answers right: 92.7 %, answering 65.2 %).
     */
    public static final double AGREE = 0.0, DETECTOR_ALONE = 0.95, CLASSIFIER_ALONE = 0.80;

    /** "É um copo.", or null when unsure; with no classifier result, as {@link #answer(Scene)}. */
    public static String answer(Scene s, ImageClassifier.Result r) {
        if (r == null) return answer(s);
        int c = decide(main(s), r, AGREE, DETECTOR_ALONE, CLASSIFIER_ALONE);
        return c < 0 ? null : "É " + ObjectNames.one(c) + ".";
    }

    /**
     * The COCO class to name, or -1 for "não tenho certeza".
     * @param m the detector's object asked about, or null
     * @param agree classifier probability enough when it names the detector's class (or the detector's second name)
     * @param detector detector score enough on its own, with no hesitation (above 1: never alone)
     * @param classifier classifier probability enough on its own (above 1: never alone)
     */
    public static int decide(Scene.Item m, ImageClassifier.Result r, double agree, double detector, double classifier) {
        int d = m == null ? -1 : m.box.cls, alt = m == null ? -1 : m.other, c = r.coco;
        double cp = r.cocoProbability;
        if (c >= 0 && (c == d || c == alt) && cp >= agree) return c;
        boolean clsSure = c >= 0 && cp >= classifier, detSure = d >= 0 && alt < 0 && m.box.score >= detector;
        if (detSure && clsSure) return c == d ? c : -1;   // both sure of different things: doubt
        if (detSure) return d;
        return clsSure ? c : -1;
    }
}
