package tech.elonext.ai.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.ExifInterface;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import tech.elonext.ai.knowledge.PageSource;
import tech.elonext.ai.vision.RgbImage;

/**
 * One image (photo, scan, screenshot the owner picked or shared) as a one-page source: decoded with
 * subsampling so it never exceeds the pixel budget, and turned upright from its EXIF orientation.
 */
final class ImageSource implements PageSource {
    private final byte[] data;

    ImageSource(byte[] data) { this.data = data; }

    @Override public int pageCount() { return 1; }

    @Override public String text(int page) { return null; }

    @Override public RgbImage render(int page, long maxPixels) throws IOException {
        return decode(data, maxPixels);
    }

    static RgbImage decode(byte[] data, long maxPixels) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (o.outWidth <= 0 || o.outHeight <= 0) throw new IOException("imagem inválida ou formato não suportado");
        int sample = 1;
        while ((long) (o.outWidth / sample) * (o.outHeight / sample) > maxPixels) sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        d.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length, d);
        if (bm == null) throw new IOException("imagem inválida");
        try {
            int w = bm.getWidth(), h = bm.getHeight();
            int[] px = new int[w * h];
            bm.getPixels(px, 0, w, 0, 0, w, h);
            return new RgbImage(w, h, px).rotate(quarterTurns(data));
        } finally {
            bm.recycle();
        }
    }

    /** Clockwise quarter turns that make the photo upright, from its EXIF orientation tag. */
    static int quarterTurns(byte[] data) {
        try {
            int o = new ExifInterface(new ByteArrayInputStream(data)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            if (o == ExifInterface.ORIENTATION_ROTATE_90) return 1;
            if (o == ExifInterface.ORIENTATION_ROTATE_180) return 2;
            if (o == ExifInterface.ORIENTATION_ROTATE_270) return 3;
        } catch (IOException | RuntimeException ignored) { }
        return 0;
    }

    @Override public void close() {}
}
