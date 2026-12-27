package tech.elonext.ai;

import org.junit.jupiter.api.*;
import tech.elonext.ai.knowledge.*;
import tech.elonext.ai.storage.Schema;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class KnowledgeTest {
    KnowledgeBase kb;
    @BeforeEach void setUp() { JdbcDb db = JdbcDb.memory(); Schema.migrate(db); kb = new KnowledgeBase(db, System::currentTimeMillis); }

    static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    static byte[] docx(String... paragraphs) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(o)) {
            z.putNextEntry(new ZipEntry("word/document.xml"));
            StringBuilder b = new StringBuilder("<?xml version=\"1.0\"?><w:document><w:body>");
            for (String p : paragraphs) {
                boolean h = p.startsWith("#");
                b.append("<w:p>").append(h ? "<w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr>" : "").append("<w:r><w:t>").append(p.replace("#", "").replace("&", "&amp;")).append("</w:t></w:r></w:p>");
            }
            z.write(utf8(b.append("</w:body></w:document>").toString()));
        }
        return o.toByteArray();
    }

    @Test void importsSearchesAndCites() throws Exception {
        kb.importDocument("android.md", utf8("# Serviços\nUm Foreground Service exige notificação visível enquanto roda.\n\n# Binder\nO Binder limita transações a cerca de 1 MB; use ParcelFileDescriptor para dados grandes."), "teste", "android", "CC-BY");
        kb.importDocument("garantia.html", utf8("<html><body><h1>Garantia</h1><p>A garantia é de 12 meses &amp; cobre defeitos.</p><script>alert(1)</script></body></html>"), "teste", "manual", "própria");
        kb.importDocument("politica.docx", docx("#Reembolso", "O reembolso ocorre em até 30 dias após o pedido."), "teste", "política", "própria");
        List<KnowledgeBase.Evidence> e = kb.search("qual o limite de transação do Binder?", 3);
        assertFalse(e.isEmpty());
        assertEquals("android › Binder", e.get(0).citation());
        assertTrue(kb.search("garantia meses", 3).get(0).text.contains("12 meses & cobre"));
        assertFalse(kb.search("garantia meses", 3).get(0).text.contains("alert"));
        assertEquals("politica › Reembolso", kb.search("prazo de reembolso", 3).get(0).citation());
        assertTrue(kb.search("receita de feijoada", 3).isEmpty(), "abstains when nothing is relevant");
        assertTrue(kb.importDocument("copia.md", utf8("# Serviços\nUm Foreground Service exige notificação visível enquanto roda.\n\n# Binder\nO Binder limita transações a cerca de 1 MB; use ParcelFileDescriptor para dados grandes."), "x", null, null).duplicate);
        assertEquals(3, kb.count());
    }

    @Test void rejectsUnsupportedAndHostileInputs() {
        assertThrows(IOException.class, () -> kb.importDocument("scan.pdf", new byte[10], "x", null, null));
        assertThrows(IOException.class, () -> new DocumentParser().parse("big.txt", new byte[(int) DocumentParser.MAX_BYTES + 1]));
    }

    @Test void chunksLongTextWithOverlapAndHeadings() {
        StringBuilder b = new StringBuilder("# Capítulo\n");
        for (int i = 0; i < 60; i++) b.append("Frase número ").append(i).append(" sobre o assunto principal do capítulo. ");
        List<Chunker.Chunk> c = new Chunker(800, 120).split(DocumentParser.markdown(b.toString()));
        assertTrue(c.size() >= 3);
        for (Chunker.Chunk x : c) { assertEquals("Capítulo", x.heading); assertTrue(x.text.length() <= 1700); }
    }
}
