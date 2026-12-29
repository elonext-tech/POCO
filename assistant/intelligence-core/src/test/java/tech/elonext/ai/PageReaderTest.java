package tech.elonext.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.knowledge.DocumentParser;
import tech.elonext.ai.knowledge.KnowledgeBase;
import tech.elonext.ai.knowledge.PageReader;
import tech.elonext.ai.knowledge.PageSource;
import tech.elonext.ai.vision.Layout;
import tech.elonext.ai.vision.OcrPage;
import tech.elonext.ai.vision.RgbImage;

/** Page-by-page reading: text layer first, OCR only where it is missing, never two pages at once. */
class PageReaderTest {
    static final String LONG = "O contrato de prestação de serviços tem vigência de doze meses, renovável por igual período, "
        + "e pode ser rescindido por qualquer das partes com aviso prévio de trinta dias. Os valores serão reajustados "
        + "anualmente pelo índice oficial de inflação, conforme a cláusula quarta, e pagos até o quinto dia útil de cada mês.";

    /** Pages: text layer (null = none) and whether the rendered page is blank. */
    static final class FakeSource implements PageSource {
        final String[] layers;
        final boolean[] blank;
        int rendered, maxAlive, alive;
        final List<Integer> order = new ArrayList<>();
        boolean closed;

        FakeSource(String[] layers, boolean[] blank) { this.layers = layers; this.blank = blank; }

        @Override public int pageCount() { return layers.length; }
        @Override public String text(int page) { order.add(page); return layers[page]; }
        @Override public RgbImage render(int page, long maxPixels) {
            rendered++;
            alive++;
            maxAlive = Math.max(maxAlive, alive);
            int w = 200, h = 280;
            assertTrue((long) w * h <= maxPixels);
            RgbImage img = RgbImage.filled(w, h, 0xFFFFFF);
            if (!blank[page]) for (int x = 20; x < 180; x++) img.argb[100 * w + x] = 0xFF000000;   // a "line of text"
            alive--;
            return img;
        }
        @Override public void close() { closed = true; }
    }

    /** OCR stand-in: one line per page, unsure on page 2. */
    static final class FakeOcr implements PageReader.Ocr {
        int calls;
        @Override public OcrPage read(RgbImage page) {
            calls++;
            List<OcrPage.Line> lines = new ArrayList<>();
            lines.add(new OcrPage.Line("Cabeçalho digital", 0.99, 0.95, 20, 10, 180, 30, false));
            lines.add(new OcrPage.Line("Página digitalizada número " + calls + " com o texto lido pelo OCR em português", calls == 2 ? 0.7 : 0.97, 0.5, 20, 90, 180, 110, calls == 2));
            return new OcrPage(page.width, page.height, 0, Layout.blocks(lines));
        }
    }

    @Test
    void textLayerFirstOcrOnlyWhereMissingSparseOrGarbled() throws IOException {
        String[] layers = {LONG, null, "Cabeçalho digital", "(cid:12)(cid:45)(cid:77)(cid:3)", null};
        boolean[] blank = {false, false, false, false, true};
        FakeSource src = new FakeSource(layers, blank);
        FakeOcr ocr = new FakeOcr();
        List<String> progress = new ArrayList<>();
        PageReader.Result r = new PageReader(ocr, 4_000_000).read("Contrato", "application/pdf", src, () -> false, (d, t) -> progress.add(d + "/" + t));
        PageReader.Stats st = r.stats;
        assertEquals(5, st.pages);
        assertEquals(1, st.textLayer, "só a página 1 tem texto próprio suficiente");
        assertEquals(3, st.ocr, "sem texto, texto esparso (só cabeçalho) e texto ilegível vão ao OCR");
        assertEquals(1, st.blank);
        assertEquals(3, ocr.calls);
        assertEquals(1, src.maxAlive, "uma página por vez");
        assertEquals(Arrays.asList(0, 1, 2, 3, 4), src.order);
        assertEquals(Arrays.asList("1/5", "2/5", "3/5", "4/5", "5/5"), progress);
        List<DocumentParser.Section> s = r.parsed.sections;
        assertEquals(4, s.size());
        assertEquals(Integer.valueOf(1), s.get(0).page);
        assertTrue(s.get(0).text.startsWith("O contrato de prestação"));
        assertEquals(Integer.valueOf(2), s.get(1).page);
        assertTrue(s.get(1).text.contains("Página digitalizada número 1"));
        // The OCR'd page 3 replaces its sparse layer and still contains the digital header.
        assertTrue(s.get(2).text.startsWith("Cabeçalho digital"), s.get(2).text);
        assertTrue(s.get(2).text.endsWith("[?]"), "linha incerta marcada: " + s.get(2).text);
        assertEquals(1, st.uncertainLines);
        assertTrue(st.summary().contains("3 por OCR"), st.summary());
    }

    @Test
    void withoutOcrPagesWithoutTextAreReportedNotInvented() throws IOException {
        FakeSource src = new FakeSource(new String[] {LONG, null, null}, new boolean[] {false, false, false});
        PageReader.Result r = new PageReader(null, 4_000_000).read("Scan", "application/pdf", src, null, null);
        assertEquals(1, r.parsed.sections.size());
        assertEquals(2, r.stats.skipped);
        assertEquals(0, src.rendered, "sem OCR nada é renderizado");
        assertTrue(r.stats.warnings.get(0).contains("instale a leitura de textos"));
    }

    @Test
    void readingStopsWhenCancelledBetweenPages() {
        FakeSource src = new FakeSource(new String[] {LONG, LONG, LONG}, new boolean[3]);
        int[] calls = {0};
        IOException e = assertThrows(IOException.class, () -> new PageReader(null, 1_000_000).read("x", "application/pdf", src, () -> calls[0]++ >= 2, null));
        assertTrue(e.getMessage().contains("página 3"), e.getMessage());
    }

    @Test
    void ocrPagesAreSearchableWithPageCitationsAndDeduplicated() throws Exception {
        JdbcDb db = JdbcDb.memory();
        tech.elonext.ai.storage.Schema.migrate(db);
        KnowledgeBase kb = new KnowledgeBase(db, () -> 1000L);
        FakeSource src = new FakeSource(new String[] {null, LONG}, new boolean[] {false, false});
        PageReader.Result r = new PageReader(new FakeOcr(), 4_000_000).read("Digitalizado", "application/pdf", src, null, null);
        byte[] bytes = "%PDF-1.7 bytes".getBytes(StandardCharsets.UTF_8);
        KnowledgeBase.Imported a = kb.importParsed(r.parsed, bytes, "arquivo local", null, null);
        assertFalse(a.duplicate);
        assertTrue(kb.importParsed(r.parsed, bytes, "arquivo local", null, null).duplicate);
        assertTrue(kb.existing(bytes) != null);
        List<KnowledgeBase.Evidence> ev = kb.search("página digitalizada lida pelo OCR", 3);
        assertFalse(ev.isEmpty());
        assertTrue(ev.get(0).citation().endsWith("p. 1"), ev.get(0).citation());
        List<KnowledgeBase.Evidence> ev2 = kb.search("aviso prévio de trinta dias", 3);
        assertTrue(ev2.get(0).citation().endsWith("p. 2"), ev2.get(0).citation());
    }
}
