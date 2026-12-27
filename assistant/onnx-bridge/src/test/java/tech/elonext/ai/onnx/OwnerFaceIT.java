package tech.elonext.ai.onnx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.owner.FaceBox;
import tech.elonext.ai.vision.owner.FaceQuality;
import tech.elonext.ai.vision.owner.OwnerConsent;
import tech.elonext.ai.vision.owner.OwnerEnrollment;
import tech.elonext.ai.vision.owner.OwnerFace;
import tech.elonext.ai.vision.owner.OwnerMatcher;
import tech.elonext.ai.vision.owner.OwnerProfile;
import tech.elonext.ai.vision.owner.SFaceEmbedder;
import tech.elonext.ai.vision.owner.YuNetDetector;

/**
 * Owner recognition with the real YuNet and SFace on the real ONNX Runtime (host build of libelxort over the same
 * runtime as the phone). Faces: "Synthetic Identity Faces" (willalexm/synthetic-identity-faces, CC BY 4.0), fully
 * synthetic people who do not exist, each with an ID-style base photo and edits of pose, expression, light and
 * accessories. Synthetic pictures are not photos from the phone's front camera: these numbers say the pipeline and
 * the published threshold behave, not how it does on the device. The dataset's identity labels were themselves
 * filtered by another face model (AuraFace cosine ≥ 0.35), which favours recognizable edits.
 *
 * Run: -Delx.ort=<host libonnxruntime.so> -Delx.face=<dir with yunet.onnx and sface*.onnx>
 *      -Delx.face.images=<dir with index.jsonl and the identity folders>
 */
class OwnerFaceIT {
    static File dir, images;
    static OnnxSession yunet, sface;
    static OwnerFace owner;
    static final String MODEL = "sface";
    /** Enrollment order: front, a little to each side, chin up, chin down; then fallbacks. */
    static final String[] ENROLL = {"base", "v00", "v01", "v04", "v03", "v05", "v09", "v06"};
    /** Night-time infrared renderings: monochrome CCTV look, reported apart. */
    static final List<String> INFRARED = Arrays.asList("v20", "v21", "v22");

    static final class Pic {
        final String identity, var, type, file;
        Pic(String identity, String var, String type, String file) { this.identity = identity; this.var = var; this.type = type; this.file = file; }
    }

    static final Map<String, List<Pic>> byIdentity = new TreeMap<>();
    static final Map<String, OwnerFace.Observation> seen = new LinkedHashMap<>();

    @BeforeAll
    static void setUp() throws IOException {
        String ort = System.getProperty("elx.ort", ""), face = System.getProperty("elx.face", ""), imgs = System.getProperty("elx.face.images", "");
        Assumptions.assumeTrue(!ort.isEmpty() && !face.isEmpty() && new File(face, "yunet.onnx").isFile() && new File(face, "sface.onnx").isFile(), "modelos de rosto ausentes");
        dir = new File(face);
        images = imgs.isEmpty() ? null : new File(imgs);
        yunet = OnnxSession.open(new File(dir, "yunet.onnx"), 4, false);
        sface = OnnxSession.open(new File(dir, "sface.onnx"), 4, false);
        owner = new OwnerFace(new YuNetDetector(yunet, new YuNetDetector.Settings()), new SFaceEmbedder(sface));
        if (images != null && new File(images, "index.jsonl").isFile()) {
            Pattern f = Pattern.compile("\"(identity|file|var|edit_type)\": \"([^\"]*)\"");
            for (String line : Files.readAllLines(new File(images, "index.jsonl").toPath(), StandardCharsets.UTF_8)) {
                Map<String, String> m = new LinkedHashMap<>();
                Matcher x = f.matcher(line);
                while (x.find()) m.put(x.group(1), x.group(2));
                byIdentity.computeIfAbsent(m.get("identity"), k -> new ArrayList<>()).add(new Pic(m.get("identity"), m.get("var"), m.get("edit_type"), m.get("file")));
            }
            byIdentity.values().removeIf(l -> l.size() < 10);
        }
    }

    @AfterAll
    static void tearDown() {
        if (yunet != null) yunet.close();
        if (sface != null) sface.close();
    }

    static RgbImage load(File f) throws IOException {
        BufferedImage b = ImageIO.read(f);
        int[] p = b.getRGB(0, 0, b.getWidth(), b.getHeight(), null, 0, b.getWidth());
        return new RgbImage(b.getWidth(), b.getHeight(), p);
    }

    static RgbImage sideBySide(RgbImage a, RgbImage b) {
        int w = a.width + b.width, h = Math.max(a.height, b.height);
        int[] p = new int[w * h];
        Arrays.fill(p, 0xFF808080);
        for (int y = 0; y < a.height; y++) System.arraycopy(a.argb, y * a.width, p, y * w, a.width);
        for (int y = 0; y < b.height; y++) System.arraycopy(b.argb, y * b.width, p, y * w + a.width, b.width);
        return new RgbImage(w, h, p);
    }

    static OwnerFace.Observation look(Pic p, FaceQuality.Rules rules) throws IOException {
        String key = p.file + (rules.minFacePx >= 90 ? "#e" : "#v");
        OwnerFace.Observation o = seen.get(key);
        if (o == null) { o = owner.observe(load(new File(images, p.file)), rules); seen.put(key, o); }
        return o;
    }

    static void needImages() { Assumptions.assumeTrue(!byIdentity.isEmpty(), "imagens de teste ausentes"); }

    @Test void noFaceAndTwoFacesAreNeverConfirmed() throws IOException {
        needImages();
        int[] noise = new int[640 * 480];
        java.util.Random r = new java.util.Random(1);
        for (int i = 0; i < noise.length; i++) { int g = 90 + r.nextInt(60); noise[i] = 0xFF000000 | g << 16 | g << 8 | g; }
        OwnerFace.Observation none = owner.observe(new RgbImage(640, 480, noise), FaceQuality.Rules.verification());
        assertEquals(FaceQuality.Issue.NO_FACE, none.issue);
        List<String> ids = new ArrayList<>(byIdentity.keySet());
        Pic a = byIdentity.get(ids.get(0)).get(0), b = byIdentity.get(ids.get(1)).get(0);
        OwnerFace.Observation two = owner.observe(sideBySide(load(new File(images, a.file)), load(new File(images, b.file))), FaceQuality.Rules.verification());
        assertEquals(2, two.faces.size(), "dois rostos lado a lado");
        assertEquals(FaceQuality.Issue.MULTIPLE_FACES, two.issue);
        assertNull(two.embedding(), "com dois rostos nenhum vetor é calculado");
        OwnerProfile p = enroll(ids.get(0));
        assertEquals(OwnerMatcher.Verdict.MULTIPLE_FACES, OwnerMatcher.verify(p, MODEL, two).verdict, "o dono ao lado de outra pessoa não é confirmado");
    }

    static OwnerProfile enroll(String id) throws IOException {
        OwnerEnrollment en = new OwnerEnrollment(OwnerConsent.given(1), MODEL, OwnerEnrollment.SAMPLES);
        for (String v : ENROLL) {
            if (en.complete()) break;
            for (Pic p : byIdentity.get(id)) if (p.var.equals(v)) en.offer(look(p, FaceQuality.Rules.enrollment()));
        }
        return en.complete() ? en.finish(2) : null;
    }

    @Test void ownerOrNotOwnerAtThePublishedThreshold() throws IOException {
        needImages();
        Map<String, OwnerProfile> profiles = new TreeMap<>();
        int incomplete = 0;
        for (String id : byIdentity.keySet()) {
            OwnerProfile p = enroll(id);
            if (p == null) incomplete++; else profiles.put(id, p);
        }
        assertTrue(profiles.size() >= 5, "cadastros completos: " + profiles.size());
        // Genuine: the owner's other pictures. Impostor: every picture of every other synthetic person.
        Map<String, int[]> genuineByType = new TreeMap<>();
        int gTried = 0, gOk = 0, gTriedIr = 0, gOkIr = 0, iTried = 0, iWrong = 0, refused = 0, total = 0;
        double maxImpostor = -1, minGenuine = 2;
        List<Double> impostorScores = new ArrayList<>();
        List<String> enrolled = Arrays.asList(ENROLL);
        for (Map.Entry<String, OwnerProfile> e : profiles.entrySet()) {
            for (Map.Entry<String, List<Pic>> other : byIdentity.entrySet()) {
                for (Pic p : other.getValue()) {
                    boolean same = other.getKey().equals(e.getKey());
                    if (same && enrolled.contains(p.var)) continue;   // pictures offered at enrollment are not probes
                    OwnerFace.Observation o = look(p, FaceQuality.Rules.verification());
                    total++;
                    OwnerMatcher.Result res = OwnerMatcher.verify(e.getValue(), MODEL, o);
                    if (res.verdict != OwnerMatcher.Verdict.OWNER && res.verdict != OwnerMatcher.Verdict.NOT_OWNER) { refused++; continue; }
                    boolean ok = res.verdict == OwnerMatcher.Verdict.OWNER;
                    if (same) {
                        boolean ir = INFRARED.contains(p.var);
                        if (ir) { gTriedIr++; if (ok) gOkIr++; } else { gTried++; if (ok) gOk++; }
                        minGenuine = Math.min(minGenuine, res.score);
                        int[] t = genuineByType.computeIfAbsent(p.type.replaceAll(":.*", ""), k -> new int[2]);
                        t[0]++; if (ok) t[1]++;
                    } else {
                        iTried++;
                        if (ok) iWrong++;
                        maxImpostor = Math.max(maxImpostor, res.score);
                        impostorScores.add(res.score);
                    }
                }
            }
        }
        java.util.Collections.sort(impostorScores);
        double p99 = impostorScores.get((int) Math.min(impostorScores.size() - 1, Math.round(0.99 * (impostorScores.size() - 1))));
        StringBuilder byType = new StringBuilder();
        for (Map.Entry<String, int[]> t : genuineByType.entrySet()) byType.append(String.format(Locale.ROOT, " %s %d/%d;", t.getKey(), t.getValue()[1], t.getValue()[0]));
        System.out.printf(Locale.ROOT, "OwnerFaceIT: %d perfis (%d sem 5 fotos boas); limiar %.3f%n  dono reconhecido (sem infravermelho): %d/%d = %.1f%%; infravermelho %d/%d%n  outra pessoa aceita como dono: %d/%d = %.2f%% (maior escore %.3f, percentil 99 %.3f; menor escore do dono %.3f)%n  fotos recusadas pela qualidade (sem decisão): %d/%d%n  por tipo:%s%n",
            profiles.size(), incomplete, OwnerMatcher.SFACE_COSINE, gOk, gTried, 100.0 * gOk / Math.max(1, gTried), gOkIr, gTriedIr,
            iWrong, iTried, 100.0 * iWrong / Math.max(1, iTried), maxImpostor, p99, minGenuine, refused, total, byType);
        assertTrue(iTried > 1000 && gTried > 50, "amostras suficientes");
        // Regression guards, not targets: the threshold is the published one and nothing is adjusted to this set.
        // This synthetic set is rich in look-alikes (it ships 3,042 "doppelganger" pairs). The bounds were written after
        // seeing 3.6 % (int8) and 4.4 % (fp32) false acceptance on 2026-12-22: they only catch a broken pipeline
        // (≈ 50 % or more) and change nothing in the product's threshold.
        assertTrue(iWrong * 10 <= iTried, "aceitação de outra pessoa acima de 10 %: " + iWrong + "/" + iTried);
        assertTrue(gOk * 10 >= gTried * 7, "dono reconhecido abaixo de 70 %: " + gOk + "/" + gTried);
    }

    /** Every sface*.onnx in the folder on the same aligned faces: agreement with the shipped one, and speed. */
    @Test void variantsAgreeAndSpeed() throws IOException {
        needImages();
        File[] variants = dir.listFiles((d, n) -> n.startsWith("sface") && n.endsWith(".onnx"));
        List<RgbImage> pics = new ArrayList<>();
        List<FaceBox> boxes = new ArrayList<>();
        YuNetDetector det = new YuNetDetector(yunet, new YuNetDetector.Settings());
        long t0 = System.nanoTime();
        int looks = 0;
        for (List<Pic> l : byIdentity.values()) {
            for (Pic p : l) {
                if (!p.var.equals("base") && !p.var.equals("v05")) continue;
                RgbImage img = load(new File(images, p.file));
                List<FaceBox> f = det.detect(img);
                looks++;
                if (f.size() == 1) { pics.add(img); boxes.add(f.get(0)); }
            }
        }
        double detMs = (System.nanoTime() - t0) / 1e6 / looks;
        Map<String, float[][]> emb = new TreeMap<>();
        Map<String, Double> ms = new TreeMap<>();
        for (File v : variants) {
            try (OnnxSession s = OnnxSession.open(v, 4, false)) {
                SFaceEmbedder e = new SFaceEmbedder(s);
                float[][] out = new float[pics.size()][];
                long t = System.nanoTime();
                for (int i = 0; i < pics.size(); i++) out[i] = e.embed(tech.elonext.ai.vision.owner.FaceAligner.align(pics.get(i), boxes.get(i).landmarks));
                ms.put(v.getName(), (System.nanoTime() - t) / 1e6 / pics.size());
                emb.put(v.getName(), out);
            }
        }
        float[][] ref = emb.get("sface.onnx");
        StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "OwnerFaceIT: YuNet (2 passagens) %.1f ms/foto no host x86, 4 threads;", detMs));
        for (Map.Entry<String, float[][]> e : emb.entrySet()) {
            double min = 1;
            for (int i = 0; i < ref.length; i++) min = Math.min(min, OwnerMatcher.cosine(ref[i], e.getValue()[i]));
            sb.append(String.format(Locale.ROOT, " %s %.1f ms, cosseno mínimo com sface.onnx %.3f;", e.getKey(), ms.get(e.getKey()), min));
        }
        System.out.println(sb);
        assertTrue(pics.size() >= 10);
    }
}
