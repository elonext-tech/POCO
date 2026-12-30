package tech.elonext.ai.app;

import java.io.File;
import java.io.IOException;
import java.util.List;
import tech.elonext.ai.models.ModelInstaller;
import tech.elonext.ai.models.ModelSpec;
import tech.elonext.ai.onnx.OnnxSession;
import tech.elonext.ai.util.Text;
import tech.elonext.ai.vision.ImageClassifier;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.scene.Body;
import tech.elonext.ai.vision.scene.BodyFinder;
import tech.elonext.ai.vision.scene.ObjectDetector;
import tech.elonext.ai.vision.scene.PointedObject;
import tech.elonext.ai.vision.scene.Posture;
import tech.elonext.ai.vision.scene.Scene;
import tech.elonext.ai.vision.scene.SceneAnswer;
import tech.elonext.ai.vision.scene.SceneQuestion;

/**
 * The fast, dedicated answers about one camera picture: objects (what, how many, where, what changed) and body (posture,
 * movement). Each model is opened for the picture and closed right after. Whatever it cannot answer returns null and
 * goes to the visual language model. People are only counted: nothing here tells who somebody is.
 */
final class SceneEyes {
    /** Enough for both models, whose inputs are at most 416 px. */
    private static final long MAX_PIXELS = 1_300_000L;
    /** The classifier's file in its catalog entry (role "classify"). */
    private static final String CLASSIFIER = "mobilenetv3_large_100_Opset17.onnx";

    /** What the last look of the open camera session saw (classes and boxes, no picture), for "o que mudou?". */
    private static Scene last;

    private SceneEyes() {}

    static ModelSpec installed(Core core, String role) {
        for (ModelSpec s : core.catalog) if (role.equals(s.role) && core.installer.state(s.id) == ModelInstaller.State.INSTALLED) return s;
        return null;
    }

    static int threads(Core core) { return Math.max(1, Math.min(2, core.ai.budget().threads)); }

    static OnnxSession open(Core core, ModelSpec s, String file) throws IOException {
        try (Core.Borrowed b = core.borrow(s, file)) { return OnnxSession.open(new File(b.dir, file), threads(core), false); }
        catch (UnsatisfiedLinkError e) { throw new IOException("ONNX Runtime indisponível", e); }
    }

    /** The camera session ended: the next one has nothing to compare with. */
    static synchronized void forget() { last = null; }

    private static synchronized Scene swap(Scene now) { Scene b = last; last = now; return b; }

    static SceneQuestion parse(String question) { return question == null ? null : SceneQuestion.parse(Text.fold(question)); }

    /**
     * The answer to a question the dedicated models understand, or null.
     * @param earlier a picture taken a moment before, only for questions about movement
     */
    static String answer(Core core, byte[] jpeg, byte[] earlier, boolean front, SceneQuestion q) {
        boolean body = q.kind == SceneQuestion.Kind.POSTURE || q.kind == SceneQuestion.Kind.MOVEMENT;
        ModelSpec s = installed(core, body ? "body" : "objects");
        // One picture says nothing about movement or change, so these are never left to the visual model.
        if (s == null && q.kind == SceneQuestion.Kind.CHANGED) return "Para eu perceber o que mudou, baixe \"Objetos pela câmera\" em Ajustes › Dispositivos e atualizações › Armazenamento.";
        if (s == null) return q.kind == SceneQuestion.Kind.MOVEMENT || body && !core.vision().understandingAvailable()
            ? "Para eu perceber a postura e o movimento, baixe \"Presença e postura\" em Ajustes › Dispositivos e atualizações › Armazenamento." : null;
        if (!core.ai.guardian.allow("vision-scene")) return null;
        try {
            String text = body ? body(core, s, jpeg, earlier, q) : objects(core, s, jpeg, front, q);
            core.ai.guardian.success("vision-scene");
            return text;
        } catch (IOException | RuntimeException e) {
            core.ai.guardian.failure("vision-scene", String.valueOf(e.getMessage()));
            core.ai.audit.record("vision", "app", "detector da câmera falhou: " + e.getClass().getSimpleName());
            return null;
        }
    }

    private static String objects(Core core, ModelSpec s, byte[] jpeg, boolean front, SceneQuestion q) throws IOException {
        RgbImage img = ImageSource.decode(jpeg, MAX_PIXELS);
        try (OnnxSession m = open(core, s, "objects-tiny.onnx")) {
            Scene now = new Scene(new ObjectDetector(m, 416).detect(img), img.width, img.height, front);
            if (q.kind == SceneQuestion.Kind.IDENTIFY) { swap(now); return PointedObject.answer(now, classify(core, img)); }
            return SceneAnswer.answer(q, now, swap(now));
        } finally { java.util.Arrays.fill(img.argb, 0); }
    }

    /** The dedicated classifier's view for "o que é isso?", or null when it is not installed or failed (the detector decides alone). */
    private static ImageClassifier.Result classify(Core core, RgbImage img) {
        ModelSpec c = installed(core, "classify");
        if (c == null) return null;
        try (OnnxSession k = open(core, c, CLASSIFIER)) {
            return new ImageClassifier(k).classify(img);
        } catch (IOException | RuntimeException e) {
            core.ai.audit.record("vision", "app", "classificador da câmera falhou: " + e.getClass().getSimpleName());
            return null;
        }
    }

    private static String body(Core core, ModelSpec s, byte[] jpeg, byte[] earlier, SceneQuestion q) throws IOException {
        try (OnnxSession person = open(core, s, "person.onnx"); OnnxSession pose = open(core, s, "pose.onnx")) {
            BodyFinder f = new BodyFinder(person, pose);
            if (q.kind == SceneQuestion.Kind.MOVEMENT) return earlier == null ? null : Posture.moved(bodies(f, earlier, 1), bodies(f, jpeg, 1));
            return Posture.answer(bodies(f, jpeg, 2), q.word);
        }
    }

    private static List<Body> bodies(BodyFinder f, byte[] jpeg, int max) throws IOException {
        RgbImage img = ImageSource.decode(jpeg, MAX_PIXELS);
        try { return f.find(img, max); } finally { java.util.Arrays.fill(img.argb, 0); }
    }
}
