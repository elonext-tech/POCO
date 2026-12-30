package tech.elonext.ai.knowledge;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import tech.elonext.ai.vision.OcrPage;
import tech.elonext.ai.vision.RgbImage;

/**
 * Reads a paged document page by page: the page's text layer first, OCR only where it is missing or too
 * sparse to be the whole page (a scanned page with a digital header). Each page becomes a section with
 * its number, so answers can cite "p. 12". Unsure OCR lines are kept and marked "[?]" instead of being
 * guessed. Work is bounded (pages, pixels) and can be cancelled between pages.
 */
public final class PageReader {
    /** OCR of one rendered page (OcrEngine::read on the device). */
    public interface Ocr {
        OcrPage read(RgbImage page) throws IOException;
    }

    public interface Progress {
        void page(int done, int total);
    }

    public static final class Stats {
        public int pages, textLayer, ocr, blank, skipped, uncertainLines;
        public double ocrConfidence;
        public final List<String> warnings = new ArrayList<>();

        public String summary() {
            StringBuilder b = new StringBuilder();
            b.append(pages).append(" páginas: ").append(textLayer).append(" com texto próprio, ").append(ocr).append(" por OCR");
            if (blank > 0) b.append(", ").append(blank).append(" em branco");
            if (skipped > 0) b.append(", ").append(skipped).append(" sem leitura");
            if (ocr > 0) b.append(String.format(java.util.Locale.ROOT, " (confiança média do OCR %.0f%%", 100 * ocrConfidence)).append(uncertainLines > 0 ? ", " + uncertainLines + " linhas incertas marcadas [?])" : ")");
            return b.toString();
        }
    }

    public static final class Result {
        public final DocumentParser.Parsed parsed;
        public final Stats stats;

        Result(DocumentParser.Parsed parsed, Stats stats) { this.parsed = parsed; this.stats = stats; }
    }

    /** Below this many characters a text layer may be only a header over a scanned page: OCR is tried too. */
    public static final int SPARSE_CHARS = 300;
    public static final int MAX_PAGES = 2000;

    private final Ocr ocr;
    private final long maxPixels;

    /** @param ocr null when no OCR model is installed: pages without a text layer are then reported, not read. */
    public PageReader(Ocr ocr, long maxPixels) {
        this.ocr = ocr;
        this.maxPixels = maxPixels;
    }

    public Result read(String title, String mime, PageSource src, BooleanSupplier cancelled, Progress progress) throws IOException {
        int n = src.pageCount();
        if (n <= 0) throw new IOException("documento sem páginas");
        if (n > MAX_PAGES) throw new IOException("documento com mais de " + MAX_PAGES + " páginas");
        Stats st = new Stats();
        st.pages = n;
        List<DocumentParser.Section> sections = new ArrayList<>();
        double confSum = 0;
        int confPages = 0;
        Exception failure = null;
        for (int i = 0; i < n; i++) {
            if (cancelled != null && cancelled.getAsBoolean()) throw new IOException("leitura cancelada na página " + (i + 1));
            try {
                String layer = clean(src.text(i));
                boolean usable = usableText(layer);
                String text = usable ? layer : null;
                boolean fromOcr = false;
                if ((!usable || layer.length() < SPARSE_CHARS) && ocr != null) {
                    RgbImage img = src.render(i, maxPixels);
                    if (img.lumaStdDev() < 2.0) {
                        if (text == null) st.blank++;
                    } else {
                        OcrPage p = ocr.read(img);
                        String read = marked(p);
                        // The OCR of the whole page includes any digital header, so it replaces a sparser layer.
                        if (read.length() > (text == null ? 0 : text.length())) {
                            text = read;
                            fromOcr = true;
                            st.ocr++;
                            st.uncertainLines += p.uncertainLines().size();
                            if (p.characters() > 0) { confSum += p.meanConfidence(); confPages++; }
                        }
                    }
                }
                if (text == null) {
                    if (ocr == null && !usable) { st.skipped++; if (st.warnings.size() < 5) st.warnings.add("página " + (i + 1) + " é uma imagem: baixe a leitura de textos em Ajustes › Dispositivos e atualizações › Armazenamento para lê-la"); }
                } else {
                    if (!fromOcr) st.textLayer++;
                    sections.add(new DocumentParser.Section(null, text, i + 1));
                }
            } catch (IOException | RuntimeException e) {   // one damaged page does not cost the rest of the document
                failure = e;
                st.skipped++;
                if (st.warnings.size() < 5) st.warnings.add("página " + (i + 1) + " danificada: não foi lida");
            }
            if (progress != null) progress.page(i + 1, n);
        }
        if (sections.isEmpty() && failure != null) throw new IOException("arquivo danificado: nenhuma página pôde ser lida", failure);
        st.ocrConfidence = confPages == 0 ? 0 : confSum / confPages;
        return new Result(new DocumentParser.Parsed(title, mime, sections), st);
    }

    /** OCR text in reading order with unsure lines marked. */
    static String marked(OcrPage p) {
        StringBuilder sb = new StringBuilder();
        for (List<List<OcrPage.Line>> block : p.blocks) {
            if (sb.length() > 0) sb.append("\n\n");
            for (int r = 0; r < block.size(); r++) {
                if (r > 0) sb.append('\n');
                boolean unsure = false;
                for (int k = 0; k < block.get(r).size(); k++) {
                    OcrPage.Line l = block.get(r).get(k);
                    if (k > 0) sb.append(' ');
                    sb.append(l.text);
                    unsure |= l.uncertain;
                }
                if (unsure) sb.append(" [?]");
            }
        }
        return sb.toString();
    }

    static String clean(String s) {
        if (s == null) return "";
        return s.replace("\r\n", "\n").replace('\r', '\n').replace("\u00A0", " ").replaceAll("[ \\t]+", " ").replaceAll(" *\\n *", "\n").replaceAll("\\n{3,}", "\n\n").trim();
    }

    /**
     * A text layer worth using: some words, and mostly letters, digits and ordinary punctuation (a layer of
     * replacement characters or "(cid:12)" glyph codes from a font without a Unicode map is not text).
     */
    static boolean usableText(String s) {
        if (s == null || s.isEmpty() || s.contains("(cid:")) return false;
        int good = 0, bad = 0, alnum = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) continue;
            if (Character.isLetterOrDigit(c)) { alnum++; good++; }
            else if (c == '\uFFFD' || Character.isISOControl(c) || (c >= '\uE000' && c <= '\uF8FF')) bad++;
            else good++;
        }
        return alnum >= 20 && bad * 10 < good;
    }
}
