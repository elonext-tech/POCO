package tech.elonext.ai.app;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.graphics.pdf.content.PdfPageTextContent;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import tech.elonext.ai.knowledge.PageSource;
import tech.elonext.ai.vision.RgbImage;

/**
 * A PDF read page by page with Android's PdfRenderer: the page's own text layer (Android 15+), and the
 * page rendered at up to 200 dpi within a pixel budget when OCR is needed. The bytes go to a private temp
 * file (PdfRenderer needs a seekable file) that is deleted on close; one page is open at a time.
 */
final class PdfSource implements PageSource {
    static final float MAX_DPI = 200f;

    private final File temp;
    private final ParcelFileDescriptor fd;
    private final PdfRenderer renderer;

    PdfSource(File cacheDir, byte[] data) throws IOException {
        temp = File.createTempFile("elx-pdf", ".pdf", cacheDir);
        try (FileOutputStream o = new FileOutputStream(temp)) { o.write(data); }
        ParcelFileDescriptor f = null;
        try {
            f = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY);
            renderer = new PdfRenderer(f);
        } catch (SecurityException e) {
            close(f);
            throw new IOException("PDF protegido por senha: não é lido");
        } catch (IOException | RuntimeException e) {
            close(f);
            throw new IOException("PDF inválido ou corrompido: " + e.getMessage());
        }
        fd = f;
    }

    private void close(ParcelFileDescriptor f) {
        try { if (f != null) f.close(); } catch (IOException ignored) { }
        if (!temp.delete()) temp.deleteOnExit();
    }

    @Override public int pageCount() { return renderer.getPageCount(); }

    @Override public String text(int page) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return null;
        try (PdfRenderer.Page p = renderer.openPage(page)) {
            StringBuilder b = new StringBuilder();
            for (PdfPageTextContent t : p.getTextContents()) b.append(t.getText()).append('\n');
            return b.toString();
        } catch (RuntimeException | LinkageError e) {
            return null;   // no usable text layer here: the reader falls back to OCR
        }
    }

    @Override public RgbImage render(int page, long maxPixels) throws IOException {
        try (PdfRenderer.Page p = renderer.openPage(page)) {
            double pts = (double) p.getWidth() * p.getHeight();
            double scale = Math.min(MAX_DPI / 72.0, Math.sqrt(maxPixels / Math.max(1.0, pts)));
            int w = Math.max(1, (int) (p.getWidth() * scale)), h = Math.max(1, (int) (p.getHeight() * scale));
            Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            try {
                bm.eraseColor(Color.WHITE);
                Matrix m = new Matrix();
                m.setScale((float) scale, (float) scale);
                p.render(bm, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                int[] px = new int[w * h];
                bm.getPixels(px, 0, w, 0, 0, w, h);
                return new RgbImage(w, h, px);
            } finally {
                bm.recycle();
            }
        } catch (RuntimeException e) {
            throw new IOException("falha ao renderizar a página " + (page + 1) + ": " + e.getMessage());
        }
    }

    @Override public void close() {
        renderer.close();
        close(fd);
    }
}
