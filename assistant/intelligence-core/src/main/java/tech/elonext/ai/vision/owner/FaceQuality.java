package tech.elonext.ai.vision.owner;

import java.util.ArrayList;
import java.util.List;
import tech.elonext.ai.vision.RgbImage;

/**
 * Whether a picture is good enough to compare: exactly one face, big enough, whole, not turned too far, with usable
 * light. These are conservative picture-quality gates (not recognition thresholds, which come from the model's
 * publication): a refused picture only asks the owner to try again, it never decides who is in it.
 */
public final class FaceQuality {
    public enum Issue {
        OK("Rosto em boas condições."),
        NO_FACE("Não vejo um rosto de frente."),
        MULTIPLE_FACES("Vejo mais de um rosto. Para isso, só você deve aparecer."),
        TOO_SMALL("Chegue um pouco mais perto."),
        CUT_OFF("Centralize o rosto na tela."),
        TURNED("Vire um pouco menos o rosto."),
        TOO_DARK("Está escuro demais; procure mais luz."),
        TOO_BRIGHT("Tem luz demais no rosto; saia da luz direta."),
        LOW_CONTRAST("A imagem ficou sem detalhe; segure o celular firme e tente de novo.");

        public final String message;

        Issue(String message) { this.message = message; }
    }

    public static final class Rules {
        /** Shortest side of the face box, in picture pixels (SFace works on 112×112). */
        public int minFacePx;
        /** Detections smaller than this are ignored as noise when counting faces. */
        public int ignoreBelowPx = 20;
        /** Largest |yaw| (see {@link FaceBox#yaw()}). */
        public double maxYaw;
        /** Box may leave the picture by this fraction of its size. */
        public double edgeTolerance = 0.05;
        public double minLuma = 45, maxLuma = 220, minContrast = 12;

        public static Rules enrollment() { Rules r = new Rules(); r.minFacePx = 90; r.maxYaw = 0.55; return r; }

        public static Rules verification() { Rules r = new Rules(); r.minFacePx = 64; r.maxYaw = 0.65; return r; }
    }

    private final Rules rules;

    public FaceQuality(Rules rules) { this.rules = rules; }

    /** Faces that count: detections at least {@link Rules#ignoreBelowPx} on their shortest side. */
    public List<FaceBox> counted(List<FaceBox> faces) {
        List<FaceBox> out = new ArrayList<>();
        for (FaceBox f : faces) if (f.minSide() >= rules.ignoreBelowPx) out.add(f);
        return out;
    }

    public Issue check(RgbImage img, List<FaceBox> detected) {
        List<FaceBox> faces = counted(detected);
        if (faces.isEmpty()) return Issue.NO_FACE;
        if (faces.size() > 1) return Issue.MULTIPLE_FACES;
        FaceBox f = faces.get(0);
        if (f.minSide() < rules.minFacePx) return Issue.TOO_SMALL;
        double tx = rules.edgeTolerance * f.w, ty = rules.edgeTolerance * f.h;
        if (f.x < -tx || f.y < -ty || f.x + f.w > img.width + tx || f.y + f.h > img.height + ty) return Issue.CUT_OFF;
        if (Math.abs(f.yaw()) > rules.maxYaw) return Issue.TURNED;
        int x = Math.max(0, Math.round(f.x)), y = Math.max(0, Math.round(f.y));
        int w = Math.min(img.width, Math.round(f.x + f.w)) - x, h = Math.min(img.height, Math.round(f.y + f.h)) - y;
        if (w <= 0 || h <= 0) return Issue.CUT_OFF;
        RgbImage face = img.crop(x, y, w, h);
        double luma = face.meanLuma();
        if (luma < rules.minLuma) return Issue.TOO_DARK;
        if (luma > rules.maxLuma) return Issue.TOO_BRIGHT;
        if (face.lumaStdDev() < rules.minContrast) return Issue.LOW_CONTRAST;
        return Issue.OK;
    }
}
