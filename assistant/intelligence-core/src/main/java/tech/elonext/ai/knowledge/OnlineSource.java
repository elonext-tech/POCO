package tech.elonext.ai.knowledge;

import java.io.IOException;
import java.util.List;

/**
 * Optional online lookup (etapa 53), used only when the owner turned it on, there is a connection and nothing offline
 * answers. Only the content words of the question are sent, never memories, documents or the conversation. The
 * implementation must use a free public source, honor its limits and never bypass paywalls or blocks.
 */
public interface OnlineSource {
    /** Shown in the answer, e.g. "Wikipédia (online)". */
    String name();

    /** Up to {@code k} pages for the terms. Throws {@link IOException} without connection or on any failure. */
    List<Page> search(String terms, int k) throws IOException;

    final class Page {
        public final String title, text, url, date, license;
        public Page(String title, String text, String url, String date, String license) {
            this.title = title; this.text = text; this.url = url; this.date = date; this.license = license;
        }
    }
}
