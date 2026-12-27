package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.language.*;
import tech.elonext.ai.learning.IntentLearner;
import tech.elonext.ai.learning.LearningEngine;
import tech.elonext.ai.storage.Schema;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression floors for the measured quality of the deterministic layers. The floors are the values
 * measured when this suite was written minus a small margin; raising quality should raise them.
 */
class EvaluationTest {
    @Test void blindIntentAccuracy() throws Exception { blind("intents-blind.tsv", "intents-blind.txt", FLOOR_ACC, FLOOR_CONF_PRECISION); }

    /** Second blind set, frozen before the changes after commit 0838d46 (LEARNING_BENCHMARK.md). */
    @Test void blindIntentAccuracy2() throws Exception { blind("intents-blind-2.tsv", "intents-blind-2.txt", FLOOR_ACC_2, FLOOR_CONF_PRECISION_2); }
    static final double FLOOR_ACC_2 = 0.85, FLOOR_CONF_PRECISION_2 = 0.90;   // first measurement 0.914 (PA), now 0.879 / 0.940 with PA + trigrams

    static void blind(String file, String reportName, double floorAcc, double floorPrecision) throws Exception {
        JdbcDb db = JdbcDb.memory(); Schema.migrate(db);
        Normalizer n = new Normalizer();
        IntentModel c = IntentLearner.standard();   // the classifier the orchestrator uses
        new LearningEngine(db, System::currentTimeMillis, n, c).load();
        int total = 0, right = 0, confident = 0, confidentRight = 0;
        StringBuilder errors = new StringBuilder();
        Map<String, int[]> per = new TreeMap<>();
        for (String[] row : Bench.tsv(file)) {
            IntentClassifier.Prediction p = c.predict(n.normalize(row[1]));
            boolean ok = row[0].equals(p.intent);
            total++; if (ok) right++;
            per.computeIfAbsent(row[0], k -> new int[2])[ok ? 0 : 1]++;
            if (p.confidence >= 0.45 && p.margin >= 0.1) { confident++; if (ok) confidentRight++; }
            if (!ok) errors.append("  ").append(row[0]).append(" ✗ ").append(p).append(" ← \"").append(row[1]).append("\"\n");
        }
        double acc = right / (double) total, precisionConfident = confidentRight / (double) Math.max(1, confident);
        StringBuilder r = new StringBuilder(String.format(Locale.ROOT, file + ": %d frases: acurácia %.3f; com confiança ≥0,45 e margem ≥0,1: %d frases, precisão %.3f%n", total, acc, confident, precisionConfident));
        for (Map.Entry<String, int[]> e : per.entrySet()) r.append(String.format(Locale.ROOT, "  %-18s %d/%d%n", e.getKey(), e.getValue()[0], e.getValue()[0] + e.getValue()[1]));
        r.append("Erros:\n").append(errors);
        Bench.report(reportName, r.toString());
        assertTrue(acc >= floorAcc, "acurácia caiu: " + acc);
        assertTrue(precisionConfident >= floorPrecision, "precisão confiante caiu: " + precisionConfident);
    }
    static final double FLOOR_ACC = 0.90, FLOOR_CONF_PRECISION = 0.93;   // measured 0.937 / 0.970 with IntentLearner.STANDARD (2026-12-20; NB alone was 0.772 / 0.944)

    @Test void memoryRetrievalLexical() throws Exception {
        StringBuilder log = new StringBuilder();
        Bench.MemoryResult m = Bench.memory(null, log);
        Bench.report("memory-lexical.txt", "Memória, só léxico (FTS4/BM25): " + m + "\n" + log);
        assertEquals(0, m.falseHits, "recuperação indevida em consulta sem resposta");
        assertTrue(m.recall5() >= FLOOR_LEX_R5, "recall@5 caiu: " + m.recall5());
    }
    static final double FLOOR_LEX_R5 = 0.35;   // measured 0.367: lexical alone cannot match paraphrases (see hybrid in NativeEngineIT)
}
