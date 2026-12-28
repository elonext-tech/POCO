package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** Lexical-only baseline of rag-bench.tsv (no models): always runs, so regressions of BM25/RRF show up in CI. */
class RagBenchTest {
    @Test
    void lexicalBaseline() throws Exception {
        long[] ms = new long[1];
        List<Bench.RagCase> cases = Bench.ragRun(null, null, ms);
        StringBuilder log = new StringBuilder();
        Bench.RagResult r = Bench.ragScore(cases, Double.NEGATIVE_INFINITY, log);
        Bench.report("rag-lexical.txt", "RAG só léxico (FTS4/BM25, cobertura ≥ 0,5): " + r + " — " + ms[0] + " ms\n" + log);
        StringBuilder xlog = new StringBuilder();
        Bench.RagResult x = Bench.ragScore(Bench.ragRun(null, null, ms, true), Double.NEGATIVE_INFINITY, xlog);
        Bench.report("rag-lexical-expansion.txt", "RAG léxico + expansão por realimentação (PRF): " + x + " — " + ms[0] + " ms\n" + xlog);
        assertEquals(75, r.queries);
        assertEquals(20, r.negatives);
        assertTrue(r.recall5() > 0.3, r.toString());
    }
}
