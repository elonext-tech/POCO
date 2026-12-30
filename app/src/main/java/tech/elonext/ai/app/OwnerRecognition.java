package tech.elonext.ai.app;

import java.io.File;
import java.io.IOException;
import tech.elonext.ai.governor.ResourceGovernor;
import tech.elonext.ai.models.ModelInstaller;
import tech.elonext.ai.models.ModelSpec;
import tech.elonext.ai.onnx.OnnxSession;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.owner.FaceQuality;
import tech.elonext.ai.vision.owner.OwnerFace;
import tech.elonext.ai.vision.owner.OwnerMatcher;
import tech.elonext.ai.vision.owner.OwnerProfile;
import tech.elonext.ai.vision.owner.SFaceEmbedder;
import tech.elonext.ai.vision.owner.YuNetDetector;

/**
 * "Is this the owner?" on the phone: YuNet and SFace are opened for one picture and closed right after (never
 * resident), the enrolled profile is read from {@link OwnerFaceStore} for that comparison only, and the answer is one
 * of {@link OwnerMatcher.Verdict}. It is not authentication: nothing is unlocked or allowed by it, and the Control
 * Center lock stays the Android biometrics or PIN (OwnerLock).
 */
final class OwnerRecognition {
    /** Enough for a face at arm's length; decoding more only costs time. */
    static final long MAX_PIXELS = 1_300_000L;

    private final Core core;
    final OwnerFaceStore store;

    OwnerRecognition(Core core) {
        this.core = core;
        store = new OwnerFaceStore(core.context);
    }

    ModelSpec model() {
        for (ModelSpec s : core.catalog) if ("face".equals(s.role) && core.installer.state(s.id) == ModelInstaller.State.INSTALLED) return s;
        return null;
    }

    /** Identifies the embedding model: a profile made with another SFace file is not compared. */
    static String modelId(ModelSpec s) {
        for (ModelSpec.FileSpec f : s.files) if ("sface.onnx".equals(f.path)) return "sface:" + f.sha256.substring(0, 16);
        return s.id;
    }

    /** Detects, checks and (for one good face) embeds one camera picture; the picture is not kept. */
    OwnerFace.Observation observe(byte[] jpeg, FaceQuality.Rules rules) throws IOException {
        ModelSpec s = model();
        if (s == null) throw new IOException("modelo de rosto não instalado");
        File dir = core.installer.fileFor(s);
        ResourceGovernor.Budget b = core.ai.budget();
        int threads = Math.max(1, Math.min(2, b.threads));
        RgbImage img = ImageSource.decode(jpeg, MAX_PIXELS);
        try (OnnxSession det = OnnxSession.open(new File(dir, "yunet.onnx"), threads, false);
             OnnxSession rec = OnnxSession.open(new File(dir, "sface.onnx"), threads, false)) {
            return new OwnerFace(new YuNetDetector(det, new YuNetDetector.Settings()), new SFaceEmbedder(rec)).observe(img, rules);
        } catch (UnsatisfiedLinkError e) {
            throw new IOException("ONNX Runtime indisponível", e);
        } finally {
            java.util.Arrays.fill(img.argb, 0);
        }
    }

    /** One look of the presence check: the owner compared, then only the five points of the face judged. */
    tech.elonext.ai.vision.owner.PresenceCheck.Step presence(byte[] jpeg, tech.elonext.ai.vision.owner.PresenceCheck check) throws Exception {
        ModelSpec s = model();
        OwnerProfile p = store.load();
        if (s == null || p == null) return check.offer(OwnerMatcher.Verdict.NOT_ENROLLED, null);
        OwnerFace.Observation o = null;
        try {
            o = observe(jpeg, FaceQuality.Rules.verification());
            tech.elonext.ai.vision.owner.PresenceCheck.Step st = check.offer(OwnerMatcher.verify(p, modelId(s), o).verdict, o.faces.size() == 1 ? o.faces.get(0) : null);
            if (st.over()) core.ai.audit.record("vision", "app", "prova de presença a pedido: " + st.result);
            return st;
        } finally {
            if (o != null) o.wipe();
            p.wipe();
        }
    }

    /**
     * The sentence about the owner for "olha para mim", or null when nobody is enrolled (the look then says nothing
     * about who it is, as before). Only the verdict goes to the audit, never the vectors or the score.
     */
    String verifyLine(byte[] jpeg) {
        if (!store.exists()) return null;
        ModelSpec s = model();
        if (s == null) return "Para eu reconhecer você, baixe o reconhecimento do dono em Ajustes › Dispositivos e atualizações › Armazenamento.";
        OwnerProfile p = null;
        OwnerFace.Observation o = null;
        try {
            p = store.load();
            if (p == null) return null;
            o = observe(jpeg, FaceQuality.Rules.verification());
            OwnerMatcher.Result r = OwnerMatcher.verify(p, modelId(s), o);
            core.ai.audit.record("vision", "app", "verificação do rosto do dono a pedido: " + r.verdict.name());
            return r.message;
        } catch (Exception e) {
            core.ai.audit.record("vision", "app", "verificação do rosto do dono falhou: " + e.getClass().getSimpleName());
            return "Não consegui verificar se é você agora.";
        } finally {
            if (o != null) o.wipe();
            if (p != null) p.wipe();
        }
    }
}
