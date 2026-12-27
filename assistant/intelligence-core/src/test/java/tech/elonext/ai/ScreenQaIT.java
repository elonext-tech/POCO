package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.engine.NativeLlm;
import tech.elonext.ai.vision.RgbImage;
import tech.elonext.ai.vision.VisualAssistant;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Capacity 76 (screen understanding) measured with the project's VLM on real Android screenshots: 40 questions of
 * bevaya/RICO-ScreenQA-Short (CC-BY-4.0, Rico screens), split test, one question per screen, drawn once with a fixed seed
 * into a directory with index.tsv (file, screen id, question in English, accepted answers separated by "|").
 * The question goes through VisualAssistant QUESTION (production prompt, pt-BR answer, no OCR fusion: the model reads the
 * screen by itself). Scoring, fixed before the run:
 * <ul>
 *   <li>strict: some accepted answer, folded, is contained in the answer (numbers also by value, "two" = "dois" = "2");</li>
 *   <li>lenient: at least half of the content words of some accepted answer appear in the answer (translation of long
 *       English answers to Portuguese loses the strict match);</li>
 *   <li>"&lt;no answer&gt;": right when the answer says it is not visible / not shown / it does not know.</li>
 * </ul>
 *   ./gradlew :intelligence-core:test --tests '*ScreenQaIT*' -Delx.engine=… -Delx.models=… -Delx.vision=… -Delx.screens=<dir> [-Delx.vlm=2b]
 */
class ScreenQaIT {
    static final String[][] NUM = {{"0", "zero"}, {"1", "one", "um", "uma"}, {"2", "two", "dois", "duas"}, {"3", "three", "tres"}, {"4", "four", "quatro"},
        {"5", "five", "cinco"}, {"6", "six", "seis"}, {"7", "seven", "sete"}, {"8", "eight", "oito"}, {"9", "nine", "nove"}, {"10", "ten", "dez"}};

    static String fold(String s) {
        String d = java.text.Normalizer.normalize(s.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD).replaceAll("\\p{Mn}", "");
        d = (" " + d.replaceAll("[^a-z0-9]+", " ").trim() + " ");
        for (String[] n : NUM) for (int i = 1; i < n.length; i++) d = d.replace(" " + n[i] + " ", " " + n[0] + " ");
        return d;
    }

    static final Set<String> STOP = new HashSet<>(Arrays.asList("the", "and", "for", "with", "from", "that", "this", "are", "is", "of", "to", "in", "on", "a", "an", "it", "its", "by", "at", "or", "as", "be"));

    static boolean strict(String answer, String[] accepted) {
        String a = fold(answer);
        for (String g : accepted) { String f = fold(g); if (f.trim().length() > 0 && a.contains(f)) return true; }
        return false;
    }

    static boolean lenient(String answer, String[] accepted) {
        String a = fold(answer);
        for (String g : accepted) {
            int n = 0, hit = 0;
            for (String w : fold(g).trim().split(" ")) {
                if (w.isEmpty() || STOP.contains(w)) continue;
                n++;
                if (a.contains(" " + w + " ")) hit++;
            }
            if (n > 0 && hit * 2 >= n) return true;
        }
        return false;
    }

    static boolean abstains(String answer) {
        String a = fold(answer);
        return a.matches(".*\\b(nao (tem certeza|tenho certeza|ha|consigo|e possivel|aparece|aparecem|esta|estao|mostra|mostram|sei|encontr\\w*|vejo|existe|identific\\w*|indica\\w*|visivel|informa\\w*)|sem informac\\w*|nenhum\\w*)\\b.*");
    }

    @Test void answersQuestionsAboutRealScreens() throws Exception {
        String engine = System.getProperty("elx.engine", ""), dirName = System.getProperty("elx.screens", ""), vision = System.getProperty("elx.vision", "");
        String which = System.getProperty("elx.vlm", "").isEmpty() ? "2b" : System.getProperty("elx.vlm");
        File model = new File(System.getProperty("elx.models", ""), "qwen35-" + which + ".gguf");
        File proj = new File(vision, "mmproj-qwen35-" + which + "-f16.gguf");
        File dir = new File(dirName), index = new File(dir, "index.tsv");
        assumeTrue(new File(engine).canExecute() && model.isFile() && proj.isFile() && index.isFile(), "motor, VLM ou capturas ausentes");
        List<String[]> rows = new ArrayList<>();
        for (String l : Files.readAllLines(index.toPath(), StandardCharsets.UTF_8)) if (!l.isEmpty() && !l.startsWith("#") && rows.size() < Integer.getInteger("elx.screens.n", 40)) rows.add(l.split("\t"));
        int strictOk = 0, lenientOk = 0, none = 0, noneOk = 0;
        long ms = 0;
        StringBuilder log = new StringBuilder();
        try (NativeLlm llm = NativeLlm.start("qwen3.5-" + which, engine, model.getPath(), proj.getPath(), 4096, Integer.getInteger("elx.threads", 2), 0f, 900_000)) {
            VisualAssistant va = new VisualAssistant(llm, null);
            for (String[] r : rows) {
                BufferedImage img = ImageIO.read(new File(dir, r[0]));
                RgbImage rgb = new RgbImage(img.getWidth(), img.getHeight(), img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth()));
                VisualAssistant.Result res = va.answer(rgb, VisualAssistant.Task.QUESTION, r[2], false, null);
                ms += res.totalMs;
                String[] accepted = r[3].split("\\|");
                boolean s, l;
                if (r[3].equals("<no answer>")) { none++; s = l = abstains(res.text); if (s) noneOk++; }
                else { s = strict(res.text, accepted); l = s || lenient(res.text, accepted); }
                if (s) strictOk++;
                if (l) lenientOk++;
                String line = r[0] + "\t" + res.totalMs + " ms\t" + (s ? "certo" : l ? "parcial" : "errado") + "\t" + r[2] + "\t[" + r[3] + "]\t" + res.text.replace('\n', ' ');
                log.append(line).append('\n');
                System.out.println(line);
                Bench.append("screen-qa.progress", line + "\n");
            }
        }
        String summary = String.format(Locale.ROOT,
            "Compreensão de tela (capacidade 76), VisualAssistant QUESTION sem OCR, qwen3.5-%s + mmproj, %d perguntas de RICO-ScreenQA-Short (CC-BY-4.0), host x86-64 com CPU compartilhada:%n"
                + "  estrito %d/%d = %.1f%%; tolerante (metade dos termos) %d/%d = %.1f%%; sem resposta na tela, abstenção correta %d/%d; %.1f s por pergunta%n",
            which, rows.size(), strictOk, rows.size(), 100.0 * strictOk / rows.size(), lenientOk, rows.size(), 100.0 * lenientOk / rows.size(), noneOk, none, ms / 1000.0 / rows.size());
        Bench.report("screen-qa.txt", summary + log);
        assertFalse(rows.isEmpty());
    }
}
