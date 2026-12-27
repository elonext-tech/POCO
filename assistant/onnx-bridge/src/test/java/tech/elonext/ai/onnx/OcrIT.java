package tech.elonext.ai.onnx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.vision.OcrEngine;
import tech.elonext.ai.vision.OcrPage;
import tech.elonext.ai.vision.OrientationClassifier;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.TextDetector;
import tech.elonext.ai.vision.TextRecognizer;

/**
 * OCR with the real PP-OCR models on the real ONNX Runtime (host build of libelxort over the same 1.28.2
 * runtime). Text is drawn with AWT in several fonts and degradations; ground truth is known exactly, so the
 * character error rate (CER) is measured, not estimated. Synthetic images are NOT a substitute for photos
 * taken with the phone's camera: those results are recorded separately when the device is available.
 * Run: -Delx.ort=<host libonnxruntime.so> -Delx.ocr=<dir with the model folders>.
 */
class OcrIT {
    static File dir;

    /** pt-BR lines written for this test (accents, cedilla, numbers, currency, dates, punctuation). */
    static final String[] LINES = {
        "A reunião foi remarcada para quinta-feira às 14h30.",
        "O orçamento aprovado é de R$ 12.345,67 para 2027.",
        "Ação, coração e informação levam til e cedilha.",
        "Você já confirmou o endereço de entrega em São Paulo?",
        "Prazo final: 15/03/2027, sem prorrogação.",
        "A análise técnica indicou 98,5% de disponibilidade.",
        "Pão de queijo, açaí e guaraná estão no cardápio.",
        "É obrigatório apresentar o documento original.",
        "Telefone para contato: (11) 4002-8922, ramal 305.",
        "O relatório trimestral está na pasta compartilhada.",
        "Média das temperaturas: 23,4 °C em março.",
        "Atenção: não desligue o equipamento durante a atualização.",
        "Fatura nº 2026/0458 — vencimento em 10 de janeiro.",
        "Ele pôs o livro na estante e saiu às pressas.",
        "Consulte o capítulo 7, seção 3.2, página 148.",
        "Eficiência energética: classe A, consumo de 32 kWh/mês.",
        "A senha deve ter no mínimo oito caracteres.",
        "Rua Barão de Itapetininga, 255 — Centro.",
        "Três maçãs custam R$ 4,50 na feira de sábado.",
        "Última atualização do sistema: versão 3.14.2.",
        "Quantos quilômetros faltam até Belo Horizonte?",
        "O índice subiu 0,75 ponto percentual em fevereiro.",
        "Lembre-se de levar o guarda-chuva amanhã cedo.",
        "Tabela 4: comparação entre os métodos avaliados.",
    };

    @BeforeAll
    static void setUp() {
        String ort = System.getProperty("elx.ort", ""), ocr = System.getProperty("elx.ocr", "");
        Assumptions.assumeTrue(!ort.isEmpty() && !ocr.isEmpty() && new File(ocr).isDirectory(), "modelos de OCR ausentes");
        dir = new File(ocr);
    }

    static OnnxSession open(String model) throws IOException {
        return OnnxSession.open(new File(dir, model + "/inference.onnx"), 4, false);
    }

    static List<String> dict(String model) throws IOException {
        return TextRecognizer.dictionary(Files.readAllBytes(new File(dir, model + "/inference.yml").toPath()));
    }

    static String[] fonts() {
        List<String> want = Arrays.asList("DejaVu Sans", "DejaVu Serif", "Liberation Sans", "Liberation Serif", "Liberation Mono", "FreeSans", "Carlito");
        List<String> have = Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        List<String> out = new ArrayList<>();
        for (String f : want) if (have.contains(f)) out.add(f);
        if (out.isEmpty()) out.add(Font.SANS_SERIF);
        return out.toArray(new String[0]);
    }

    /** One text line drawn tightly with a margin: the recognizer alone is measured on these. */
    static RgbImage line(String text, String font, int size, int degrade, Random rnd) {
        Font f = new Font(font, Font.PLAIN, size);
        BufferedImage probe = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        Graphics2D pg = probe.createGraphics();
        pg.setFont(f);
        int w = pg.getFontMetrics().stringWidth(text) + size, h = (int) (size * 1.6);
        pg.dispose();
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        boolean low = degrade == 2;
        g.setColor(low ? new Color(205, 200, 190) : Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(low ? new Color(95, 95, 100) : Color.BLACK);
        g.setFont(f);
        g.drawString(text, size / 2, (int) (size * 1.15));
        g.dispose();
        return degrade(toRgb(img), degrade, rnd);
    }

    static RgbImage toRgb(BufferedImage img) {
        return new RgbImage(img.getWidth(), img.getHeight(), img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth()));
    }

    /** 0 clean · 1 blur + noise · 2 low contrast · 3 low resolution (60% and back). */
    static RgbImage degrade(RgbImage img, int kind, Random rnd) {
        if (kind == 3) return img.resize(Math.max(8, img.width * 6 / 10), Math.max(8, img.height * 6 / 10)).resize(img.width, img.height);
        if (kind != 1) return img;
        int w = img.width, h = img.height;
        int[] p = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int r = 0, g = 0, b = 0, n = 0;
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int xx = Math.min(w - 1, Math.max(0, x + dx)), yy = Math.min(h - 1, Math.max(0, y + dy));
                    int c = img.argb[yy * w + xx];
                    r += c >> 16 & 255; g += c >> 8 & 255; b += c & 255; n++;
                }
                int noise = (int) Math.round(rnd.nextGaussian() * 14);
                p[y * w + x] = 0xFF000000 | clamp(r / n + noise) << 16 | clamp(g / n + noise) << 8 | clamp(b / n + noise);
            }
        }
        return new RgbImage(w, h, p);
    }

    static int clamp(int v) { return v < 0 ? 0 : v > 255 ? 255 : v; }

    static String norm(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFC).replaceAll("\\s+", " ").trim();
    }

    static int distance(String a, String b) {
        int[] ca = a.codePoints().toArray(), cb = b.codePoints().toArray();
        int[] prev = new int[cb.length + 1], cur = new int[cb.length + 1];
        for (int j = 0; j <= cb.length; j++) prev[j] = j;
        for (int i = 1; i <= ca.length; i++) {
            cur[0] = i;
            for (int j = 1; j <= cb.length; j++) cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + (ca[i - 1] == cb[j - 1] ? 0 : 1));
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[cb.length];
    }

    static void report(String name, String text) throws IOException {
        File out = new File("build/reports/ocr/" + name);
        out.getParentFile().mkdirs();
        Files.write(out.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    static long rssKb() {
        try {
            for (String l : Files.readAllLines(new File("/proc/self/status").toPath())) if (l.startsWith("VmHWM:")) return Long.parseLong(l.replaceAll("\\D+", ""));
        } catch (IOException | RuntimeException e) {
            return -1;
        }
        return -1;
    }

    /** Recognizer CER per model over fonts × sizes × degradations (crops given directly, no detection). */
    @Test
    void recognizersAreMeasuredOnPortugueseLines() throws IOException {
        String[] models = {"PP-OCRv6_tiny_rec_onnx", "PP-OCRv6_small_rec_onnx", "latin_PP-OCRv5_mobile_rec_onnx"};
        String[] fonts = fonts();
        int[] sizes = {16, 24, 36};
        String[] kinds = {"limpo", "desfoque+ruído", "baixo contraste", "baixa resolução"};
        StringBuilder md = new StringBuilder("# OCR — reconhecimento de linhas pt-BR (sintético, host x86-64)\n\n");
        md.append("ONNX Runtime ").append(OnnxSession.runtimeVersion()).append(" · fontes: ").append(String.join(", ", fonts))
          .append(" · tamanhos ").append(Arrays.toString(sizes)).append(" px · ").append(LINES.length).append(" frases\n\n");
        md.append("| modelo | limpo | desfoque+ruído | baixo contraste | baixa resolução | total | ms/linha |\n|---|---|---|---|---|---|---|\n");
        double bestTotal = 1;
        for (String m : models) {
            List<String> chars = dict(m);
            try (OnnxSession s = open(m)) {
                TextRecognizer rec = new TextRecognizer(s, chars, 2400, 4800);
                long errs = 0, total = 0, ms = 0, n = 0;
                md.append("| ").append(m);
                for (int k = 0; k < kinds.length; k++) {
                    Random rnd = new Random(42 + k);
                    List<RgbImage> crops = new ArrayList<>();
                    List<String> refs = new ArrayList<>();
                    for (String font : fonts) for (int size : sizes) for (int i = 0; i < LINES.length; i += 3) {
                        String t = LINES[(i + size + font.length()) % LINES.length];
                        crops.add(line(t, font, size, k, rnd));
                        refs.add(t);
                    }
                    long t0 = System.nanoTime();
                    List<TextRecognizer.Result> res = rec.recognize(crops);
                    ms += (System.nanoTime() - t0) / 1_000_000;
                    n += crops.size();
                    long e = 0, c = 0;
                    for (int i = 0; i < refs.size(); i++) {
                        e += distance(norm(res.get(i).text), norm(refs.get(i)));
                        c += norm(refs.get(i)).codePointCount(0, norm(refs.get(i)).length());
                    }
                    errs += e; total += c;
                    md.append(String.format(Locale.ROOT, " | %.2f%%", 100.0 * e / c));
                }
                double cer = (double) errs / total;
                bestTotal = Math.min(bestTotal, cer);
                md.append(String.format(Locale.ROOT, " | **%.2f%%** | %.1f |\n", 100 * cer, (double) ms / n));
            }
        }
        md.append("\nPico de memória do processo (VmHWM): ").append(rssKb() / 1024).append(" MB\n");
        report("recognition.md", md.toString());
        System.out.println(md);
        assertTrue(bestTotal < 0.05, "CER do melhor reconhecedor acima de 5%: " + bestTotal);
    }

    /** A synthetic A4 page at 150 dpi: title, paragraph, two columns and a small table, read end to end. */
    static String[] page = {
        "Relatório de Atividades — Março de 2027",
        "Este documento resume as ações realizadas pela equipe durante o mês.",
        "As metas de atendimento foram cumpridas em todas as unidades.",
    };

    static BufferedImage pageImage(String font) {
        BufferedImage img = new BufferedImage(1240, 1754, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.BLACK);
        g.setFont(new Font(font, Font.BOLD, 40));
        g.drawString(page[0], 100, 160);
        g.setFont(new Font(font, Font.PLAIN, 26));
        g.drawString(page[1], 100, 260);
        g.drawString(page[2], 100, 300);
        // Two columns of running text.
        for (int i = 0; i < 6; i++) {
            g.drawString(COL_LEFT[i], 100, 420 + i * 40);
            g.drawString(COL_RIGHT[i], 660, 420 + i * 40);
        }
        // A small table.
        for (int r = 0; r < TABLE.length; r++) for (int c = 0; c < TABLE[r].length; c++) g.drawString(TABLE[r][c], 100 + c * 340, 800 + r * 44);
        g.dispose();
        return img;
    }

    static final String[] COL_LEFT = {
        "Na primeira semana, a equipe", "revisou os contratos vigentes", "e atualizou o cadastro de", "fornecedores da região sul.", "O prazo médio de resposta", "caiu para dois dias úteis.",
    };
    static final String[] COL_RIGHT = {
        "Na segunda quinzena, foram", "instalados novos sensores", "nas três salas de reunião,", "com economia estimada de", "18% no consumo de energia", "até o fim do trimestre.",
    };
    static final String[][] TABLE = {
        {"Unidade", "Atendimentos", "Satisfação"},
        {"Centro", "1.284", "96,2%"},
        {"Zona Norte", "947", "93,8%"},
        {"Zona Sul", "1.105", "95,1%"},
    };

    static String expectedPageText() {
        StringBuilder b = new StringBuilder();
        for (String s : page) b.append(s).append(' ');
        for (String s : COL_LEFT) b.append(s).append(' ');
        for (String s : COL_RIGHT) b.append(s).append(' ');
        for (String[] r : TABLE) for (String c : r) b.append(c).append(' ');
        return norm(b.toString());
    }

    static OcrEngine engine(OnnxSession det, OnnxSession rec, List<String> chars, OnnxSession pageOri) {
        TextDetector.Settings ds = new TextDetector.Settings();
        return new OcrEngine(new TextDetector(det, ds), new TextRecognizer(rec, chars, 2400, 4800),
                pageOri == null ? null : OrientationClassifier.page(pageOri), null, new OcrEngine.Options());
    }

    /** Whole pages: detection + recognition + reading order (columns kept apart, table rows kept together). */
    @Test
    void pagesAreReadInOrderWithMeasuredErrorRate() throws IOException {
        String[][] combos = {
            {"PP-OCRv6_tiny_det_onnx", "PP-OCRv6_tiny_rec_onnx"},
            {"PP-OCRv6_small_det_onnx", "PP-OCRv6_small_rec_onnx"},
            {"PP-OCRv6_tiny_det_onnx", "latin_PP-OCRv5_mobile_rec_onnx"},
            {"PP-OCRv5_mobile_det_onnx", "latin_PP-OCRv5_mobile_rec_onnx"},
        };
        String[] fonts = fonts();
        String want = expectedPageText();
        StringBuilder md = new StringBuilder("# OCR — páginas A4 sintéticas a 150 dpi (host x86-64)\n\n");
        md.append("| detector | reconhecedor | CER (ordem de leitura) | ms/página | linhas incertas |\n|---|---|---|---|---|\n");
        double best = 1;
        String bestText = "";
        for (String[] c : combos) {
            try (OnnxSession det = open(c[0]); OnnxSession rec = open(c[1])) {
                OcrEngine ocr = engine(det, rec, dict(c[1]), null);
                long errs = 0, total = 0, ms = 0;
                int unsure = 0;
                String sample = "";
                for (String font : fonts) {
                    RgbImage img = toRgb(pageImage(font));
                    long t0 = System.nanoTime();
                    OcrPage p = ocr.read(img);
                    ms += (System.nanoTime() - t0) / 1_000_000;
                    String got = norm(p.text());
                    errs += distance(got, want);
                    total += want.length();
                    unsure += p.uncertainLines().size();
                    if (sample.isEmpty()) sample = p.text();
                }
                double cer = (double) errs / total;
                if (cer < best) { best = cer; bestText = sample; }
                md.append(String.format(Locale.ROOT, "| %s | %s | %.2f%% | %d | %d |\n", c[0], c[1], 100 * cer, ms / fonts.length, unsure));
            }
        }
        md.append("\nTexto lido (melhor combinação, primeira fonte):\n\n```\n").append(bestText).append("\n```\n");
        report("pages.md", md.toString());
        System.out.println(md);
        assertTrue(best < 0.05, "CER de página acima de 5%: " + best);
        // Reading order: the left column comes before the right one, and table rows stay on their rows.
        String flat = norm(bestText);
        assertTrue(flat.indexOf("fornecedores da região sul") < flat.indexOf("Na segunda quinzena"), flat);
        assertTrue(flat.contains("Centro 1.284 96,2%"), flat);
    }

    /** A page photographed sideways is turned upright by the page-orientation model before reading. */
    @Test
    void aSidewaysPageIsTurnedUprightBeforeReading() throws IOException {
        try (OnnxSession det = open("PP-OCRv6_tiny_det_onnx"); OnnxSession rec = open("PP-OCRv6_tiny_rec_onnx"); OnnxSession ori = open("PP-LCNet_x1_0_doc_ori_onnx")) {
            OcrEngine ocr = engine(det, rec, dict("PP-OCRv6_tiny_rec_onnx"), ori);
            RgbImage upright = toRgb(pageImage(fonts()[0]));
            StringBuilder md = new StringBuilder("# OCR — orientação da página\n\n| girada (horário) | rotação detectada e desfeita | CER |\n|---|---|---|\n");
            for (int q = 0; q < 4; q++) {
                OcrPage p = ocr.read(upright.rotate(q));
                double cer = (double) distance(norm(p.text()), expectedPageText()) / expectedPageText().length();
                md.append(String.format(Locale.ROOT, "| %d° | %d° | %.2f%% |\n", q * 90, p.rotation, 100 * cer));
                assertTrue(cer < 0.08, "página girada " + q * 90 + "° lida com CER " + cer);
                assertEquals(q * 90, p.rotation, "rotação detectada para página girada " + q * 90 + "°");
            }
            report("orientation.md", md.toString());
            System.out.println(md);
        }
    }
}
