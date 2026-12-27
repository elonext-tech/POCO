package tech.elonext.ai.vision.owner;

import java.io.IOException;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.Tensor;

/**
 * Face embedding with SFace (OpenCV Zoo, face_recognition_sface_2021dec, Apache-2.0): an aligned 112×112 crop as RGB
 * floats 0–255 (FaceRecognizerSF.feature: blobFromImage with swapRB, no mean, no scale) → 128 numbers, returned with
 * unit length so that a dot product is the cosine. The numbers cannot be turned back into a picture of the face by
 * this app; they are still personal data and are stored only encrypted.
 */
public final class SFaceEmbedder {
    public static final String OUTPUT = "fc1";
    public static final int DIM = 128;

    private final MultiTensorModel model;

    public SFaceEmbedder(MultiTensorModel model) { this.model = model; }

    public float[] embed(RgbImage aligned) throws IOException {
        int n = FaceAligner.SIZE;
        if (aligned.width != n || aligned.height != n) throw new IllegalArgumentException("o SFace recebe 112×112");
        int plane = n * n;
        float[] t = new float[3 * plane];
        for (int i = 0; i < plane; i++) {
            int c = aligned.argb[i];
            t[i] = c >> 16 & 255;
            t[plane + i] = c >> 8 & 255;
            t[2 * plane + i] = c & 255;
        }
        Tensor out = model.run(new Tensor(t, 1, 3, n, n), OUTPUT)[0];
        if (out.data.length != DIM) throw new IOException("saída do SFace com " + out.data.length + " valores");
        return OwnerMatcher.normalized(out.data);
    }
}
