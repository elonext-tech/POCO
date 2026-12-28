package tech.elonext.ai.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.VisualAssistant;

/**
 * Frames of a video the owner picked, read with Android's own decoder (MediaMetadataRetriever): a few evenly
 * spaced instants, each scaled down before it is copied, so a long video never sits in memory.
 */
final class VideoFrames {
    private VideoFrames() {}

    /** Small frames read to find the scene changes, and the change that counts as a new scene (mean luma, 0..255). */
    static final int CANDIDATES = 40;
    static final double SCENE_CHANGE = 12;

    static List<VisualAssistant.Frame> sample(Context c, Uri uri, int count, int maxSide) throws IOException {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(c, uri);
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            long duration = d == null ? 0 : Long.parseLong(d);
            if (duration <= 0) throw new IOException("vídeo sem duração legível");
            // T42: many small candidates first, then the full frames only where the scene changes.
            List<VisualAssistant.Frame> small = new ArrayList<>();
            for (long t : VisualAssistant.sampleTimes(duration, CANDIDATES)) {
                Bitmap b = r.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (b == null) continue;
                try { small.add(new VisualAssistant.Frame(t, toRgb(b, 64))); } finally { b.recycle(); }
            }
            long[] times = small.size() > count ? VisualAssistant.sceneTimes(small, count, SCENE_CHANGE) : VisualAssistant.sampleTimes(duration, count);
            List<VisualAssistant.Frame> out = new ArrayList<>();
            for (long t : times) {
                Bitmap b = r.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (b == null) continue;
                try {
                    out.add(new VisualAssistant.Frame(t, toRgb(b, maxSide)));
                } finally {
                    b.recycle();
                }
            }
            if (out.isEmpty()) throw new IOException("nenhum quadro decodificado");
            return out;
        } catch (RuntimeException e) {
            throw new IOException("vídeo ilegível: " + e.getMessage(), e);
        } finally {
            try { r.release(); } catch (IOException | RuntimeException ignored) { }
        }
    }

    static RgbImage toRgb(Bitmap b, int maxSide) {
        Bitmap s = b;
        int side = Math.max(b.getWidth(), b.getHeight());
        if (side > maxSide) {
            double k = (double) maxSide / side;
            s = Bitmap.createScaledBitmap(b, Math.max(16, (int) (b.getWidth() * k)), Math.max(16, (int) (b.getHeight() * k)), true);
        }
        try {
            int w = s.getWidth(), h = s.getHeight();
            int[] px = new int[w * h];
            s.getPixels(px, 0, w, 0, 0, w, h);
            return new RgbImage(w, h, px);
        } finally {
            if (s != b) s.recycle();
        }
    }
}
