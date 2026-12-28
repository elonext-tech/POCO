package tech.elonext.ai.vision;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Offline OCR of one page or image: optional page orientation, text-line detection, crop of each line,
 * optional 180° line check, recognition in width-sorted batches, then reading order. Lines whose
 * recognition is unsure are kept but marked uncertain; lines below the drop score are discarded as noise.
 * The models are owned by the caller, which loads them for a reading session and closes them afterwards.
 */
public final class OcrEngine {
    public static final class Options {
        /** Recognitions below this mean confidence are dropped (PaddleOCR's drop_score). */
        public double dropScore = 0.5;
        /** Lines below this confidence, or with one character below {@link #uncertainChar}, are marked uncertain. */
        public double uncertainBelow = 0.85;
        public double uncertainChar = 0.40;
        /** Page orientation is applied only when the classifier is at least this sure. */
        public double rotateAbove = 0.90;
    }

    private final TextDetector detector;
    private final TextRecognizer recognizer;
    private final OrientationClassifier page, line;
    private final Options options;

    /** @param page optional page-orientation classifier; @param line optional 0/180 text-line classifier */
    public OcrEngine(TextDetector detector, TextRecognizer recognizer, OrientationClassifier page, OrientationClassifier line, Options options) {
        this.detector = detector;
        this.recognizer = recognizer;
        this.page = page;
        this.line = line;
        this.options = options;
    }

    public OcrPage read(RgbImage image) throws IOException {
        int rotation = 0;
        RgbImage img = image;
        if (page != null) {
            List<RgbImage> one = new ArrayList<>();
            one.add(image);
            OrientationClassifier.Result r = page.classify(one).get(0);
            if (r.degrees != 0 && r.confidence >= options.rotateAbove) {
                // The class is the clockwise angle the page was turned by (measured: a page turned 90° clockwise is
                // class 90); turning it back counter-clockwise makes it upright.
                rotation = r.degrees;
                img = image.rotate(4 - r.degrees / 90);
            }
        }
        List<TextDetector.Box> boxes = detector.detect(img);
        List<RgbImage> crops = new ArrayList<>(boxes.size());
        for (TextDetector.Box b : boxes) crops.add(crop(img, b));
        if (line != null && !crops.isEmpty()) {
            List<OrientationClassifier.Result> o = line.classify(crops);
            for (int i = 0; i < crops.size(); i++) {
                if (o.get(i).degrees == 180 && o.get(i).confidence >= options.rotateAbove) crops.set(i, crops.get(i).rotate(2));
            }
        }
        List<TextRecognizer.Result> texts = crops.isEmpty() ? new ArrayList<TextRecognizer.Result>() : recognizer.recognize(crops);
        List<OcrPage.Line> lines = new ArrayList<>();
        for (int i = 0; i < boxes.size(); i++) {
            TextRecognizer.Result t = texts.get(i);
            if (t.text.isEmpty() || t.confidence < options.dropScore) continue;
            TextDetector.Box b = boxes.get(i);
            boolean unsure = t.confidence < options.uncertainBelow || t.minCharConfidence < options.uncertainChar;
            lines.add(new OcrPage.Line(t.text, t.confidence, t.minCharConfidence, b.minX(), b.minY(), b.maxX(), b.maxY(), unsure));
        }
        return new OcrPage(img.width, img.height, rotation, Layout.blocks(lines));
    }

    /** Line crop upright: tall crops (vertical text or a sideways line) are turned counter-clockwise, as PaddleOCR does. */
    static RgbImage crop(RgbImage img, TextDetector.Box b) {
        int w = Math.max(1, (int) Math.round(b.width())), h = Math.max(1, (int) Math.round(b.height()));
        RgbImage c = img.warp(b.quad, w, h);
        return h >= 1.5 * w ? c.rotate(3) : c;
    }
}
