package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.SemanticCache;
import tech.elonext.ai.engine.NativeEmbedder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Cache semântico com embeddings reais (EmbeddingGemma 300M q8, host). Os pares de
 * test-fixtures/semantic-cache-dev.tsv (escritos à mão, não cegos) são divididos em duas metades por posição
 * dentro de cada rótulo: o limiar é escolhido só com a metade "escolha" (maior cosseno de um par diferente,
 * mais 0,02, arredondado para cima a 0,01), e o resultado é relatado na metade "relato", pela própria classe
 * SemanticCache (camada canônica, guarda de números e camada de embedding).
 */
class SemanticCacheIT {
    @Test void thresholdChosenOnOneHalfReportedOnTheOther() throws Exception {
        String eng = System.getProperty("elx.engine", "");
        File m = new File(System.getProperty("elx.models", ""), "embgemma-300m-q8.gguf");
        assumeTrue(new File(eng).canExecute() && m.isFile(), "sem motor ou modelo de embedding");
        List<String[]> pairs = new ArrayList<>();
        for (String l : Files.readAllLines(Paths.get("../test-fixtures/semantic-cache-dev.tsv"), StandardCharsets.UTF_8))
            if (!l.startsWith("#") && !l.trim().isEmpty()) pairs.add(l.split("\t"));
        Map<String, Integer> seen = new HashMap<>();
        List<String[]> choose = new ArrayList<>(), report = new ArrayList<>();
        for (String[] p : pairs) {
            int i = seen.merge(p[0], 1, Integer::sum);
            (i % 2 == 1 ? choose : report).add(p);
        }
        StringBuilder md = new StringBuilder("# Cache semântico (host x86_64, EmbeddingGemma 300M q8)\n\n");
        try (NativeEmbedder e = NativeEmbedder.start("embeddinggemma-300m-q8", "embeddinggemma", eng, m.getPath(), 4, 60_000)) {
            double maxDiff = -1;
            StringBuilder chooseTable = new StringBuilder("\n## Metade de escolha (cossenos)\n\n| rótulo | cosseno | A | B |\n|---|---|---|---|\n");
            for (String[] p : choose) {
                double s = cos(e.embedQuery(p[1]), e.embedQuery(p[2]));
                if (p[0].equals("diff")) maxDiff = Math.max(maxDiff, s);
                chooseTable.append(String.format(Locale.ROOT, "| %s | %.3f | %s | %s |%n", p[0], s, p[1], p[2]));
            }
            double chosen = Math.ceil((maxDiff + 0.02) * 100 - 1e-9) / 100;
            md.append(String.format(Locale.ROOT, "Metade de escolha: %d pares; maior cosseno de par diferente %.3f; limiar escolhido %.2f (constante no código %.2f).%n%n",
                choose.size(), maxDiff, chosen, SemanticCache.EMBEDDING_THRESHOLD));
            assertTrue(SemanticCache.EMBEDDING_THRESHOLD >= chosen, "a constante não pode ser mais frouxa que o limiar escolhido");

            int same = 0, sameHit = 0, diff = 0, diffHit = 0;
            md.append("| rótulo | cosseno | reaproveitou | A | B |\n|---|---|---|---|---|\n");
            for (String[] p : report) {
                SemanticCache c = new SemanticCache(16, 60_000, SemanticCache.EMBEDDING_THRESHOLD, () -> 0L);
                c.put(c.probe(p[1], "m", e), "resposta");
                SemanticCache.Probe probe = c.probe(p[2], "m", e);
                boolean hit = probe.hit != null;
                double s = cos(e.embedQuery(p[1]), e.embedQuery(p[2]));
                if (p[0].equals("same")) { same++; if (hit) sameHit++; } else { diff++; if (hit) diffHit++; }
                md.append(String.format(Locale.ROOT, "| %s | %.3f | %s | %s | %s |%n", p[0], s, hit ? "sim" : "não", p[1], p[2]));
            }
            md.insert(md.indexOf("| rótulo"), String.format(Locale.ROOT,
                "Metade de relato: %d pares. Resposta errada reaproveitada: %d de %d pares diferentes. Paráfrases reaproveitadas: %d de %d.%n%n", report.size(), diffHit, diff, sameHit, same));
            md.append(chooseTable);
            Path out = Paths.get("build/reports/semantic-cache.md");
            Files.createDirectories(out.getParent());
            Files.write(out, md.toString().getBytes(StandardCharsets.UTF_8));
            System.out.println(md);
            assertEquals(0, diffHit, "nenhuma resposta de outra pergunta pode ser reaproveitada na metade de relato");
        }
    }

    static double cos(float[] a, float[] b) { double d = 0; for (int i = 0; i < a.length; i++) d += a[i] * b[i]; return d; }
}
