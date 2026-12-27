package tech.elonext.ai;

import tech.elonext.ai.language.*;
import tech.elonext.ai.memory.*;
import tech.elonext.ai.storage.Schema;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.rag.Embedder;
import tech.elonext.ai.rag.Reranker;
import tech.elonext.ai.knowledge.KnowledgeBase;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Shared evaluation code: blind intent accuracy and memory retrieval (Recall@k, false retrievals). */
final class Bench {
    static Path fixtures() {
        Path p = Paths.get("test-fixtures");
        return Files.isDirectory(p) ? p : Paths.get("..", "test-fixtures");
    }

    static List<String[]> tsv(String name) throws IOException {
        List<String[]> rows = new ArrayList<>();
        for (String l : Files.readAllLines(fixtures().resolve(name), StandardCharsets.UTF_8)) {
            if (l.isEmpty() || l.startsWith("#")) continue;
            rows.add(l.split("\t"));
        }
        return rows;
    }

    /** Appends a progress line under build/reports/elx (long measurements can be followed while they run). */
    static void append(String name, String text) throws IOException {
        Path out = Paths.get("build", "reports", "elx");
        Files.createDirectories(out);
        Files.write(out.resolve(name), text.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    /**
     * Fixed halves of a development set (T65): -Delx.split=cal keeps even positions (calibration, used to tune),
     * ver keeps odd positions (verification, run once at the end); empty keeps everything.
     */
    static List<String[]> split(List<String[]> rows) {
        String s = System.getProperty("elx.split", "");
        if (s.isEmpty()) return rows;
        int parity = s.equals("cal") ? 0 : s.equals("ver") ? 1 : -1;
        if (parity < 0) throw new IllegalArgumentException("elx.split deve ser cal ou ver");
        List<String[]> out = new ArrayList<>();
        for (int i = parity; i < rows.size(); i += 2) out.add(rows.get(i));
        return out;
    }

    static String splitLabel() { String s = System.getProperty("elx.split", ""); return s.isEmpty() ? "conjunto inteiro" : s.equals("cal") ? "metade de calibração (posições pares)" : "metade de verificação (posições ímpares)"; }

    static void report(String name, String text) throws IOException {
        Path out = Paths.get("build", "reports", "elx");
        Files.createDirectories(out);
        Files.write(out.resolve(name), text.getBytes(StandardCharsets.UTF_8));
        System.out.println(text);
    }

    static final class MemoryResult {
        int queries, top1, top5, negatives, falseHits;
        double recall1() { return top1 / (double) queries; }
        double recall5() { return top5 / (double) queries; }
        double falseRate() { return falseHits / (double) negatives; }
        @Override public String toString() {
            return String.format(Locale.ROOT, "Recall@1 %.3f (%d/%d) · Recall@5 %.3f (%d/%d) · recuperações indevidas %.3f (%d/%d)",
                recall1(), top1, queries, recall5(), top5, queries, falseRate(), falseHits, negatives);
        }
    }

    static MemoryResult memory(Embedder embedder, StringBuilder log) throws IOException { return memory(embedder, log, 0.50); }

    static MemoryResult memory(Embedder embedder, StringBuilder log, double minCosine) throws IOException {
        JdbcDb db = JdbcDb.memory();
        Schema.migrate(db);
        MemoryStore store = new MemoryStore(db, System::currentTimeMillis);
        store.setEmbedder(embedder);
        store.setMinCosine(minCosine);
        FactExtractor fx = new FactExtractor();
        Map<String, Long> ids = new HashMap<>();
        MemoryResult r = new MemoryResult();
        for (String[] row : tsv("memory-bench.tsv")) {
            if (row[0].equals("F")) {
                Fact f = fx.extract(FactExtractor.commandContent(row[2])).fact;
                ids.put(row[1], store.remember(f, "bench").memory.id);
            } else if (row[0].equals("Q")) {
                r.queries++;
                List<MemoryStore.Hit> hits = store.search(row[2], 5);
                long want = ids.get(row[1]);
                int rank = -1;
                for (int i = 0; i < hits.size(); i++) if (hits.get(i).memory.id == want) { rank = i; break; }
                if (rank == 0) r.top1++;
                if (rank >= 0) r.top5++;
                if (rank != 0) log.append("  falha: \"").append(row[2]).append("\" → ").append(hits.isEmpty() ? "nada" : hits.get(0).memory.text).append('\n');
            } else {
                r.negatives++;
                List<MemoryStore.Hit> hits = store.search(row[2], 5);
                if (!hits.isEmpty()) { r.falseHits++; log.append("  indevida: \"").append(row[2]).append("\" → ").append(hits.get(0).memory.text).append('\n'); }
            }
        }
        return r;
    }

    /** One question of rag-bench.tsv and what the library returned for it (best first, with scores). */
    static final class RagCase {
        final String question, want; // want = passage id, or null for an unanswerable question
        final List<String> got = new ArrayList<>();
        final List<Double> scores = new ArrayList<>();
        RagCase(String q, String w) { question = q; want = w; }
    }

    static final class RagResult {
        int queries, top1, top5, negatives, abstained, answered, correct; double mrr; long ms;
        double recall1() { return top1 / (double) queries; }
        double recall5() { return top5 / (double) queries; }
        /** Of everything answered (top-1 returned for any question, unanswerable ones included), the share that was right. */
        double precision() { return answered == 0 ? 0 : correct / (double) answered; }
        @Override public String toString() {
            return String.format(Locale.ROOT, "Recall@1 %.3f (%d/%d) · Recall@5 %.3f (%d/%d) · MRR %.3f · precisão %.3f (%d/%d) · abstenção correta %d/%d",
                recall1(), top1, queries, recall5(), top5, queries, mrr / queries, precision(), correct, answered, abstained, negatives);
        }
    }

    /** Builds the rag-bench library (one document per passage) and runs every question through KnowledgeBase.search. */
    static List<RagCase> ragRun(Embedder embedder, Reranker reranker, long[] msOut) throws Exception { return ragRun(embedder, reranker, msOut, false); }

    static List<RagCase> ragRun(Embedder embedder, Reranker reranker, long[] msOut, boolean expansion) throws Exception {
        JdbcDb db = JdbcDb.memory();
        Schema.migrate(db);
        KnowledgeBase kb = new KnowledgeBase(db, System::currentTimeMillis);
        kb.setEmbedder(embedder);
        Map<Long, String> passageOf = new HashMap<>();
        List<RagCase> cases = new ArrayList<>();
        for (String[] row : tsv("rag-bench.tsv")) {
            if (row[0].equals("P")) {
                String md = "# " + row[2] + "\n\n" + row[3] + "\n";
                KnowledgeBase.Imported im = kb.importDocument(row[2] + " " + row[1] + ".md", md.getBytes(StandardCharsets.UTF_8), "bench", null, null);
                passageOf.put(im.id, row[1]);
            } else cases.add(new RagCase(row[2], row[0].equals("Q") ? row[1] : null));
        }
        while (kb.indexPending(64) > 0) { }
        kb.setReranker(reranker);
        kb.setQueryExpansion(expansion);
        long t0 = System.nanoTime();
        for (RagCase c : cases)
            for (KnowledgeBase.Evidence ev : kb.search(c.question, 5)) {
                Db.Row r = db.first("SELECT document FROM document_chunks WHERE id = ?", ev.chunk);
                c.got.add(passageOf.get(r.num("document")));
                c.scores.add(ev.score);
            }
        if (msOut != null) msOut[0] = (System.nanoTime() - t0) / 1_000_000;
        return cases;
    }

    /** Metrics of a run, keeping only results whose score is at least minScore (reranker abstention threshold). */
    static RagResult ragScore(List<RagCase> cases, double minScore, StringBuilder log) {
        RagResult r = new RagResult();
        for (RagCase c : cases) {
            List<String> got = new ArrayList<>();
            for (int i = 0; i < c.got.size(); i++) if (c.scores.get(i) >= minScore) got.add(c.got.get(i));
            if (c.want == null) {
                r.negatives++;
                if (got.isEmpty()) r.abstained++;
                else { r.answered++; if (log != null) log.append("  indevida: \"").append(c.question).append("\" → ").append(got.get(0)).append('\n'); }
                continue;
            }
            r.queries++;
            int rank = got.indexOf(c.want);
            if (rank == 0) r.top1++;
            if (rank >= 0) { r.top5++; r.mrr += 1.0 / (rank + 1); }
            if (!got.isEmpty()) { r.answered++; if (rank == 0) r.correct++; }
            if (rank != 0 && log != null) log.append("  falha: \"").append(c.question).append("\" (").append(c.want).append(") → ").append(got.isEmpty() ? "nada" : got.toString()).append('\n');
        }
        return r;
    }

    /** Lowest threshold whose precision is at least minPrecision on these cases (the one keeping most recall), from the observed scores. */
    static double ragThreshold(List<RagCase> cases, double minPrecision) {
        TreeSet<Double> cands = new TreeSet<>();
        for (RagCase c : cases) cands.addAll(c.scores);
        for (double t : cands) if (ragScore(cases, t, null).precision() >= minPrecision) return t;
        return cands.isEmpty() ? 0 : cands.last() + 1e-6;
    }

    /**
     * Two-fold honest estimate: the threshold is chosen on the even questions and measured on the odd ones, and vice
     * versa; the two held-out halves are summed. Returns the report line.
     */
    static String ragTwoFold(List<RagCase> cases, double minPrecision) {
        List<RagCase> a = new ArrayList<>(), b = new ArrayList<>();
        for (int i = 0; i < cases.size(); i++) (i % 2 == 0 ? a : b).add(cases.get(i));
        double ta = ragThreshold(a, minPrecision), tb = ragThreshold(b, minPrecision);
        RagResult ra = ragScore(b, ta, null), rb = ragScore(a, tb, null), sum = new RagResult();
        for (RagResult r : Arrays.asList(ra, rb)) {
            sum.queries += r.queries; sum.top1 += r.top1; sum.top5 += r.top5; sum.mrr += r.mrr;
            sum.negatives += r.negatives; sum.abstained += r.abstained; sum.answered += r.answered; sum.correct += r.correct;
        }
        return String.format(Locale.ROOT, "validação cruzada 2 dobras (limiares %+.2f / %+.2f escolhidos na outra metade): %s", ta, tb, sum);
    }
}
