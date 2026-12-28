package tech.elonext.ai;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tech.elonext.ai.knowledge.KnowledgeBase;
import tech.elonext.ai.language.*;
import tech.elonext.ai.learning.IntentLearner;
import tech.elonext.ai.storage.Db;
import tech.elonext.ai.storage.Schema;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Independent evaluation (T54, protocol in test-fixtures/independent/README.md). Runs only when
 * {@code -Delx.independent=<file>} names a set the owner froze with scripts/independent-eval.py; prints and writes
 * aggregates only, never a phrase, a label of a single row or a near-duplicate. Nothing here learns from the set:
 * the intent model is the shipped one ({@link IntentLearner#standard()} trained on the seeds and simulated
 * corrections), and the RAG path is the library's own search and extractive answer.
 */
class IndependentEvalTest {
    static final Normalizer N = new Normalizer();
    static final double NEAR = 0.75;

    static Path target() {
        String p = System.getProperty("elx.independent", "");
        Assumptions.assumeFalse(p.isEmpty(), "sem -Delx.independent: nenhum conjunto independente indicado");
        Path f = Paths.get(p);
        if (!f.isAbsolute() && !Files.exists(f)) f = Bench.fixtures().resolve("independent").resolve(p);
        Assumptions.assumeTrue(Files.isRegularFile(f), "conjunto independente não encontrado");
        return f;
    }

    static List<String[]> rows(Path f) throws Exception {
        List<String[]> out = new ArrayList<>();
        int line = 0;
        for (String l : Files.readAllLines(f, StandardCharsets.UTF_8)) {
            line++;
            if (l.trim().isEmpty() || l.startsWith("#")) continue;
            String[] c = l.split("\t", -1);
            // Only the line number is reported: the content stays unseen.
            assertTrue(c.length == 2 && !c[0].trim().isEmpty() && !c[1].trim().isEmpty(), "linha " + line + " fora do formato rótulo<TAB>frase");
            out.add(new String[] {c[0].trim(), c[1].trim()});
        }
        return out;
    }

    static Set<String> words(String s) { return new HashSet<>(Arrays.asList(s.split(" "))); }
    static double jaccard(String a, String b) {
        Set<String> x = words(a), y = words(b), u = new HashSet<>(x); u.addAll(y); x.retainAll(y);
        return u.isEmpty() ? 0 : x.size() / (double) u.size();
    }
    static boolean nearAny(String norm, List<String> refs) {
        for (String r : refs) if (jaccard(norm, r) >= NEAR) return true;
        return false;
    }

    /** Everything the developer wrote or saw: seeds, corrections, canary and the earlier blind sets. */
    static List<String> intentReferences() throws Exception {
        List<String> refs = new ArrayList<>();
        for (String[][] set : Arrays.asList(Intents.SEED, Intents.SEED_2, Intents.CANARY)) for (String[] r : set) refs.add(N.normalize(r[1]));
        for (String f : Arrays.asList("intents-blind.tsv", "intents-blind-2.tsv")) for (String[] r : Bench.tsv(f)) refs.add(N.normalize(r[1]));
        return refs;
    }

    static void write(String name, String text) throws Exception {
        Bench.report(name, text);
    }

    @Test
    void intents() throws Exception {
        Path f = target();
        Assumptions.assumeTrue(f.getFileName().toString().startsWith("intents-"), "não é um conjunto de intenção");
        Set<String> valid = new TreeSet<>();
        for (String[] r : Intents.SEED) valid.add(r[0]);
        List<String[]> all = rows(f);
        for (String[] r : all) assertTrue(valid.contains(r[0]), "rótulo fora das " + valid.size() + " intenções do README");
        List<String> refs = intentReferences();
        IntentLearner model = IntentLearner.standard();
        for (String[][] set : Arrays.asList(Intents.SEED, Intents.SEED_2)) for (String[] r : set) model.learn(r[0], N.normalize(r[1]));
        model.fit();

        int excluded = 0, n = 0, right = 0, confident = 0, confidentRight = 0;
        Map<String, int[]> per = new TreeMap<>();
        for (String[] r : all) {
            String q = N.normalize(r[1]);
            if (nearAny(q, refs)) { excluded++; continue; }
            IntentClassifier.Prediction p = model.predict(q);
            boolean ok = r[0].equals(p.intent);
            n++;
            if (ok) right++;
            if (p.confidence >= 0.45 && p.margin >= 0.1) { confident++; if (ok) confidentRight++; }
            int[] c = per.computeIfAbsent(r[0], k -> new int[2]);
            c[0]++; if (ok) c[1]++;
        }
        StringBuilder s = new StringBuilder();
        s.append(String.format(Locale.ROOT, "{\"tipo\":\"intencao\",\"modelo\":\"%s\",\"linhas\":%d,\"excluidas_quase_iguais\":%d,\"avaliadas\":%d,"
            + "\"acuracia\":%.4f,\"confiantes\":%d,\"precisao_confiantes\":%.4f,\"por_intencao\":{",
            IntentLearner.STANDARD, all.size(), excluded, n, n == 0 ? 0 : right / (double) n, confident,
            confident == 0 ? 0 : confidentRight / (double) confident));
        int i = 0;
        for (Map.Entry<String, int[]> e : per.entrySet())
            s.append(i++ == 0 ? "" : ",").append(String.format(Locale.ROOT, "\"%s\":[%d,%d]", e.getKey(), e.getValue()[1], e.getValue()[0]));
        s.append("}}");
        write("independent.json", s.toString());
        assertTrue(n > 0, "nenhuma frase avaliável depois da exclusão de quase iguais");
    }

    @Test
    void rag() throws Exception {
        Path f = target();
        String name = f.getFileName().toString();
        Assumptions.assumeTrue(name.startsWith("rag-"), "não é um conjunto de RAG");
        Path corpus = f.resolveSibling(name.replace("-blind.tsv", "-corpus"));
        assertTrue(Files.isDirectory(corpus), "pasta do corpus ausente: " + corpus.getFileName());
        List<String[]> all = rows(f);

        JdbcDb db = JdbcDb.memory();
        Schema.migrate(db);
        KnowledgeBase kb = new KnowledgeBase(db, System::currentTimeMillis);
        Map<Long, String> fileOf = new HashMap<>();
        List<Path> docs = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(corpus)) {
            for (Path p : ds) { String n = p.getFileName().toString().toLowerCase(Locale.ROOT); if (n.endsWith(".txt") || n.endsWith(".md")) docs.add(p); }
        }
        Collections.sort(docs);
        assertFalse(docs.isEmpty(), "corpus sem .txt nem .md");
        for (Path p : docs) {
            KnowledgeBase.Imported im = kb.importDocument(p.getFileName().toString(), Files.readAllBytes(p), "independente", null, null);
            fileOf.put(im.id, p.getFileName().toString());
        }
        for (String[] r : all) assertTrue(r[0].equals("-") || fileOf.containsValue(r[0]), "documento esperado fora do corpus");

        List<String> refs = new ArrayList<>();
        for (String[] r : Bench.tsv("rag-bench.tsv")) if (!r[0].equals("P") && r.length > 2) refs.add(N.normalize(r[2]));

        int excluded = 0, answerable = 0, top1 = 0, top5 = 0, negatives = 0, abstained = 0, answered = 0, correct = 0;
        for (String[] r : all) {
            if (nearAny(N.normalize(r[1]), refs)) { excluded++; continue; }
            List<String> got = new ArrayList<>();
            for (KnowledgeBase.Evidence ev : kb.search(r[1], 5)) {
                Db.Row row = db.first("SELECT document FROM document_chunks WHERE id = ?", ev.chunk);
                String file = fileOf.get(row.num("document"));
                if (!got.contains(file)) got.add(file);
            }
            boolean abstains = kb.answer(r[1], 3).abstained();
            if (r[0].equals("-")) {
                negatives++;
                if (abstains) abstained++; else answered++;
                continue;
            }
            answerable++;
            int rank = got.indexOf(r[0]);
            if (rank == 0) top1++;
            if (rank >= 0) top5++;
            if (!abstains) { answered++; if (rank == 0) correct++; }
        }
        write("independent.json", String.format(Locale.ROOT,
            "{\"tipo\":\"rag\",\"linhas\":%d,\"documentos\":%d,\"excluidas_quase_iguais\":%d,\"com_resposta\":%d,\"documento_top1\":%.4f,"
                + "\"documento_top5\":%.4f,\"sem_resposta\":%d,\"abstencao_correta\":%.4f,\"respondidas\":%d,\"precisao\":%.4f}",
            all.size(), docs.size(), excluded, answerable, answerable == 0 ? 0 : top1 / (double) answerable,
            answerable == 0 ? 0 : top5 / (double) answerable, negatives, negatives == 0 ? 0 : abstained / (double) negatives,
            answered, answered == 0 ? 0 : correct / (double) answered));
        assertTrue(answerable + negatives > 0, "nenhuma pergunta avaliável depois da exclusão de quase iguais");
    }
}
