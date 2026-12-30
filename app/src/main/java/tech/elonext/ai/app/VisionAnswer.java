package tech.elonext.ai.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.FaceDetector;
import tech.elonext.ai.vision.OcrPage;
import tech.elonext.ai.vision.VisualAssistant;

/**
 * One picture → one short answer, with what is installed: the local vision model, the OCR, Android's own
 * FaceDetector, which only tells whether a face is in front of the camera, and, when the owner enrolled their face,
 * whether that face is the owner's (OwnerRecognition). Nobody else is identified and no picture is stored.
 */
final class VisionAnswer {
    private VisionAnswer() {}

    static final int SPOKEN = 420;
    static final String NO_NAMES = " Se aparecer uma pessoa, não diga quem é nem tente adivinhar.";

    /** What has to be installed before this can work, in one sentence; null when nothing is missing. */
    static String missing(Core core, String action) {
        if (!"read".equals(action) && core.nexus.connected()) return null;
        boolean read = "read".equals(action), reads = core.vision().ocrModel() != null;
        if (core.vision().understandingAvailable() || (read ? reads : SceneEyes.installed(core, "objects") != null)) return null;
        return "read".equals(action) ? "Para eu ler o que está escrito, baixe a leitura de textos em Ajustes › Dispositivos e atualizações › Armazenamento."
            : "Para eu descrever o que vejo, conecte à NEXUS em Ajustes. Para reconhecer objetos sem internet, baixe \"Objetos pela câmera\" em Ajustes › Dispositivos e atualizações › Armazenamento.";
    }

    /**
     * Whether this look would go to the central: the owner asked something, or there is nothing on the phone to look
     * with. A picture of the front camera shows the owner, and never goes.
     */
    static boolean goesOut(Core core, String action, boolean front, String question) {
        return !front && "look".equals(action) && core.nexus.connected() && (question != null || SceneEyes.installed(core, "objects") == null);
    }

    /**
     * Answers about a camera picture. Runs off the main thread; may take as long as the model needs. With the front
     * camera and an enrolled owner, the answer starts by saying only whether the face is the owner's. Questions the
     * dedicated models know (objects, places, counts, posture) are answered by them; the rest goes to the visual model.
     * @param earlier a picture from a moment before, for questions about movement; may be null
     */
    static String camera(Core core, byte[] image, byte[] earlier, String action, boolean front, String question) throws Exception {
        String no = missing(core, action);
        if ("read".equals(action)) return no != null ? no : read(core, image);
        tech.elonext.ai.vision.scene.SceneQuestion q = SceneEyes.parse(question);
        if (q != null) {
            String quick = SceneEyes.answer(core, image, earlier, front, q);
            if (quick != null) return quick;
        }
        if (goesOut(core, action, front, question) && (core.nexus.images() || SceneEyes.installed(core, "objects") == null))
            return core.nexus.look(image, (question == null ? "O que aparece nesta imagem? Comece pelo objeto principal e responda em até duas frases curtas." : question + "?") + NO_NAMES);
        // "o que é isso?": the detector answers only when sure, or agreeing with the image classifier when that is installed
        // (PointedObject, in SceneEyes); then the visual model describes the main
        // object as before, or, without it, the doubt is said.
        boolean identify = q != null && q.kind == tech.elonext.ai.vision.scene.SceneQuestion.Kind.IDENTIFY;
        String owner = front ? new OwnerRecognition(core).verifyLine(image) : null;
        String seen = identify && no == null && !core.vision().understandingAvailable()
            ? tech.elonext.ai.vision.scene.PointedObject.UNSURE
            : see(core, image, front, identify ? null : question, no, owner != null);
        return owner == null ? seen : seen.isEmpty() ? owner : owner + " " + seen;
    }

    private static String see(Core core, byte[] image, boolean front, String question, String no, boolean ownerSaid) throws Exception {
        if (no == null && !core.vision().understandingAvailable()) {   // only the object detector: it still says what it recognizes
            tech.elonext.ai.vision.scene.SceneQuestion q = SceneEyes.parse(question);
            String quick = question == null ? SceneEyes.answer(core, image, null, front, SceneEyes.parse("o que tem aqui")) : null;
            return quick != null ? quick : (question == null || q != null && q.a < 0 && q.word == null ? "Não reconheci nada com clareza." : "Isso eu ainda não sei responder só olhando.");
        }
        if (no != null) return !front || ownerSaid ? no : (facePresent(image) ? "Tem alguém na frente da câmera." : "Não achei um rosto de frente na imagem.") + " " + no;
        VisualAssistant.Result r = question != null
            ? core.vision().understand(image, VisualAssistant.Task.QUESTION, question + "?" + NO_NAMES, null)
            : core.vision().understand(image, VisualAssistant.Task.DESCRIBE,
                (front ? "A câmera está virada para quem pergunta. Diga em até duas frases curtas o que aparece." : "Comece pelo objeto principal e responda em até duas frases curtas.") + NO_NAMES, null);
        return r.text.isEmpty() ? "Não consegui entender a imagem. Tente de novo com mais luz." : r.text;
    }

    /** Answers about a screenshot: the text in it, or what the screen shows. */
    static String screen(Core core, byte[] image, String action) throws Exception {
        if ("read".equals(action) || !core.vision().understandingAvailable()) {
            String no = missing(core, "read");
            return no != null ? no : read(core, image);
        }
        VisualAssistant.Result r = core.vision().understand(image, VisualAssistant.Task.DOCUMENT, null, null);
        return r.text.isEmpty() ? "Não consegui entender essa tela." : r.text;
    }

    private static String read(Core core, byte[] image) throws Exception {
        if (core.vision().ocrModel() != null) {
            OcrPage p = core.vision().readImage(image);
            String t = p.text().trim();
            return t.isEmpty() ? "Não achei texto legível. Chegue mais perto e tente com mais luz." : t;
        }
        String t = core.vision().understand(image, VisualAssistant.Task.QUESTION, "O que está escrito na imagem? Copie só o texto; se não houver, diga que não há texto.", null).text;
        return t.isEmpty() ? "Não consegui ler." : t;
    }

    /** The part read aloud: whole short answers, the start of long ones. */
    static String spoken(String text) {
        String t = text.replaceAll("\\s+", " ").trim();
        return t.length() <= SPOKEN ? t : tech.elonext.ai.util.Text.clip(t, SPOKEN) + " O resto está escrito na tela.";
    }

    static void speak(Core core, String text) {
        try { core.voice().speak(spoken(text)); }
        catch (RuntimeException | UnsatisfiedLinkError e) { core.ai.audit.record("voice", "app", "não falei a resposta da visão: " + e.getClass().getSimpleName()); }
    }

    /** True when a frontal face is visible. Presence only: the detector knows nothing about who it is. */
    static boolean facePresent(byte[] jpeg) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return false;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = Math.max(1, Integer.highestOneBit(Math.max(1, Math.max(o.outWidth, o.outHeight) / 640)));
        d.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, d);
        if (b == null) return false;
        Matrix m = new Matrix();
        m.postRotate(90f * ImageSource.quarterTurns(jpeg));
        Bitmap up = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        // The detector takes only RGB_565 pictures of even width.
        Bitmap even = Bitmap.createBitmap(up.getWidth() & ~1, up.getHeight(), Bitmap.Config.RGB_565);
        new android.graphics.Canvas(even).drawBitmap(up, 0, 0, null);
        try { return new FaceDetector(even.getWidth(), even.getHeight(), 1).findFaces(even, new FaceDetector.Face[1]) > 0; }
        finally { b.recycle(); up.recycle(); even.recycle(); }
    }
}
