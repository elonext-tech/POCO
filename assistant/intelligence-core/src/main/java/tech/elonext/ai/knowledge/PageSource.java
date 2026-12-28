package tech.elonext.ai.knowledge;

import java.io.IOException;
import tech.elonext.ai.vision.RgbImage;

/**
 * A paged document read one page at a time (a PDF through Android's PdfRenderer, an image, a test
 * fixture). Pages are never rendered all at once: the reader asks for one page, uses it and drops it.
 */
public interface PageSource extends AutoCloseable {
    int pageCount() throws IOException;

    /** The page's own text layer, or null when there is none (scans, photos) or it cannot be read here. */
    String text(int page) throws IOException;

    /** The page rendered on a white background with at most maxPixels pixels. */
    RgbImage render(int page, long maxPixels) throws IOException;

    @Override
    void close();
}
